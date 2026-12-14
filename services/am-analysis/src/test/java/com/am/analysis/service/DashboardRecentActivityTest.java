package com.am.analysis.service;

import com.am.analysis.adapter.model.AnalysisEntity;
import com.am.analysis.adapter.model.AnalysisHolding;
import com.am.analysis.adapter.model.components.HoldingIdentity;
import com.am.analysis.adapter.model.components.InvestmentStats;
import com.am.analysis.adapter.model.components.MarketStats;
import com.am.analysis.dto.ActivityFilter;
import com.am.analysis.dto.ActivityItem;
import com.am.analysis.metrics.AnalysisBusinessMetrics;
import com.am.analysis.service.aggregator.AnalysisAggregator;
import com.am.analysis.service.bootstrap.PortfolioBootstrapTrigger;
import com.am.analysis.service.load.AnalysisEntityLoadService;
import com.am.analysis.service.load.BootstrapTrigger;
import com.am.analysis.service.load.EntityLoadResult;
import com.am.kafka.config.KafkaTopics;
import com.am.observability.flow.FlowLogger;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DashboardRecentActivityTest {

    @Mock private AnalysisAggregator aggregator;
    @Mock private AnalysisEntityLoadService entityLoadService;
    @Mock private KafkaTemplate<String, String> kafkaTemplate;
    @Mock private DashboardSnapshotService snapshotService;
    @Mock private FlowLogger flowLogger;
    @Mock private AnalysisBusinessMetrics businessMetrics;
    @Mock private PortfolioBootstrapTrigger portfolioBootstrapTrigger;
    @Spy private ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    @InjectMocks private DashboardAnalysisService service;

    @Test
    void getRecentActivityTreatsCostOnlyAsUnavailableAndRequestsNavForExistingHoldings() {
        var entity = AnalysisEntity.builder().sourceId("portfolio-fixture").holdings(List.of(
                holding("INF123456789", 100.0, MarketStats.PRICE_COST),
                holding("FLAT", 100.0, MarketStats.PRICE_QUOTE),
                holding("INF123456780", 112.5, MarketStats.PRICE_NAV))).build();
        when(entityLoadService.loadPortfoliosForUser("fixture", BootstrapTrigger.DASHBOARD))
                .thenReturn(EntityLoadResult.of(List.of(entity), false));

        var response = service.getRecentActivity("fixture", ActivityFilter.builder().size(10).build());

        Map<String, ActivityItem> rows = response.getItems().stream()
                .collect(Collectors.toMap(ActivityItem::getSymbol, Function.identity()));
        assertNull(rows.get("INF123456789").getProfitLossPercent());
        assertEquals(0.0, rows.get("FLAT").getProfitLossPercent());
        assertEquals(12.5, rows.get("INF123456780").getProfitLossPercent());
        assertEquals(1, response.getTotalWinning());
        verify(portfolioBootstrapTrigger).requestBootstrap("fixture", "portfolio-fixture", "DASHBOARD_ACTIVITY_NAV", null);
    }

    @Test
    void streamingUsesQualifiedTicksAndKeepsUnavailablePnlNull() throws Exception {
        var entity = AnalysisEntity.builder().lastUpdated(LocalDateTime.of(2026, 1, 1, 0, 0)).holdings(List.of(
                holding("FIXTURE", 100.0, MarketStats.PRICE_COST),
                holding("INF123456789", 100.0, MarketStats.PRICE_COST))).build();
        when(entityLoadService.loadPortfoliosForUser("fixture", BootstrapTrigger.DASHBOARD))
                .thenReturn(EntityLoadResult.of(List.of(entity), false));

        service.publishDashboardActivity("fixture", Map.of("NSE:FIXTURE", new LivePriceTick(120.0, null)));

        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
        verify(kafkaTemplate).send(eq(KafkaTopics.DASHBOARD_ACTIVITY_UPDATE), eq("fixture"), payload.capture());
        var items = objectMapper.readTree(payload.getValue()).path("data").path("items");
        assertEquals(20.0, items.get(0).path("profitLossPercent").asDouble());
        assertTrue(items.get(1).path("profitLossPercent").isNull());
        verifyNoInteractions(portfolioBootstrapTrigger);
    }

    @Test
    void classifiesPricedHoldingsByDailyMoveWhenPurchaseCostIsMissing() {
        var winner = holding("DAILY_WIN", 110.0, MarketStats.PRICE_QUOTE);
        winner.getInvestment().setAveragePrice(null);
        winner.getMarket().setDayChange(10.0);
        winner.getMarket().setDayChangePercentage(10.0);
        var loser = holding("DAILY_LOSS", 90.0, MarketStats.PRICE_NAV);
        loser.getInvestment().setAveragePrice(null);
        loser.getMarket().setDayChange(-10.0);
        loser.getMarket().setDayChangePercentage(-10.0);
        var costOnly = holding("COST_ONLY", 100.0, MarketStats.PRICE_COST);
        costOnly.getInvestment().setAveragePrice(null);
        costOnly.getMarket().setDayChange(5.0);
        var totalWinner = holding("TOTAL_WIN", 110.0, MarketStats.PRICE_QUOTE);
        totalWinner.getMarket().setDayChange(-5.0);

        var entity = AnalysisEntity.builder().sourceId("portfolio-fixture")
                .holdings(List.of(winner, loser, costOnly, totalWinner)).build();
        when(entityLoadService.loadPortfoliosForUser("fixture", BootstrapTrigger.DASHBOARD))
                .thenReturn(EntityLoadResult.of(List.of(entity), false));

        var response = service.getRecentActivity("fixture", ActivityFilter.builder().size(10).build());
        Map<String, ActivityItem> rows = response.getItems().stream()
                .collect(Collectors.toMap(ActivityItem::getSymbol, Function.identity()));

        assertEquals("WIN", rows.get("DAILY_WIN").getStatus());
        assertNull(rows.get("DAILY_WIN").getProfitLossPercent());
        assertEquals(10.0, rows.get("DAILY_WIN").getDayChangePercent());
        assertEquals("LOSS", rows.get("DAILY_LOSS").getStatus());
        assertFalse(rows.get("DAILY_LOSS").isPositive());
        assertEquals("NEUTRAL", rows.get("COST_ONLY").getStatus());
        assertEquals("WIN", rows.get("TOTAL_WIN").getStatus());
        assertEquals(2, response.getTotalWinning());
        assertEquals(1, response.getTotalLosing());

        var losses = service.getRecentActivity("fixture", ActivityFilter.builder()
                .status("LOSS").size(10).build());
        assertEquals(1, losses.getTotalItems());
        assertEquals("DAILY_LOSS", losses.getItems().get(0).getSymbol());
    }

    private static AnalysisHolding holding(String symbol, double price, String source) {
        return AnalysisHolding.builder()
                .identity(HoldingIdentity.builder().symbol(symbol).build())
                .investment(InvestmentStats.builder().quantity(1.0).averagePrice(100.0).currentValue(price).build())
                .market(MarketStats.builder().currentPrice(price).priceSource(source).build())
                .build();
    }
}
