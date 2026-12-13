package com.am.analysis.adapter.service;

import com.am.analysis.adapter.event.AnalysisEntityIngestedEvent;
import com.am.analysis.adapter.model.AnalysisEntity;
import com.am.analysis.adapter.model.AnalysisEntityType;
import com.am.analysis.adapter.repository.AnalysisRepository;
import com.am.kafka.config.AnalysisEntityKeys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

@Service
@Slf4j
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "am.analysis.adapter.ingestion", name = "enabled", havingValue = "true", matchIfMissing = true)
public class AnalysisIngestionService {
    private final AnalysisRepository repository;
    private final ApplicationEventPublisher eventPublisher;

    /** Injected lazily to avoid a circular dep — dashboard service lives in am-analysis,
     *  not in this adapter library. Null-safe: if not present (e.g. tests), skip refresh. */
    @Autowired(required = false)
    private DashboardRefreshPort dashboardRefreshPort;

    public void ingest(AnalysisEntity entity) {
        log.info("Ingesting analysis data for {} (Type: {})", entity.getSourceId(), entity.getType());
        // Same broker/name re-upload must overwrite one logical book (Trade remaps by name).
        collapseSupersededPortfolios(entity);
        repository.save(entity);
        log.info("[AnalysisIngestionService] Successfully persisted {} to MongoDB", entity.getSourceId());
        eventPublisher.publishEvent(new AnalysisEntityIngestedEvent(this, entity));

        // Async: must not block the Kafka listener thread. Sync refresh (Redis/market quotes)
        // previously exceeded max.poll.interval and ejected am-analysis-group-v2 from the cluster.
        refreshDashboardAsync(entity.getOwnerId());
    }

    /**
     * Deletes other PORTFOLIO rows for the same owner that share logical identity
     * (canonical broker, else display name). Remaps the incoming entity onto the
     * oldest surviving same-identity id when present so watchers keep a stable key.
     */
    private void collapseSupersededPortfolios(AnalysisEntity incoming) {
        if (incoming == null || incoming.getType() != AnalysisEntityType.PORTFOLIO) {
            return;
        }
        String ownerId = incoming.getOwnerId();
        if (ownerId == null || ownerId.isBlank()) {
            return;
        }
        if (AnalysisEntityKeys.isGlobalSourceId(incoming.getSourceId())) {
            return;
        }

        String identity = PortfolioIdentity.keyOf(incoming);
        String incomingFingerprint = PortfolioIdentity.holdingsFingerprint(incoming);

        List<AnalysisEntity> owned = repository.findByOwnerIdAndType(ownerId, AnalysisEntityType.PORTFOLIO);
        if (owned == null || owned.isEmpty()) {
            return;
        }

        AnalysisEntity keep = null;
        for (AnalysisEntity existing : owned) {
            if (existing == null || Objects.equals(existing.getId(), incoming.getId())) {
                continue;
            }
            if (AnalysisEntityKeys.isGlobalSourceId(existing.getSourceId())) {
                continue;
            }
            if (!sameLogicalPortfolio(identity, incomingFingerprint, existing)) {
                continue;
            }
            if (keep == null) {
                keep = existing;
            } else {
                // Prefer the earliest-seen stable id; drop the rest.
                log.info("[AnalysisIngestionService] Removing duplicate portfolio entity id={} sourceId={} identity={}",
                        existing.getId(), existing.getSourceId(), identity);
                repository.delete(existing);
            }
        }

        if (keep != null) {
            log.info("[AnalysisIngestionService] Collapsing portfolio identity={} — remapping {} → keep id={} sourceId={}",
                    identity, incoming.getSourceId(), keep.getId(), keep.getSourceId());
            // Drop the keep row; incoming will be saved under keep's ids with latest holdings.
            repository.delete(keep);
            incoming.setId(keep.getId());
            incoming.setSourceId(keep.getSourceId());
            if (incoming.getPortfolioName() == null || incoming.getPortfolioName().isBlank()) {
                incoming.setPortfolioName(keep.getPortfolioName());
            }
            if (incoming.getBrokerType() == null || incoming.getBrokerType().isBlank()) {
                incoming.setBrokerType(keep.getBrokerType());
            }
        }
    }

    private static boolean sameLogicalPortfolio(String incomingIdentity, String incomingFingerprint,
                                                AnalysisEntity existing) {
        String existingIdentity = PortfolioIdentity.keyOf(existing);
        if (incomingIdentity != null && incomingIdentity.equals(existingIdentity)) {
            return true;
        }
        // Legacy rows (no name/broker) that look like the same book as this upload.
        if (incomingFingerprint != null && existingIdentity == null) {
            return incomingFingerprint.equals(PortfolioIdentity.holdingsFingerprint(existing));
        }
        return false;
    }

    public void delete(String portfolioId, String userId) {
        delete(portfolioId, userId, null, null);
    }

    /**
     * Hard-deletes analysis PORTFOLIO rows for a deleted broker book.
     * <p>
     * Primary path: entity id {@code PORTFOLIO_{portfolioId}}.
     * Fallback when UUID miss (identity collapse remapped the surviving id): delete owned
     * PORTFOLIO rows matching {@link PortfolioIdentity} from event broker/name, and/or
     * {@code sourceId == portfolioId}.
     */
    public void delete(String portfolioId, String userId, String brokerType, String portfolioName) {
        // Never fall back to GLOBAL — a blank/malformed DELETE must not wipe the user's aggregate.
        if (portfolioId == null || portfolioId.isBlank()) {
            log.warn("[AnalysisIngestionService] Skipping delete — blank portfolioId userId={}", userId);
            return;
        }
        if (AnalysisEntityKeys.isGlobalSourceId(portfolioId)) {
            log.warn("[AnalysisIngestionService] Skipping delete — refusing GLOBAL/all portfolioId={} userId={}",
                    portfolioId, userId);
            return;
        }
        // Mirror am-trade-management: DELETE requires a real event userId (id scheme ignores userId).
        if (userId == null || userId.isBlank()) {
            log.warn("[AnalysisIngestionService] Skipping delete — blank userId portfolioId={}", portfolioId);
            return;
        }

        String entityId = AnalysisEntityKeys.portfolioEntityId(portfolioId, userId);
        log.info("[AnalysisIngestionService] Attempting to delete entity id={} for portfolioId={} userId={}",
                entityId, portfolioId, userId);

        var found = repository.findById(entityId);
        if (found.isPresent()) {
            AnalysisEntity entity = found.get();
            // Same ownership rule as trade-management deleteOwnedPortfolio: mismatch → no-op.
            // Null ownerId (legacy rows) still deletes so real portfolio DELETE keeps working.
            String ownerId = entity.getOwnerId();
            if (ownerId != null && !ownerId.equals(userId)) {
                log.warn("[AnalysisIngestionService] Ignoring DELETE for portfolioId={} — event userId={} != ownerId={}",
                        portfolioId, userId, ownerId);
                return;
            }

            log.info("Deleting analysis data for {} (Type: {})", entity.getSourceId(), entity.getType());
            repository.delete(entity);
            log.info("[AnalysisIngestionService] Successfully deleted {} from MongoDB", entity.getSourceId());
            refreshDashboardAsync(userId);
            return;
        }

        log.warn("[AnalysisIngestionService] No entity found for id={} — trying identity fallback (portfolioId={}, userId={}, broker={}, name={})",
                entityId, portfolioId, userId, brokerType, portfolioName);
        int removed = deleteByIdentityFallback(portfolioId, userId, brokerType, portfolioName);
        if (removed == 0) {
            log.warn("[AnalysisIngestionService] Identity fallback found nothing to delete (portfolioId={}, userId={})",
                    portfolioId, userId);
        } else {
            log.info("[AnalysisIngestionService] Identity fallback deleted {} entit(y/ies) for portfolioId={} userId={}",
                    removed, portfolioId, userId);
        }
        // Legitimate DELETE of an already-gone row: still refresh so UI/cache is not stale.
        // DashboardUpdateListener skips DELETE to avoid racing this path.
        refreshDashboardAsync(userId);
    }

    /**
     * When UUID-keyed entity is missing (collapsed identity kept an older sourceId),
     * remove owned PORTFOLIO rows that match sourceId and/or broker/name identity.
     */
    int deleteByIdentityFallback(String portfolioId, String userId, String brokerType, String portfolioName) {
        List<AnalysisEntity> owned = repository.findByOwnerIdAndType(userId, AnalysisEntityType.PORTFOLIO);
        if (owned == null || owned.isEmpty()) {
            return 0;
        }
        String eventIdentity = PortfolioIdentity.keyOf(brokerType, portfolioName);
        int removed = 0;
        for (AnalysisEntity existing : owned) {
            if (existing == null) {
                continue;
            }
            if (AnalysisEntityKeys.isGlobalSourceId(existing.getSourceId())) {
                continue;
            }
            String ownerId = existing.getOwnerId();
            if (ownerId != null && !ownerId.equals(userId)) {
                continue;
            }
            boolean sourceMatch = portfolioId.equals(existing.getSourceId());
            boolean identityMatch = eventIdentity != null
                    && eventIdentity.equals(PortfolioIdentity.keyOf(existing));
            if (!sourceMatch && !identityMatch) {
                continue;
            }
            log.info("[AnalysisIngestionService] Identity fallback deleting id={} sourceId={} identity={}",
                    existing.getId(), existing.getSourceId(), PortfolioIdentity.keyOf(existing));
            repository.delete(existing);
            removed++;
        }
        return removed;
    }

    private void refreshDashboardAsync(String userId) {
        if (dashboardRefreshPort == null || userId == null || userId.isBlank()) {
            return;
        }
        DashboardRefreshPort port = dashboardRefreshPort;
        CompletableFuture.runAsync(() -> {
            try {
                port.publishDashboardUpdate(userId);
            } catch (Exception e) {
                log.warn("[AnalysisIngestionService] Async dashboard refresh failed userId={}: {}",
                        userId, e.getMessage());
            }
        });
    }
}
