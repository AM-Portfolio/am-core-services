package com.am.analysis.controller;

import com.am.analysis.service.orphan.AnalysisOrphanReconcileService;
import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Internal dig/admin trigger to purge orphan AnalysisEntity rows.
 */
@Hidden
@RestController
@RequestMapping("/v1/analysis/internal/orphan-reconcile")
@RequiredArgsConstructor
@Slf4j
public class OrphanReconcileController {

    private final AnalysisOrphanReconcileService reconcileService;

    @Value("${app.jwt.internal-secret:}")
    private String internalSecret;

    @PostMapping
    public ResponseEntity<Map<String, Object>> reconcile(
            @RequestParam(required = false) String ownerId,
            @RequestHeader(value = "X-Internal-Secret", required = false) String secret) {
        if (internalSecret == null || internalSecret.isBlank()
                || secret == null || !internalSecret.equals(secret)) {
            return ResponseEntity.status(403).body(Map.of("error", "Forbidden"));
        }

        AnalysisOrphanReconcileService.ReconcileResult result;
        if (ownerId != null && !ownerId.isBlank()) {
            log.info("[OrphanReconcile] admin trigger ownerId={}", ownerId);
            result = reconcileService.reconcileOwner(ownerId);
        } else {
            log.info("[OrphanReconcile] admin trigger all owners");
            result = reconcileService.reconcileAll();
        }
        return ResponseEntity.ok(Map.of(
                "scanned", result.scanned(),
                "deleted", result.deleted(),
                "skippedUnavailable", result.skippedUnavailable()));
    }
}
