package com.am.analysis.service.load;

import com.am.analysis.adapter.model.AnalysisEntity;
import com.am.analysis.adapter.model.AnalysisEntityType;
import com.am.analysis.adapter.repository.AnalysisRepository;
import com.am.analysis.service.bootstrap.PortfolioBootstrapTrigger;
import com.am.analysis.service.orphan.AnalysisOrphanGuard;
import com.am.analysis.service.validator.AnalysisAccessValidator;
import com.am.observability.flow.FlowLogger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AnalysisEntityLoadServiceTest {

    private static final String DEMO_ID = "00000000-0000-0000-0000-000000000001";

    @Mock
    private AnalysisRepository repository;
    @Mock
    private AnalysisAccessValidator accessValidator;
    @Mock
    private PortfolioBootstrapTrigger portfolioBootstrapTrigger;
    @Mock
    private FlowLogger flowLogger;

    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private AnalysisOrphanGuard analysisOrphanGuard;

    private AnalysisEntityLoadService service;

    @BeforeEach
    void setUp() {
        service = new AnalysisEntityLoadService(
                repository, accessValidator, portfolioBootstrapTrigger, flowLogger, redisTemplate, analysisOrphanGuard);
        ReflectionTestUtils.setField(service, "demoPortfolioId", DEMO_ID);
        // Default: orphan guard is a no-op pass-through (fail-open / identity tests).
        lenient().when(analysisOrphanGuard.filterOrphans(anyString(), anyList(), any()))
                .thenAnswer(inv -> inv.getArgument(1));
    }

    @Test
    void loadPortfoliosForUser_returnsEntitiesWhenPresent() {
        AnalysisEntity entity = AnalysisEntity.builder()
                .id("PORTFOLIO_p1")
                .sourceId("p1")
                .type(AnalysisEntityType.PORTFOLIO)
                .ownerId("user1")
                .build();
        when(repository.findByOwnerIdAndType("user1", AnalysisEntityType.PORTFOLIO))
                .thenReturn(List.of(entity));

        EntityLoadResult result = service.loadPortfoliosForUser("user1", BootstrapTrigger.HTTP_READ);

        assertFalse(result.empty());
        assertEquals(1, result.entities().size());
        assertFalse(result.bootstrapRequested());
        verify(portfolioBootstrapTrigger, never()).requestBootstrap(any(), any(), any(), any());
    }

    @Test
    void loadPortfoliosForUser_collapsesSameBrokerDuplicates() {
        AnalysisEntity older = AnalysisEntity.builder()
                .id("PORTFOLIO_old")
                .sourceId("old")
                .type(AnalysisEntityType.PORTFOLIO)
                .ownerId("user1")
                .brokerType("GROW")
                .portfolioName("Groww")
                .lastUpdated(java.time.LocalDateTime.now().minusDays(1))
                .build();
        AnalysisEntity newer = AnalysisEntity.builder()
                .id("PORTFOLIO_new")
                .sourceId("new")
                .type(AnalysisEntityType.PORTFOLIO)
                .ownerId("user1")
                .brokerType("GROWW")
                .portfolioName("Groww")
                .lastUpdated(java.time.LocalDateTime.now())
                .build();
        when(repository.findByOwnerIdAndType("user1", AnalysisEntityType.PORTFOLIO))
                .thenReturn(List.of(older, newer));

        EntityLoadResult result = service.loadPortfoliosForUser("user1", BootstrapTrigger.HTTP_READ);

        assertEquals(1, result.entities().size());
        assertEquals("new", result.entities().get(0).getSourceId());
    }

    @Test
    void loadPortfoliosForUser_firesBootstrapWhenEmpty() {
        when(repository.findByOwnerIdAndType("user1", AnalysisEntityType.PORTFOLIO))
                .thenReturn(List.of());
        when(portfolioBootstrapTrigger.requestBootstrap(eq("user1"), isNull(), anyString(), isNull()))
                .thenReturn(true);

        EntityLoadResult result = service.loadPortfoliosForUser("user1", BootstrapTrigger.HTTP_READ);

        assertTrue(result.empty());
        assertTrue(result.bootstrapRequested());
        verify(portfolioBootstrapTrigger).requestBootstrap(eq("user1"), isNull(), eq("BOOTSTRAP_HTTP_READ"), isNull());
    }

    @Test
    void loadPortfoliosForUser_excludesGlobalEntities() {
        AnalysisEntity global = AnalysisEntity.builder()
                .id("PORTFOLIO_GLOBAL_user1")
                .sourceId("GLOBAL")
                .type(AnalysisEntityType.PORTFOLIO)
                .ownerId("user1")
                .build();
        when(repository.findByOwnerIdAndType("user1", AnalysisEntityType.PORTFOLIO))
                .thenReturn(List.of(global));
        when(portfolioBootstrapTrigger.requestBootstrap(any(), any(), any(), any())).thenReturn(true);

        EntityLoadResult result = service.loadPortfoliosForUser("user1", BootstrapTrigger.DASHBOARD);

        assertTrue(result.empty());
        verify(portfolioBootstrapTrigger).requestBootstrap(eq("user1"), isNull(), anyString(), isNull());
    }

    @Test
    void loadPortfoliosForUser_orphanFilterDropsGhostZerodha() {
        AnalysisEntity upstox = AnalysisEntity.builder()
                .id("PORTFOLIO_upstox-1")
                .sourceId("upstox-1")
                .type(AnalysisEntityType.PORTFOLIO)
                .ownerId("user1")
                .build();
        AnalysisEntity ghost = AnalysisEntity.builder()
                .id("PORTFOLIO_zerodha-ghost")
                .sourceId("zerodha-ghost")
                .type(AnalysisEntityType.PORTFOLIO)
                .ownerId("user1")
                .brokerType("ZERODHA")
                .build();
        when(repository.findByOwnerIdAndType("user1", AnalysisEntityType.PORTFOLIO))
                .thenReturn(List.of(upstox, ghost));
        when(analysisOrphanGuard.filterOrphans(eq("user1"), anyList(), eq(DEMO_ID)))
                .thenReturn(List.of(upstox));

        EntityLoadResult result = service.loadPortfoliosForUser("user1", BootstrapTrigger.DASHBOARD);

        assertEquals(1, result.entities().size());
        assertEquals("upstox-1", result.entities().get(0).getSourceId());
        verify(analysisOrphanGuard).filterOrphans(eq("user1"), anyList(), eq(DEMO_ID));
    }

    @Test
    void loadPortfoliosForUser_stripsDemoWhenRealPortfolioPresent() {
        AnalysisEntity demo = AnalysisEntity.builder()
                .id("PORTFOLIO_" + DEMO_ID)
                .sourceId(DEMO_ID)
                .type(AnalysisEntityType.PORTFOLIO)
                .ownerId("user1")
                .build();
        AnalysisEntity upstox = AnalysisEntity.builder()
                .id("PORTFOLIO_upstox-1")
                .sourceId("upstox-1")
                .type(AnalysisEntityType.PORTFOLIO)
                .ownerId("user1")
                .build();
        when(repository.findByOwnerIdAndType("user1", AnalysisEntityType.PORTFOLIO))
                .thenReturn(List.of(demo, upstox));

        EntityLoadResult result = service.loadPortfoliosForUser("user1", BootstrapTrigger.DASHBOARD);

        assertFalse(result.empty());
        assertEquals(1, result.entities().size());
        assertEquals("upstox-1", result.entities().get(0).getSourceId());
        verify(portfolioBootstrapTrigger, never()).requestBootstrap(any(), any(), any(), any());
    }

    @Test
    void loadPortfoliosForUser_keepsDemoWhenOnlyDemoPresent() {
        AnalysisEntity demo = AnalysisEntity.builder()
                .id("PORTFOLIO_" + DEMO_ID)
                .sourceId(DEMO_ID)
                .type(AnalysisEntityType.PORTFOLIO)
                .ownerId("user1")
                .build();
        when(repository.findByOwnerIdAndType("user1", AnalysisEntityType.PORTFOLIO))
                .thenReturn(List.of(demo));

        EntityLoadResult result = service.loadPortfoliosForUser("user1", BootstrapTrigger.DASHBOARD);

        assertFalse(result.empty());
        assertEquals(1, result.entities().size());
        assertEquals(DEMO_ID, result.entities().get(0).getSourceId());
        assertFalse(result.bootstrapRequested());
        verify(portfolioBootstrapTrigger, never()).requestBootstrap(any(), any(), any(), any());
    }

    @Test
    void loadPortfoliosForUser_injectedDemoStillRequestsBootstrap() {
        when(repository.findByOwnerIdAndType("user1", AnalysisEntityType.PORTFOLIO))
                .thenReturn(List.of());
        AnalysisEntity sharedDemo = AnalysisEntity.builder()
                .id("PORTFOLIO_" + DEMO_ID)
                .sourceId(DEMO_ID)
                .type(AnalysisEntityType.PORTFOLIO)
                .ownerId("demo-owner")
                .build();
        when(repository.findById("PORTFOLIO_" + DEMO_ID)).thenReturn(Optional.of(sharedDemo));
        when(portfolioBootstrapTrigger.requestBootstrap(eq("user1"), isNull(), anyString(), isNull()))
                .thenReturn(true);

        EntityLoadResult result = service.loadPortfoliosForUser("user1", BootstrapTrigger.DASHBOARD);

        assertFalse(result.empty());
        assertEquals(1, result.entities().size());
        assertEquals(DEMO_ID, result.entities().get(0).getSourceId());
        assertEquals("user1", result.entities().get(0).getOwnerId());
        assertTrue(result.bootstrapRequested());
        verify(portfolioBootstrapTrigger).requestBootstrap(eq("user1"), isNull(), eq("BOOTSTRAP_HTTP_READ"), isNull());
    }

    @Test
    void loadOne_returnsEntityWhenFound() {
        AnalysisEntity entity = AnalysisEntity.builder()
                .id("PORTFOLIO_p1")
                .sourceId("p1")
                .type(AnalysisEntityType.PORTFOLIO)
                .ownerId("user1")
                .build();
        when(repository.findById("PORTFOLIO_p1")).thenReturn(Optional.of(entity));
        doNothing().when(accessValidator).verifyAccess(entity, "user1");

        EntityLoadResult result = service.loadOne(
                EntityLoadRequest.onePortfolio("p1", "user1", BootstrapTrigger.HTTP_READ));

        assertFalse(result.empty());
        assertEquals("p1", result.entities().get(0).getSourceId());
    }

    @Test
    void loadOne_firesBootstrapWhenMissing() {
        when(repository.findById("PORTFOLIO_p1")).thenReturn(Optional.empty());
        when(portfolioBootstrapTrigger.requestBootstrap(eq("user1"), eq("p1"), anyString(), isNull()))
                .thenReturn(true);

        EntityLoadResult result = service.loadOne(
                EntityLoadRequest.onePortfolio("p1", "user1", BootstrapTrigger.HTTP_READ));

        assertTrue(result.empty());
        assertTrue(result.bootstrapRequested());
    }

    @Test
    void loadGlobalPortfolio_returnsMatchingOwner() {
        AnalysisEntity global = AnalysisEntity.builder()
                .id("PORTFOLIO_GLOBAL_user1")
                .ownerId("user1")
                .build();
        when(repository.findById("PORTFOLIO_GLOBAL_user1")).thenReturn(Optional.of(global));

        assertTrue(service.loadGlobalPortfolio("user1").isPresent());
    }
}
