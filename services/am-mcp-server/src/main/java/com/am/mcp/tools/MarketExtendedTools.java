package com.am.mcp.tools;

import com.am.mcp.client.MarketExtendedApiClient;
import com.am.mcp.util.ResponseHelper;
import com.am.mcp.util.UserIdResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Phase 2b Market MCP tools (Waves M1–M4):
 * - M1: Index performance, technicals, seasonality, heatmap, monthly performance, IPOs (10 reads)
 * - M2: Option chain, OI, OI change, futures quote (4 reads)
 * - M3: FII/DII flows, market calendar, fundamentals (9 reads)
 * - M4: Brokerage & margin calculators (2 compute) + Watchlist T1 writes (3 writes, NO delete)
 */
@Slf4j
@Service
@ConditionalOnProperty(prefix = "am.tools.market-extended", name = "enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class MarketExtendedTools {

    private static final Pattern SYMBOL_PATTERN = Pattern.compile("^[A-Za-z0-9._&\\- ]{1,40}$");

    private final MarketExtendedApiClient client;
    private final ResponseHelper response;

    private String cleanSymbol(String symbol) {
        if (symbol == null || symbol.isBlank()) {
            return null;
        }
        String trimmed = symbol.trim().toUpperCase();
        return SYMBOL_PATTERN.matcher(trimmed).matches() ? trimmed : null;
    }

    private String invalidSymbol(String tool, String symbol) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("error", "INVALID_SYMBOL");
        out.put("tool", tool);
        out.put("symbol", symbol);
        out.put("message", "Invalid or empty market symbol. Use a valid NSE/BSE ticker like RELIANCE, TCS, or NIFTY 50.");
        out.put("asOf", Instant.now().toString());
        return response.toJson(out);
    }

    private String wrapWithAsOf(Object payload, Map<String, Object> extra) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("asOf", Instant.now().toString());
        out.put("data", payload);
        if (extra != null) {
            out.putAll(extra);
        }
        return response.toJson(out);
    }

    // ── Wave M1: Indices, Technicals, IPOs ────────────────────────────────────

    @Tool(name = "get_index_performance",
          description = "[market] Get performance metrics for an index (e.g. NIFTY 50, NIFTY BANK). Informational only; no buy/sell advice.")
    public String getIndexPerformance(
            @ToolParam(description = "Index symbol (e.g. NIFTY 50).") String indexSymbol,
            @ToolParam(description = "Timeframe e.g. 1D, 1W, 1M, 1Y (optional).") String timeFrame) {
        String sym = cleanSymbol(indexSymbol != null && !indexSymbol.isBlank() ? indexSymbol : "NIFTY 50");
        if (sym == null) return invalidSymbol("get_index_performance", indexSymbol);
        try {
            return wrapWithAsOf(client.get("/v1/analysis/index-performance", Map.of(
                    "indexSymbol", sym,
                    "timeFrame", timeFrame != null ? timeFrame : "1M"
            )), null);
        } catch (Exception e) {
            return response.errorJson("get_index_performance", e);
        }
    }

    @Tool(name = "get_available_indices",
          description = "[market] List all supported Indian market indices available for tracking.")
    public String getAvailableIndices() {
        try {
            return wrapWithAsOf(client.get("/v1/indices/available", Map.of()), null);
        } catch (Exception e) {
            return response.errorJson("get_available_indices", e);
        }
    }

    @Tool(name = "get_technical_analysis",
          description = "[market] Get technical indicators (RSI, MACD, moving averages, support/resistance) for a symbol. Informational only; no buy/sell advice.")
    public String getTechnicalAnalysis(
            @ToolParam(description = "NSE stock or index symbol (e.g. RELIANCE).") String symbol,
            @ToolParam(description = "Interval e.g. DAY, WEEK (optional).") String interval) {
        String sym = cleanSymbol(symbol);
        if (sym == null) return invalidSymbol("get_technical_analysis", symbol);
        try {
            return wrapWithAsOf(client.get("/v1/analysis/technical", Map.of(
                    "symbol", sym,
                    "interval", interval != null ? interval : "DAY"
            )), null);
        } catch (Exception e) {
            return response.errorJson("get_technical_analysis", e);
        }
    }

    @Tool(name = "get_seasonality",
          description = "[market] Get historical seasonality patterns by month for a stock or index. Informational only.")
    public String getSeasonality(
            @ToolParam(description = "NSE stock or index symbol (e.g. NIFTY 50).") String symbol) {
        String sym = cleanSymbol(symbol);
        if (sym == null) return invalidSymbol("get_seasonality", symbol);
        try {
            return wrapWithAsOf(client.get("/v1/analysis/seasonality", Map.of("symbol", sym)), null);
        } catch (Exception e) {
            return response.errorJson("get_seasonality", e);
        }
    }

    @Tool(name = "get_market_heatmap",
          description = "[market] Get market sector/constituent heatmap for an index (default NIFTY 50).")
    public String getMarketHeatmap(
            @ToolParam(description = "Index symbol e.g. NIFTY 50 (optional).") String indexSymbol) {
        String sym = cleanSymbol(indexSymbol != null && !indexSymbol.isBlank() ? indexSymbol : "NIFTY 50");
        if (sym == null) return invalidSymbol("get_market_heatmap", indexSymbol);
        try {
            return wrapWithAsOf(client.get("/v1/analysis/heatmap", Map.of("indexSymbol", sym)), null);
        } catch (Exception e) {
            return response.errorJson("get_market_heatmap", e);
        }
    }

    @Tool(name = "get_monthly_performance",
          description = "[market] Get monthly returns table for a stock or index.")
    public String getMonthlyPerformance(
            @ToolParam(description = "NSE stock or index symbol (e.g. TCS).") String symbol) {
        String sym = cleanSymbol(symbol);
        if (sym == null) return invalidSymbol("get_monthly_performance", symbol);
        try {
            return wrapWithAsOf(client.get("/v1/analysis/performance/monthly", Map.of("symbol", sym)), null);
        } catch (Exception e) {
            return response.errorJson("get_monthly_performance", e);
        }
    }

    @Tool(name = "get_ipo_list",
          description = "[market] List active, upcoming, and recently closed Indian IPOs.")
    public String getIpoList(
            @ToolParam(description = "Optional status filter: OPEN, UPCOMING, CLOSED.") String status) {
        try {
            Map<String, Object> q = new LinkedHashMap<>();
            if (status != null && !status.isBlank()) q.put("status", status.toUpperCase());
            return wrapWithAsOf(client.get("/v1/ipo", q), null);
        } catch (Exception e) {
            return response.errorJson("get_ipo_list", e);
        }
    }

    @Tool(name = "get_ipo_detail",
          description = "[market] Get detailed IPO prospectus summary, price band, lot size, and dates for an IPO symbol.")
    public String getIpoDetail(
            @ToolParam(description = "IPO symbol or slug.") String symbol) {
        String sym = cleanSymbol(symbol);
        if (sym == null) return invalidSymbol("get_ipo_detail", symbol);
        try {
            return wrapWithAsOf(client.get("/v1/ipo/" + sym, Map.of()), null);
        } catch (Exception e) {
            return response.errorJson("get_ipo_detail", e);
        }
    }

    @Tool(name = "get_ipo_subscription",
          description = "[market] Get IPO subscription status across QIB, NII, and Retail categories.")
    public String getIpoSubscription(
            @ToolParam(description = "IPO symbol.") String symbol,
            @ToolParam(description = "IPO open date YYYY-MM-DD (optional).") String openDate) {
        String sym = cleanSymbol(symbol);
        if (sym == null) return invalidSymbol("get_ipo_subscription", symbol);
        try {
            String path = (openDate != null && !openDate.isBlank())
                    ? "/v1/ipo/" + sym + "/" + openDate.trim() + "/subscription"
                    : "/v1/ipo/" + sym + "/subscription";
            return wrapWithAsOf(client.get(path, Map.of()), null);
        } catch (Exception e) {
            return response.errorJson("get_ipo_subscription", e);
        }
    }

    @Tool(name = "get_ipo_calendar",
          description = "[market] Get upcoming IPO calendar dates (open, close, allotment, listing).")
    public String getIpoCalendar() {
        try {
            return wrapWithAsOf(client.get("/v1/market-data/ipo", Map.of()), null);
        } catch (Exception e) {
            return response.errorJson("get_ipo_calendar", e);
        }
    }

    // ── Wave M2: Options & Futures (F&O) ──────────────────────────────────────

    @Tool(name = "get_option_chain",
          description = "[market] Get NSE option chain (CE/PE strikes, LTP, OI, IV) for an underlying symbol and expiry. Requires active Upstox session.")
    public String getOptionChain(
            @ToolParam(description = "Underlying symbol (e.g. NIFTY, BANKNIFTY, RELIANCE).") String symbol,
            @ToolParam(description = "Expiry date YYYY-MM-DD (optional).") String expiryDate) {
        String sym = cleanSymbol(symbol);
        if (sym == null) return invalidSymbol("get_option_chain", symbol);
        try {
            Map<String, Object> q = new LinkedHashMap<>();
            q.put("symbol", sym);
            if (expiryDate != null && !expiryDate.isBlank()) q.put("expiryDate", expiryDate.trim());
            return wrapWithAsOf(client.get("/v1/market-data/option-chain", q), null);
        } catch (Exception e) {
            return response.errorJson("get_option_chain", e);
        }
    }

    @Tool(name = "get_oi_data",
          description = "[market] Get Open Interest (OI) distribution for an F&O symbol.")
    public String getOiData(
            @ToolParam(description = "F&O underlying symbol (e.g. NIFTY, BANKNIFTY).") String symbol) {
        String sym = cleanSymbol(symbol);
        if (sym == null) return invalidSymbol("get_oi_data", symbol);
        try {
            return wrapWithAsOf(client.get("/v1/market-info/oi", Map.of("symbol", sym)), null);
        } catch (Exception e) {
            return response.errorJson("get_oi_data", e);
        }
    }

    @Tool(name = "get_oi_change",
          description = "[market] Get Change in Open Interest (buildup / unwinding) for an F&O symbol.")
    public String getOiChange(
            @ToolParam(description = "F&O underlying symbol (e.g. NIFTY, BANKNIFTY).") String symbol) {
        String sym = cleanSymbol(symbol);
        if (sym == null) return invalidSymbol("get_oi_change", symbol);
        try {
            return wrapWithAsOf(client.get("/v1/market-info/change-oi", Map.of("symbol", sym)), null);
        } catch (Exception e) {
            return response.errorJson("get_oi_change", e);
        }
    }

    @Tool(name = "get_futures_quote",
          description = "[market] Get futures quote via live quotes fallback (gap logged: no dedicated /futures route in am-market-data yet).")
    public String getFuturesQuote(
            @ToolParam(description = "Futures trading symbol (e.g. NIFTY26DECFUT).") String symbol) {
        String sym = cleanSymbol(symbol);
        if (sym == null) return invalidSymbol("get_futures_quote", symbol);
        try {
            Object payload = client.get("/v1/market-data/quotes", Map.of("symbols", sym));
            return wrapWithAsOf(payload, Map.of(
                    "routeGap", "am-market-data has no dedicated /v1/market-data/futures route; routed via /v1/market-data/quotes"
            ));
        } catch (Exception e) {
            return response.errorJson("get_futures_quote", e);
        }
    }

    // ── Wave M3: Flows, Market Calendar, Fundamentals ─────────────────────────

    @Tool(name = "get_fii_dii_flows",
          description = "[market] Get latest FII and DII institutional cash/F&O net buy/sell flows.")
    public String getFiiDiiFlows() {
        try {
            return wrapWithAsOf(client.get("/v1/market-info/flows-overview", Map.of()), null);
        } catch (Exception e) {
            return response.errorJson("get_fii_dii_flows", e);
        }
    }

    @Tool(name = "get_market_status",
          description = "[market] Check whether NSE/BSE markets are currently OPEN, PRE_OPEN, or CLOSED.")
    public String getMarketStatus() {
        try {
            return wrapWithAsOf(client.get("/v1/market-calendar/status", Map.of()), null);
        } catch (Exception e) {
            return response.errorJson("get_market_status", e);
        }
    }

    @Tool(name = "get_market_holidays",
          description = "[market] List NSE/BSE market trading holidays for the year.")
    public String getMarketHolidays(
            @ToolParam(description = "Optional year e.g. 2026.") Integer year) {
        try {
            Map<String, Object> q = new LinkedHashMap<>();
            if (year != null) q.put("year", year);
            return wrapWithAsOf(client.get("/v1/market-calendar/holidays", q), null);
        } catch (Exception e) {
            return response.errorJson("get_market_holidays", e);
        }
    }

    @Tool(name = "get_company_profile",
          description = "[market] Get company fundamental profile (sector, industry, market cap, description) for a stock.")
    public String getCompanyProfile(@ToolParam(description = "NSE stock symbol (e.g. INFY).") String symbol) {
        String sym = cleanSymbol(symbol);
        if (sym == null) return invalidSymbol("get_company_profile", symbol);
        try {
            return wrapWithAsOf(client.get("/v1/fundamentals/" + sym + "/profile", Map.of()), null);
        } catch (Exception e) {
            return response.errorJson("get_company_profile", e);
        }
    }

    @Tool(name = "get_financial_ratios",
          description = "[market] Get key valuation and financial ratios (P/E, P/B, ROE, ROCE, Debt/Equity) for a stock.")
    public String getFinancialRatios(@ToolParam(description = "NSE stock symbol (e.g. TCS).") String symbol) {
        String sym = cleanSymbol(symbol);
        if (sym == null) return invalidSymbol("get_financial_ratios", symbol);
        try {
            return wrapWithAsOf(client.get("/v1/fundamentals/" + sym + "/ratios", Map.of()), null);
        } catch (Exception e) {
            return response.errorJson("get_financial_ratios", e);
        }
    }

    @Tool(name = "get_financials",
          description = "[market] Get income statement, balance sheet, and cash flow statements for a stock.")
    public String getFinancials(@ToolParam(description = "NSE stock symbol (e.g. HDFCBANK).") String symbol) {
        String sym = cleanSymbol(symbol);
        if (sym == null) return invalidSymbol("get_financials", symbol);
        try {
            return wrapWithAsOf(client.get("/v1/fundamentals/" + sym + "/financials", Map.of()), null);
        } catch (Exception e) {
            return response.errorJson("get_financials", e);
        }
    }

    @Tool(name = "get_shareholding",
          description = "[market] Get promoter, FII, DII, and retail shareholding pattern for a stock.")
    public String getShareholding(@ToolParam(description = "NSE stock symbol (e.g. RELIANCE).") String symbol) {
        String sym = cleanSymbol(symbol);
        if (sym == null) return invalidSymbol("get_shareholding", symbol);
        try {
            return wrapWithAsOf(client.get("/v1/fundamentals/" + sym + "/shareholding", Map.of()), null);
        } catch (Exception e) {
            return response.errorJson("get_shareholding", e);
        }
    }

    @Tool(name = "get_corporate_actions",
          description = "[market] Get dividends, stock splits, bonus issues, and AGM dates for a stock.")
    public String getCorporateActions(@ToolParam(description = "NSE stock symbol (e.g. ITC).") String symbol) {
        String sym = cleanSymbol(symbol);
        if (sym == null) return invalidSymbol("get_corporate_actions", symbol);
        try {
            return wrapWithAsOf(client.get("/v1/fundamentals/" + sym + "/corporate-actions", Map.of()), null);
        } catch (Exception e) {
            return response.errorJson("get_corporate_actions", e);
        }
    }

    @Tool(name = "get_peers",
          description = "[market] Get sector peer companies and comparison metrics for a stock.")
    public String getPeers(@ToolParam(description = "NSE stock symbol (e.g. ICICIBANK).") String symbol) {
        String sym = cleanSymbol(symbol);
        if (sym == null) return invalidSymbol("get_peers", symbol);
        try {
            return wrapWithAsOf(client.get("/v1/fundamentals/" + sym + "/peers", Map.of()), null);
        } catch (Exception e) {
            return response.errorJson("get_peers", e);
        }
    }

    // ── Wave M4: Calculators (compute) + Watchlist T1 writes (NO delete) ──────

    @Tool(name = "calculate_brokerage",
          description = "[market] Compute brokerage, STT, GST, SEBI charges, and net breakeven for a trade (read-only compute).")
    public String calculateBrokerage(
            @ToolParam(description = "Segment: EQUITY_DELIVERY, EQUITY_INTRADAY, FNO_FUTURES, FNO_OPTIONS.") String segment,
            @ToolParam(description = "Buy price in INR.") Double buyPrice,
            @ToolParam(description = "Sell price in INR.") Double sellPrice,
            @ToolParam(description = "Share quantity.") Integer quantity) {
        if (quantity == null || quantity <= 0) {
            return response.toJson(Map.of("error", "INVALID_QUANTITY", "message", "quantity must be > 0"));
        }
        try {
            return wrapWithAsOf(client.post("/v1/brokerage/calculate", Map.of(
                    "segment", segment != null ? segment : "EQUITY_DELIVERY",
                    "buyPrice", buyPrice != null ? buyPrice : 0.0,
                    "sellPrice", sellPrice != null ? sellPrice : 0.0,
                    "quantity", quantity
            )), null);
        } catch (Exception e) {
            return response.errorJson("calculate_brokerage", e);
        }
    }

    @Tool(name = "calculate_margin",
          description = "[market] Compute required SPAN/exposure margin for an equity or F&O order (read-only compute).")
    public String calculateMargin(
            @ToolParam(description = "NSE symbol (e.g. RELIANCE or NIFTY).") String symbol,
            @ToolParam(description = "BUY or SELL.") String side,
            @ToolParam(description = "Quantity.") Integer quantity,
            @ToolParam(description = "Price in INR.") Double price,
            @ToolParam(description = "Product: CNC, MIS, NRML.") String product) {
        String sym = cleanSymbol(symbol);
        if (sym == null) return invalidSymbol("calculate_margin", symbol);
        if (quantity == null || quantity <= 0) {
            return response.toJson(Map.of("error", "INVALID_QUANTITY", "message", "quantity must be > 0"));
        }
        try {
            return wrapWithAsOf(client.post("/v1/margin/calculate", Map.of(
                    "symbol", sym,
                    "side", side != null ? side.toUpperCase() : "BUY",
                    "quantity", quantity,
                    "price", price != null ? price : 0.0,
                    "product", product != null ? product.toUpperCase() : "CNC"
            )), null);
        } catch (Exception e) {
            return response.errorJson("calculate_margin", e);
        }
    }

    @Tool(name = "create_watchlist",
          description = "[market][write][T1] Create a new user-scoped watchlist (owner = JWT sub). Requires HITL confirmation.")
    public String createWatchlist(
            @ToolParam(description = "Watchlist name.") String name,
            @ToolParam(description = "Optional description.") String description) {
        try {
            String owner = UserIdResolver.requireJwtUserId();
            return response.toJson(client.post("/v1/watchlists", Map.of(
                    "userId", owner,
                    "name", name,
                    "description", description != null ? description : ""
            )));
        } catch (Exception e) {
            return response.errorJson("create_watchlist", e);
        }
    }

    @Tool(name = "add_watchlist_item",
          description = "[market][write][T1] Add a stock symbol to one of the authenticated user's watchlists. Requires HITL confirmation.")
    public String addWatchlistItem(
            @ToolParam(description = "Watchlist ID.") String watchlistId,
            @ToolParam(description = "NSE stock symbol (e.g. TCS).") String symbol) {
        String sym = cleanSymbol(symbol);
        if (sym == null) return invalidSymbol("add_watchlist_item", symbol);
        try {
            String owner = UserIdResolver.requireJwtUserId();
            return response.toJson(client.post("/v1/watchlists/" + watchlistId + "/items", Map.of(
                    "userId", owner,
                    "symbol", sym
            )));
        } catch (Exception e) {
            return response.errorJson("add_watchlist_item", e);
        }
    }

    @Tool(name = "remove_watchlist_item",
          description = "[market][write][T1] Remove a stock symbol from one of the authenticated user's watchlists (NO watchlist delete in v1). Requires HITL confirmation.")
    public String removeWatchlistItem(
            @ToolParam(description = "Watchlist ID.") String watchlistId,
            @ToolParam(description = "NSE stock symbol (e.g. TCS).") String symbol) {
        String sym = cleanSymbol(symbol);
        if (sym == null) return invalidSymbol("remove_watchlist_item", symbol);
        try {
            UserIdResolver.requireJwtUserId();
            return response.toJson(client.delete("/v1/watchlists/" + watchlistId + "/items/" + sym));
        } catch (Exception e) {
            return response.errorJson("remove_watchlist_item", e);
        }
    }
}
