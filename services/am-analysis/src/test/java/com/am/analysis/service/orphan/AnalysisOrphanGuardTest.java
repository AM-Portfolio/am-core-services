package com.am.analysis.service.orphan;

import com.am.analysis.adapter.model.AnalysisEntity;
import com.am.analysis.adapter.model.AnalysisEntityType;
import com.am.analysis.adapter.repository.AnalysisRepository;
import com.am.analysis.client.LivePortfolioIdClient;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AnalysisOrphanGuardTest {

    @Mock
    private LivePortfolioIdClient livePortfolioIdClient;
    @Mock
    private AnalysisRepository repository;
    @Mock
    private ObjectProvider<io.micrometer.core.instrument.MeterRegistry> meterRegistry;

    private AnalysisOrphanGuard guard;

    @BeforeEach
    void setUp() {
        when(meterRegistry.getIfAvailable()).thenReturn(new SimpleMeterRegistry());
        guard = new AnalysisOrphanGuard(livePortfolioIdClient, repository, meterRegistry);
    }

    @Test
    void filterOrphans_failOpenWhenLiveIdsUnavailable() {
        AnalysisEntity ghost = entity("ghost", "ZERODHA");
        when(livePortfolioIdClient.fetchLivePortfolioIds("user1")).thenReturn(Optional.empty());

        List<AnalysisEntity> result = guard.filterOrphans("user1", List.of(ghost), null);

        assertEquals(1, result.size());
        verify(repository, never()).delete(any());
    }

    @Test
    void filterOrphans_keepsLiveDropsGhostAndSelfHeals() {
        AnalysisEntity live = entity("upstox-1", "UPSTOX");
        AnalysisEntity ghost = entity("zerodha-ghost", "ZERODHA");
        when(livePortfolioIdClient.fetchLivePortfolioIds("user1"))
                .thenReturn(Optional.of(Set.of("upstox-1")));

        List<AnalysisEntity> result = guard.filterOrphans("user1", List.of(live, ghost), null);

        assertEquals(1, result.size());
        assertEquals("upstox-1", result.get(0).getSourceId());
        verify(repository, timeout(2000)).delete(ghost);
    }

    @Test
    void filterOrphans_keepsDemoEvenIfNotInLiveSet() {
        String demoId = "demo-1";
        AnalysisEntity demo = entity(demoId, "DEMO");
        when(livePortfolioIdClient.fetchLivePortfolioIds("user1"))
                .thenReturn(Optional.of(Set.of()));

        List<AnalysisEntity> result = guard.filterOrphans("user1", List.of(demo), demoId);

        assertEquals(1, result.size());
        verify(repository, never()).delete(any());
    }

    private static AnalysisEntity entity(String sourceId, String broker) {
        return AnalysisEntity.builder()
                .id("PORTFOLIO_" + sourceId)
                .sourceId(sourceId)
                .type(AnalysisEntityType.PORTFOLIO)
                .ownerId("user1")
                .brokerType(broker)
                .build();
    }
}
