package com.am.analysis.service.orphan;

import com.am.analysis.adapter.model.AnalysisEntity;
import com.am.analysis.adapter.repository.AnalysisRepository;
import com.am.analysis.client.LivePortfolioIdClient;
import com.am.kafka.config.AnalysisEntityKeys;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Drops AnalysisEntity rows whose {@code sourceId} is not in live am-portfolio IDs.
 * Fail-open when live IDs cannot be fetched. Optionally hard-deletes orphans async.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class AnalysisOrphanGuard {

    private final LivePortfolioIdClient livePortfolioIdClient;
    private final AnalysisRepository repository;
    private final ObjectProvider<MeterRegistry> meterRegistry;

    /**
     * @return filtered list (same instance contents when fail-open / nothing to drop)
     */
    public List<AnalysisEntity> filterOrphans(String userId, List<AnalysisEntity> portfolios, String demoPortfolioId) {
        if (portfolios == null || portfolios.isEmpty() || userId == null || userId.isBlank()) {
            return portfolios == null ? List.of() : portfolios;
        }

        Optional<Set<String>> liveOpt = livePortfolioIdClient.fetchLivePortfolioIds(userId);
        if (liveOpt.isEmpty()) {
            return portfolios;
        }

        Set<String> liveIds = liveOpt.get();
        List<AnalysisEntity> kept = new ArrayList<>(portfolios.size());
        List<AnalysisEntity> orphans = new ArrayList<>();

        for (AnalysisEntity entity : portfolios) {
            if (entity == null) {
                continue;
            }
            String sourceId = entity.getSourceId();
            if (sourceId == null || sourceId.isBlank() || AnalysisEntityKeys.isGlobalSourceId(sourceId)) {
                kept.add(entity);
                continue;
            }
            if (demoPortfolioId != null && !demoPortfolioId.isBlank() && demoPortfolioId.equals(sourceId)) {
                kept.add(entity);
                continue;
            }
            if (liveIds.contains(sourceId)) {
                kept.add(entity);
            } else {
                orphans.add(entity);
            }
        }

        if (!orphans.isEmpty()) {
            log.warn("[OrphanGuard] Excluding {} orphan analysis entit(y/ies) for user {} (liveIds={})",
                    orphans.size(), userId, liveIds.size());
            increment("analysis.orphan.excluded", orphans.size());
            selfHealAsync(orphans);
        }
        return kept;
    }

    private void selfHealAsync(List<AnalysisEntity> orphans) {
        List<AnalysisEntity> snapshot = List.copyOf(orphans);
        CompletableFuture.runAsync(() -> {
            int deleted = 0;
            for (AnalysisEntity orphan : snapshot) {
                try {
                    repository.delete(orphan);
                    deleted++;
                    log.info("[OrphanGuard] Self-heal deleted orphan id={} sourceId={}",
                            orphan.getId(), orphan.getSourceId());
                } catch (Exception e) {
                    log.warn("[OrphanGuard] Self-heal delete failed id={}: {}",
                            orphan.getId(), e.getMessage());
                }
            }
            if (deleted > 0) {
                increment("analysis.orphan.deleted", deleted);
            }
        });
    }

    private void increment(String name, int amount) {
        MeterRegistry registry = meterRegistry.getIfAvailable();
        if (registry == null || amount <= 0) {
            return;
        }
        registry.counter(name).increment(amount);
    }
}
