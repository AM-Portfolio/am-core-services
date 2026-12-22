package com.am.mcp.tools;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PortfolioSummaryFallbackTest {

    @Test
    void zeroAnalysisSummaryIsEmpty() {
        assertTrue(PortfolioTools.isEmptySummary(Map.of("currentValue", 0.0, "investmentValue", 0.0)));
        assertFalse(PortfolioTools.isEmptySummary(Map.of("currentValue", 10.0, "investmentValue", 0.0)));
    }

    @Test
    void liveSummaryKeepsScalarsAndDropsNestedMaps() {
        Map<String, Object> live = PortfolioTools.toCompactSummary(Map.of(
                "currentValue", 125000.5,
                "investmentValue", 100000.0,
                "totalGainLoss", 25000.5,
                "sectorialHoldings", Map.of("IT", List.of())));
        assertNotNull(live);
        assertEquals(125000.5, live.get("totalValue"));
        assertEquals(100000.0, live.get("totalInvested"));
        assertFalse(live.containsKey("sectorialHoldings"));
        assertEquals("am-portfolio-live", live.get("source"));
    }

    @Test
    void zeroLiveSummaryIsIgnored() {
        assertNull(PortfolioTools.toCompactSummary(Map.of("currentValue", 0, "investmentValue", 0)));
    }
}
