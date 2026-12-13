package com.am.analysis.service.load;

import com.am.analysis.adapter.model.AnalysisEntity;
import com.am.analysis.adapter.model.AnalysisEntityType;
import com.am.analysis.adapter.repository.AnalysisRepository;
import com.am.analysis.adapter.service.PortfolioIdentity;
import com.am.analysis.service.bootstrap.PortfolioBootstrapTrigger;
import com.am.analysis.service.orphan.AnalysisOrphanGuard;
import com.am.analysis.service.validator.AnalysisAccessValidator;
import com.am.kafka.config.AnalysisEntityKeys;
import com.am.observability.flow.FlowLogger;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.ArrayList;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Single entry point for loading PORTFOLIO {@link AnalysisEntity} records from Mongo.
 * On empty results, optionally fires debounced {@code am-trigger-calculation} bootstrap.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class AnalysisEntityLoadService {

    private static final String BOOTSTRAP_SOURCE_HTTP = "BOOTSTRAP_HTTP_READ";
    private static final String BOOTSTRAP_SOURCE_WS = "BOOTSTRAP_ENTITY_MISSING";

    private final AnalysisRepository repository;
    private final AnalysisAccessValidator accessValidator;
    private final PortfolioBootstrapTrigger portfolioBootstrapTrigger;
    private final FlowLogger flowLogger;
    private final StringRedisTemplate redisTemplate;
    private final AnalysisOrphanGuard analysisOrphanGuard;

    @Value("${app.demo.portfolio-id:}")
    private String demoPortfolioId;

    public EntityLoadResult loadAll(EntityLoadRequest request) {
        return loadPortfoliosForUser(request.userId(), request.triggerSource());
    }

    public EntityLoadResult loadOne(EntityLoadRequest request) {
        if (request.userId() == null || request.userId().isBlank()) {
            return EntityLoadResult.empty(false);
        }
        String portfolioId = request.sourceId();
        if (portfolioId == null || portfolioId.isBlank()) {
            return loadAll(request);
        }

        String entityId = AnalysisEntityKeys.portfolioEntityId(portfolioId, request.userId());
        Optional<AnalysisEntity> entityOpt = repository.findById(entityId);

        if (entityOpt.isPresent()) {
            AnalysisEntity entity = entityOpt.get();
            accessValidator.verifyAccess(entity, request.userId());
            flowLogger.step("analysis.entity_load.found",
                    "entityId", entityId,
                    "userId", request.userId(),
                    "scope", "ONE");
            return EntityLoadResult.of(List.of(entity), false);
        }

        log.warn("[EntityLoad] Portfolio entity not found: entityId={}, userId={}", entityId, request.userId());
        boolean bootstrapRequested = fireBootstrap(request.userId(), portfolioId, request.triggerSource());
        return EntityLoadResult.empty(bootstrapRequested);
    }

    public EntityLoadResult loadPortfoliosForUser(String userId, BootstrapTrigger trigger) {
        if (userId == null || userId.isBlank()) {
            return EntityLoadResult.empty(false);
        }

        List<AnalysisEntity> portfolios = repository.findByOwnerIdAndType(userId, AnalysisEntityType.PORTFOLIO)
                .stream()
                .filter(p -> p.getSourceId() == null || !AnalysisEntityKeys.isGlobalSourceId(p.getSourceId()))
                .collect(Collectors.toList());

        // Same policy as portfolio list: demo only when the user has zero real books.
        // Stale DEMO AnalysisEntity rows (older fan-out) must not sum with Upstox on the dashboard.
        if (demoPortfolioId != null && !demoPortfolioId.isBlank()) {
            boolean hasReal = portfolios.stream()
                    .anyMatch(p -> p.getSourceId() != null && !demoPortfolioId.equals(p.getSourceId()));
            if (hasReal) {
                int before = portfolios.size();
                portfolios = portfolios.stream()
                        .filter(p -> p.getSourceId() == null || !demoPortfolioId.equals(p.getSourceId()))
                        .collect(Collectors.toList());
                if (portfolios.size() < before) {
                    log.info("[EntityLoad] Stripped {} demo analysis entit(y/ies) for user {} (real portfolios present)",
                            before - portfolios.size(), userId);
                }
            }
        }

        // Same portfolio re-uploaded under a new Mongo UUID must not double-count on dashboard.
        // Distinct brokers (Groww vs Upstox) stay separate; identical books keep the latest.
        int beforeCollapse = portfolios.size();
        portfolios = PortfolioIdentity.collapseToLatest(portfolios);
        if (portfolios.size() < beforeCollapse) {
            log.info("[EntityLoad] Collapsed {} duplicate portfolio entit(y/ies) for user {} ({} → {})",
                    beforeCollapse - portfolios.size(), userId, beforeCollapse, portfolios.size());
        }

        // Drop ghosts whose source portfolio no longer exists in am-portfolio (fail-open on outage).
        int beforeOrphan = portfolios.size();
        portfolios = analysisOrphanGuard.filterOrphans(userId, portfolios, demoPortfolioId);
        if (portfolios.size() < beforeOrphan) {
            log.info("[EntityLoad] Orphan filter removed {} entit(y/ies) for user {} ({} → {})",
                    beforeOrphan - portfolios.size(), userId, beforeOrphan, portfolios.size());
        }

        boolean demoInjected = false;
        if (portfolios.isEmpty()) {
            // Demo portfolio injection — shown until the user has any real portfolio analysis entity
            if (demoPortfolioId != null && !demoPortfolioId.isBlank()) {
                String demoEntityId = AnalysisEntityKeys.portfolioEntityId(demoPortfolioId, null);
                Optional<AnalysisEntity> demoOpt = repository.findById(demoEntityId);
                if (demoOpt.isPresent()) {
                    AnalysisEntity clonedDemo = cloneDemoEntity(demoOpt.get(), userId);
                    portfolios = new ArrayList<>();
                    portfolios.add(clonedDemo);
                    demoInjected = true;
                    log.info("[EntityLoad] Injected demo portfolio {} for user {}", demoPortfolioId, userId);
                }
            }
        }

        if (!portfolios.isEmpty()) {
            // Demo fill must not block recovery: still request bootstrap so am-portfolio can
            // republish real books onto am-portfolio-update for analysis ingest.
            boolean bootstrapRequested = false;
            if (demoInjected) {
                bootstrapRequested = fireBootstrap(userId, null, trigger);
            }
            flowLogger.step("analysis.entity_load.found",
                    "userId", userId,
                    "scope", "ALL",
                    "count", portfolios.size(),
                    "bootstrap_requested", bootstrapRequested);
            return EntityLoadResult.of(portfolios, bootstrapRequested);
        }

        log.warn("[EntityLoad] No portfolio analysis entities for userId={}", userId);
        boolean bootstrapRequested = fireBootstrap(userId, null, trigger);
        return EntityLoadResult.empty(bootstrapRequested);
    }

    public Optional<AnalysisEntity> loadGlobalPortfolio(String userId) {
        if (userId == null || userId.isBlank()) {
            return Optional.empty();
        }
        return repository.findById(AnalysisEntityKeys.globalEntityId(userId))
                .filter(entity -> userId.equals(entity.getOwnerId()));
    }

    private boolean fireBootstrap(String userId, String portfolioId, BootstrapTrigger trigger) {
        String source = trigger == BootstrapTrigger.WS_SUBSCRIBE
                ? BOOTSTRAP_SOURCE_WS
                : BOOTSTRAP_SOURCE_HTTP;
        return portfolioBootstrapTrigger.requestBootstrap(userId, portfolioId, source, null);
    }

    private AnalysisEntity cloneDemoEntity(AnalysisEntity source, String newOwnerId) {
        AnalysisEntity clone = new AnalysisEntity();
        clone.setId(source.getId());
        clone.setSourceId(source.getSourceId());
        clone.setType(source.getType());
        clone.setOwnerId(newOwnerId);
        clone.setPortfolioName(source.getPortfolioName());
        clone.setBrokerType(source.getBrokerType());
        clone.setPerformance(source.getPerformance());
        clone.setHoldings(source.getHoldings());
        clone.setAdditionalStats(source.getAdditionalStats());
        clone.setLifecycle(source.getLifecycle());
        return clone;
    }
}
