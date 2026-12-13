package com.am.analysis.service.aggregator;

import com.am.analysis.adapter.model.AnalysisEntity;
import com.am.analysis.adapter.model.AnalysisEntityType;
import com.am.analysis.adapter.model.AnalysisHolding;
import com.am.analysis.adapter.model.components.HoldingIdentity;
import com.am.analysis.adapter.model.components.InvestmentStats;
import com.am.analysis.adapter.model.components.PerformanceSummary;
import com.am.analysis.service.LivePriceOverlayHelper;
import com.am.analysis.service.load.AnalysisEntityLoadService;
import com.am.analysis.service.load.EntityLoadResult;
import com.am.analysis.dto.DashboardSummary;
import com.am.domain.trade.TradePortfolio;
import com.am.observability.flow.FlowLogger;
import com.am.market.client.service.MarketDataClientService;
import com.am.trade.client.service.TradeClientService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class AnalysisAggregatorTest {

    @Mock
    private AnalysisEntityLoadService entityLoadService;

    @Mock
    private TradeClientService tradeClientService;

    @Mock
    private FlowLogger flowLogger;

    @Mock
    private MarketDataClientService marketDataClientService;

    @InjectMocks
    private AnalysisAggregator aggregator;

    @Test
    void matchesQualifiedQuotesWithoutUsingAnotherExchangesPrice() {
        AnalysisHolding nse = holding("NSE");
        AnalysisHolding bse = holding("BSE");
        AnalysisEntity entity = AnalysisEntity.builder().holdings(List.of(nse, bse)).build();
        when(marketDataClientService.getQuotes("NSE:FIXTURE,BSE:FIXTURE", "1D", false))
                .thenReturn(Map.of("quotes", Map.of(
                        "FIXTURE", Map.of("lastPrice", 90),
                        "NSE:FIXTURE", Map.of("lastPrice", 120),
                        "BSE_EQ|FIXTURE", Map.of("lastPrice", 110))));

        LivePriceOverlayHelper.apply(entity, aggregator.fetchLiveTicksForEntities(List.of(entity)));

        assertEquals(120.0, nse.getMarket().getCurrentPrice());
        assertEquals(110.0, bse.getMarket().getCurrentPrice());

        when(marketDataClientService.getQuotes("NSE:FIXTURE,BSE:FIXTURE", "1D", false))
                .thenReturn(Map.of("quotes", Map.of("NSE:FIXTURE", Map.of("lastPrice", 125))));
        LivePriceOverlayHelper.apply(entity, aggregator.fetchLiveTicksForEntities(List.of(entity)));

        assertEquals(125.0, nse.getMarket().getCurrentPrice());
        assertEquals(110.0, bse.getMarket().getCurrentPrice());
    }

    private static AnalysisHolding holding(String exchange) {
        return AnalysisHolding.builder()
                .identity(HoldingIdentity.builder().symbol("FIXTURE").exchange(exchange).build())
                .investment(InvestmentStats.builder().quantity(1.0).averagePrice(100.0).build())
                .build();
    }

    @Test
    void testGetOverallSummary() {
        // Setup AM Portfolio
        AnalysisEntity amPortfolio = new AnalysisEntity();
        amPortfolio.setSourceId("p1");
        amPortfolio.setPerformance(PerformanceSummary.builder()
                .totalValue(10000.0)
                .totalInvestment(8000.0)
                .dayChange(500.0)
                .build());

        // Setup Trade Portfolio
        TradePortfolio tradePortfolio = TradePortfolio.builder()
                .totalValue(new BigDecimal("5000.0"))
                .totalInvested(new BigDecimal("4000.0"))
                .currentPnl(new BigDecimal("1000.0"))
                .build();

        when(entityLoadService.loadPortfoliosForUser(eq("user1"), any()))
                .thenReturn(EntityLoadResult.of(List.of(amPortfolio), false));
        when(tradeClientService.getPortfolios("user1"))
                .thenReturn(List.of(tradePortfolio));

        // Execute
        DashboardSummary summary = aggregator.getOverallSummary("user1");

        // Verify
        assertEquals(new BigDecimal("15000.0"), summary.getTotalValue()); // 10000 + 5000
        assertEquals(new BigDecimal("12000.0"), summary.getTotalInvested()); // 8000 + 4000
        assertEquals(new BigDecimal("3000.0"), summary.getTotalGainLoss()); // 15000 - 12000
        assertEquals(25.0, summary.getTotalGainLossPercentage()); // 3000 / 12000 * 100
        assertEquals(new BigDecimal("500.0"), summary.getDayChange()); // 500 + 0 (trade assumed 0)
    }

    @Test
    void getPortfolioOverviews_toleratesNullPerformanceAmounts() {
        AnalysisEntity amPortfolio = new AnalysisEntity();
        amPortfolio.setSourceId("p-null");
        amPortfolio.setPerformance(PerformanceSummary.builder()
                .totalValue(null)
                .totalInvestment(null)
                .dayChange(null)
                .build());

        when(entityLoadService.loadPortfoliosForUser(eq("user1"), any()))
                .thenReturn(EntityLoadResult.of(List.of(amPortfolio), false));
        when(tradeClientService.getPortfolios("user1")).thenReturn(List.of());

        var overviews = aggregator.getPortfolioOverviews("user1");
        assertEquals(1, overviews.size());
        assertEquals(BigDecimal.ZERO, overviews.get(0).getTotalValue());
        assertEquals(BigDecimal.ZERO, overviews.get(0).getInvestedValue());
        assertNotNull(overviews.get(0).getDayChange());
    }

    @Test
    void getPortfolioOverviews_includesEntitiesWithNullPerformance() {
        AnalysisEntity amPortfolio = new AnalysisEntity();
        amPortfolio.setSourceId("p-no-perf");
        amPortfolio.setPerformance(null);

        when(entityLoadService.loadPortfoliosForUser(eq("user1"), any()))
                .thenReturn(EntityLoadResult.of(List.of(amPortfolio), false));
        when(tradeClientService.getPortfolios("user1")).thenReturn(List.of());

        var overviews = aggregator.getPortfolioOverviews("user1");
        assertEquals(1, overviews.size());
        assertEquals("p-no-perf", overviews.get(0).getPortfolioId());
        assertEquals(BigDecimal.ZERO, overviews.get(0).getTotalValue());
        assertEquals(BigDecimal.ZERO, overviews.get(0).getDayChange());
    }

    @Test
    void getOverallSummary_toleratesNullPerformanceAmounts() {
        AnalysisEntity amPortfolio = new AnalysisEntity();
        amPortfolio.setSourceId("p-null");
        amPortfolio.setPerformance(PerformanceSummary.builder()
                .totalValue(100.0)
                .totalInvestment(null)
                .dayChange(null)
                .build());

        when(entityLoadService.loadPortfoliosForUser(eq("user1"), any()))
                .thenReturn(EntityLoadResult.of(List.of(amPortfolio), false));
        when(tradeClientService.getPortfolios("user1")).thenReturn(List.of());

        DashboardSummary summary = aggregator.getOverallSummary("user1");
        assertEquals(new BigDecimal("100.0"), summary.getTotalValue());
        assertEquals(BigDecimal.ZERO, summary.getTotalInvested());
    }
}
