package com.am.analysis.service.orphan;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Slf4j
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "am.analysis.orphan-reconcile", name = "enabled", havingValue = "true")
public class AnalysisOrphanReconcileScheduler {

    private final AnalysisOrphanReconcileService reconcileService;

    @Scheduled(cron = "${am.analysis.orphan-reconcile.cron:0 15 * * * *}")
    public void runHourly() {
        log.info("[OrphanReconcile] scheduled sweep starting");
        AnalysisOrphanReconcileService.ReconcileResult result = reconcileService.reconcileAll();
        log.info("[OrphanReconcile] scheduled sweep finished deleted={}", result.deleted());
    }
}
