package com.am.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PaperOrderBodyTest {
    @Test
    void paperOrderBodyMatchesOmsContract() {
        Map<String, Object> b = WriteTools.paperOrderBody("w-1", "TCS", "BUY", 5);
        assertEquals("w-1", b.get("walletId"));
        assertEquals("PAPER", b.get("venue"));
        assertEquals("EQUITY", b.get("instrumentType"));
        assertEquals("MARKET", b.get("orderType"));
        assertEquals("5", b.get("quantity"));
        assertEquals("SELL", WriteTools.paperOrderBody("w", "TCS", "SELL", 1).get("side"));
    }

    @Test
    void firstWalletIdReadsOmsEnvelope() {
        Object resp = Map.of("data", Map.of("items", List.of(Map.of("walletId", "abc", "kind", "PAPER"))));
        assertEquals("abc", WriteTools.firstWalletId(resp));
        assertNull(WriteTools.firstWalletId(Map.of("data", Map.of("items", List.of()))));
        assertNull(WriteTools.firstWalletId(null));
    }

    @Test
    void journalBodyHasContentAndEntryDate() {
        Map<String, Object> b = WriteTools.journalEntryBody("general", "T", "note", "calm");
        assertEquals("GENERAL", b.get("symbol"));
        assertEquals("note", b.get("content"));
        assertTrue(b.get("entryDate") != null);
        assertTrue(!b.containsKey("notes") && !b.containsKey("userId"));
    }

    @Test
    void basketDraftMapsItemsToQuantityOverrides() {
        Map<String, Object> b = WriteTools.basketDraftBody("u", "p1", "My", 100.0,
                List.of(Map.of("symbol", "tcs", "quantity", 2), Map.of("symbol", "INFY", "qty", 3)));
        assertEquals("p1", b.get("sourcePortfolioId"));
        assertEquals("My", b.get("basketName"));
        assertEquals("CUSTOM-MY", b.get("etfIsin"));
        assertEquals(Map.of("TCS", 2, "INFY", 3), b.get("manualQtyOverrides"));
    }

    @Test
    void pickPortfolioPrefersPaper() {
        Object resp = Map.of("items", List.of(Map.of("portfolioId", "a", "kind", "BROKER"), Map.of("portfolioId", "b", "kind", "PAPER")));
        assertEquals("b", WriteTools.pickPortfolioId(resp));
        assertEquals("a", WriteTools.pickPortfolioId(List.of(Map.of("id", "a"))));
        assertNull(WriteTools.pickPortfolioId(null));
    }
}
