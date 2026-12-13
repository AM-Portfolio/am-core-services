package com.am.analysis.service.orphan;

import com.am.analysis.adapter.model.AnalysisEntity;
import com.am.analysis.adapter.model.AnalysisEntityType;
import com.am.analysis.adapter.repository.AnalysisRepository;
import com.am.analysis.client.LivePortfolioIdClient;
import com.am.kafka.config.AnalysisEntityKeys;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Sweeps analysis_data PORTFOLIO rows whose sourceId is absent from live am-portfolio.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class AnalysisOrphanReconcileService {

    private final AnalysisRepository repository;
    private final LivePortfolioIdClient livePortfolioIdClient;
    private final ObjectProvider<MeterRegistry> meterRegistry;

    @Value("${app.demo.portfolio-id:}")
    private String demoPortfolioId;

    @Value("${am.analysis.orphan-reconcile.page-size:200}")
    private int pageSize;

    public ReconcileResult reconcileAll() {
        int scanned = 0;
        int deleted = 0;
        int skippedUnavailable = 0;
        int page = 0;

        // Group by owner for fewer live-ID calls.
        Map<String, Set<String>> liveCache = new HashMap<>();

        while (true) {
            List<AnalysisEntity> batch = repository.findAll(PageRequest.of(page, Math.max(1, pageSize))).getContent();
            if (batch.isEmpty()) {
                break;
            }
            for (AnalysisEntity entity : batch) {
                if (entity == null || entity.getType() != AnalysisEntityType.PORTFOLIO) {
                    continue;
                }
                String sourceId = entity.getSourceId();
                if (sourceId == null || sourceId.isBlank() || AnalysisEntityKeys.isGlobalSourceId(sourceId)) {
                    continue;
                }
                if (demoPortfolioId != null && !demoPortfolioId.isBlank() && demoPortfolioId.equals(sourceId)) {
                    continue;
                }
                String ownerId = entity.getOwnerId();
                if (ownerId == null || ownerId.isBlank()) {
                    continue;
                }
                scanned++;

                Set<String> liveIds = liveCache.computeIfAbsent(ownerId, this::loadLiveOrNull);
                if (liveIds == null) {
                    skippedUnavailable++;
                    continue;
                }
                if (liveIds.contains(sourceId)) {
                    continue;
                }
                try {
                    repository.delete(entity);
                    deleted++;
                    log.info("[OrphanReconcile] Deleted orphan id={} sourceId={} ownerId={}",
                            entity.getId(), sourceId, ownerId);
                } catch (Exception e) {
                    log.warn("[OrphanReconcile] Failed deleting id={}: {}", entity.getId(), e.getMessage());
                }
            }
            if (batch.size() < pageSize) {
                break;
            }
            page++;
        }

        if (deleted > 0) {
            MeterRegistry registry = meterRegistry.getIfAvailable();
            if (registry != null) {
                registry.counter("analysis.orphan.deleted").increment(deleted);
            }
        }
        log.info("[OrphanReconcile] done scanned={} deleted={} skippedUnavailable={}",
                scanned, deleted, skippedUnavailable);
        return new ReconcileResult(scanned, deleted, skippedUnavailable);
    }

    public ReconcileResult reconcileOwner(String ownerId) {
        if (ownerId == null || ownerId.isBlank()) {
            return new ReconcileResult(0, 0, 0);
        }
        Optional<Set<String>> liveOpt = livePortfolioIdClient.fetchLivePortfolioIds(ownerId);
        if (liveOpt.isEmpty()) {
            return new ReconcileResult(0, 0, 1);
        }
        Set<String> liveIds = liveOpt.get();
        List<AnalysisEntity> owned = repository.findByOwnerIdAndType(ownerId, AnalysisEntityType.PORTFOLIO);
        int scanned = 0;
        int deleted = 0;
        for (AnalysisEntity entity : owned) {
            if (entity == null) {
                continue;
            }
            String sourceId = entity.getSourceId();
            if (sourceId == null || sourceId.isBlank() || AnalysisEntityKeys.isGlobalSourceId(sourceId)) {
                continue;
            }
            if (demoPortfolioId != null && !demoPortfolioId.isBlank() && demoPortfolioId.equals(sourceId)) {
                continue;
            }
            scanned++;
            if (liveIds.contains(sourceId)) {
                continue;
            }
            repository.delete(entity);
            deleted++;
            log.info("[OrphanReconcile] Deleted orphan id={} sourceId={} ownerId={}",
                    entity.getId(), sourceId, ownerId);
        }
        if (deleted > 0) {
            MeterRegistry registry = meterRegistry.getIfAvailable();
            if (registry != null) {
                registry.counter("analysis.orphan.deleted").increment(deleted);
            }
        }
        return new ReconcileResult(scanned, deleted, 0);
    }

    /** null = live fetch failed (skip deletes for this owner). */
    private Set<String> loadLiveOrNull(String ownerId) {
        Optional<Set<String>> live = livePortfolioIdClient.fetchLivePortfolioIds(ownerId);
        return live.orElse(null);
    }

    public record ReconcileResult(int scanned, int deleted, int skippedUnavailable) {}
}
