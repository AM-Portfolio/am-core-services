package com.am.mcp.tools;

import com.am.mcp.client.WriteApiClient;
import com.am.mcp.util.ResponseHelper;
import com.am.mcp.util.UserIdResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Phase 3 HITL Write Tools (T1–T3).
 *
 * Security invariants:
 * - Gated by {@code am.tools.write.enabled=true} (default false).
 * - Phase 3.7: EVERY write tool derives owner strictly from {@link UserIdResolver#requireJwtUserId()}
 *   (JWT {@code sub}) and NEVER accepts a model-supplied {@code userId}.
 * - Phase 3.4a: There is intentionally NO {@code delete_portfolio} tool anywhere in this class.
 */
@Slf4j
@Service
@ConditionalOnProperty(prefix = "am.tools.write", name = "enabled", havingValue = "true", matchIfMissing = false)
@RequiredArgsConstructor
public class WriteTools {

    private final WriteApiClient client;
    private final ResponseHelper response;

    // ── Phase 3.4: T1 Writes — Journal & Paper Buy/Sell ───────────────────────

    @Tool(name = "create_journal_entry",
          description = "[journal][write][T1] Create a new trading journal entry for the authenticated user (JWT sub). Requires HITL confirmation.")
    public String createJournalEntry(
            @ToolParam(description = "Stock symbol (e.g. RELIANCE).") String symbol,
            @ToolParam(description = "Entry title or setup name.") String title,
            @ToolParam(description = "Journal notes, thesis, or reflection.") String notes,
            @ToolParam(description = "Optional mood/emotion tag (e.g. CALM, FOMO).") String emotion) {
        try {
            String owner = UserIdResolver.requireJwtUserId();
            Map<String, Object> body = journalEntryBody(symbol, title, notes, emotion);
            return response.toJson(client.post(client.tradeBaseUrl(), "/v1/journal", body));
        } catch (Exception e) {
            return response.errorJson("create_journal_entry", e);
        }
    }

    @Tool(name = "update_journal_entry",
          description = "[journal][write][T1] Update an existing trading journal entry owned by the authenticated user. Requires HITL confirmation.")
    public String updateJournalEntry(
            @ToolParam(description = "Journal entry ID.") String entryId,
            @ToolParam(description = "Updated notes or post-trade lessons.") String notes,
            @ToolParam(description = "Optional updated lessons learned.") String lessons) {
        try {
            String owner = UserIdResolver.requireJwtUserId();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("userId", owner);
            if (notes != null) body.put("notes", notes);
            if (lessons != null) body.put("lessons", lessons);
            return response.toJson(client.put(client.tradeBaseUrl(), "/v1/journal/" + entryId, body));
        } catch (Exception e) {
            return response.errorJson("update_journal_entry", e);
        }
    }

    @Tool(name = "place_paper_order",
          description = "[paper][write][T1] Place a simulated BUY or SELL market order in the authenticated user's PAPER wallet (the app's Market > Paper section; no real money). Paper orders fill only while the market is open. Requires HITL confirmation.")
    public String placePaperOrder(
            @ToolParam(description = "Ignored: the user's PAPER wallet is found automatically.") String portfolioId,
            @ToolParam(description = "NSE stock symbol (e.g. TCS).") String symbol,
            @ToolParam(description = "BUY or SELL.") String side,
            @ToolParam(description = "Positive integer share quantity.") Integer quantity,
            @ToolParam(description = "Reference price in INR (the OMS fills at the live market price).") Double price) {
        try {
            UserIdResolver.requireJwtUserId();
            String normSide = side != null ? side.trim().toUpperCase() : "";
            if (!"BUY".equals(normSide) && !"SELL".equals(normSide)) {
                return response.toJson(Map.of("error", "INVALID_SIDE", "message", "side must be BUY or SELL"));
            }
            if (quantity == null || quantity <= 0) {
                return response.toJson(Map.of("error", "INVALID_QUANTITY", "message", "quantity must be > 0"));
            }
            String sym = symbol != null ? symbol.trim().toUpperCase() : "";
            if (sym.isBlank()) {
                return response.toJson(Map.of("error", "INVALID_SYMBOL", "message", "symbol is required"));
            }
            String walletId = firstWalletId(client.get(client.omsBaseUrl(), "/v1/wallets?kind=PAPER"));
            if (walletId == null) {
                return response.toJson(Map.of("error", "NO_PAPER_WALLET",
                        "message", "No paper trading wallet found. Enable Paper trading in the app first."));
            }
            return response.toJson(client.postWithHeaders(client.omsBaseUrl(), "/v1/orders",
                    paperOrderBody(walletId, sym, normSide, quantity),
                    Map.of("Idempotency-Key", java.util.UUID.randomUUID().toString())));
        } catch (Exception e) {
            return response.errorJson("place_paper_order", e);
        }
    }

    /** OMS answers {"data":{"items":[{"walletId":...}]}} for GET /v1/wallets. */
    static String firstWalletId(Object walletsResponse) {
        if (walletsResponse instanceof Map<?, ?> m && m.get("data") instanceof Map<?, ?> d
                && d.get("items") instanceof List<?> items) {
            for (Object o : items) {
                if (o instanceof Map<?, ?> w && w.get("walletId") != null) {
                    return String.valueOf(w.get("walletId"));
                }
            }
        }
        return null;
    }

    /** Body for POST /v1/orders (OrderCreateRequest): quantity is a string; market order in the PAPER venue. */
    static Map<String, Object> paperOrderBody(String walletId, String symbol, String side, int quantity) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("walletId", walletId);
        body.put("venue", "PAPER");
        body.put("instrumentType", "EQUITY");
        body.put("symbol", symbol);
        body.put("side", side);
        body.put("orderType", "MARKET");
        body.put("quantity", String.valueOf(quantity));
        return body;
    }

    /** Body for POST /v1/journal (TradeJournalEntryRequest): content + required entryDate; user comes from JWT. */
    static Map<String, Object> journalEntryBody(String symbol, String title, String notes, String emotion) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("symbol", symbol != null ? symbol.trim().toUpperCase() : "");
        body.put("title", title != null ? title : "");
        body.put("content", notes != null ? notes : "");
        body.put("entryDate", java.time.LocalDateTime.now().toString());
        if (emotion != null && !emotion.isBlank()) {
            body.put("customFields", Map.of("emotion", emotion.trim().toUpperCase()));
        }
        return body;
    }

    @SuppressWarnings("unchecked")
    private double extractHeldQuantity(Object portfolioObj, String symbol) {
        if (!(portfolioObj instanceof Map<?, ?> map)) {
            return -1;
        }
        Object holdingsObj = map.get("holdings");
        if (!(holdingsObj instanceof List<?> list)) {
            return -1;
        }
        for (Object item : list) {
            if (item instanceof Map<?, ?> h) {
                Object sym = h.get("symbol");
                if (sym != null && symbol.equalsIgnoreCase(sym.toString())) {
                    Object qty = h.get("quantity");
                    if (qty instanceof Number n) {
                        return n.doubleValue();
                    }
                }
            }
        }
        return 0;
    }

    // ── Phase 3.4a: T2 Writes — Portfolio Edit (NEVER delete_portfolio!) ──────

    @Tool(name = "rename_portfolio",
          description = "[portfolio][write][T2] Rename an existing portfolio owned by the authenticated user (NO delete_portfolio tool exists). Requires HITL confirmation.")
    public String renamePortfolio(
            @ToolParam(description = "Portfolio ID.") String portfolioId,
            @ToolParam(description = "New portfolio name.") String newName) {
        try {
            String owner = UserIdResolver.requireJwtUserId();
            return response.toJson(client.put(client.portfolioBaseUrl(), "/v1/portfolios/" + portfolioId, Map.of(
                    "userId", owner,
                    "name", newName
            )));
        } catch (Exception e) {
            return response.errorJson("rename_portfolio", e);
        }
    }

    @Tool(name = "add_portfolio_holding",
          description = "[portfolio][write][T2] Add a holding to a portfolio owned by the authenticated user. Requires HITL confirmation.")
    public String addPortfolioHolding(
            @ToolParam(description = "Portfolio ID.") String portfolioId,
            @ToolParam(description = "Asset class e.g. EQUITY.") String assetClass,
            @ToolParam(description = "Stock symbol.") String symbol,
            @ToolParam(description = "Quantity.") Double quantity,
            @ToolParam(description = "Average buy price in INR.") Double avgPrice) {
        try {
            String owner = UserIdResolver.requireJwtUserId();
            String ac = (assetClass != null && !assetClass.isBlank()) ? assetClass.toUpperCase() : "EQUITY";
            return response.toJson(client.put(
                    client.portfolioBaseUrl(),
                    "/v1/portfolios/" + portfolioId + "/asset-classes/" + ac,
                    Map.of(
                            "userId", owner,
                            "operation", "ADD",
                            "symbol", symbol.trim().toUpperCase(),
                            "quantity", quantity,
                            "avgPrice", avgPrice
                    )));
        } catch (Exception e) {
            return response.errorJson("add_portfolio_holding", e);
        }
    }

    @Tool(name = "update_portfolio_holding",
          description = "[portfolio][write][T2] Update quantity or average price of a holding in a portfolio owned by the authenticated user. Requires HITL confirmation.")
    public String updatePortfolioHolding(
            @ToolParam(description = "Portfolio ID.") String portfolioId,
            @ToolParam(description = "Asset class e.g. EQUITY.") String assetClass,
            @ToolParam(description = "Stock symbol.") String symbol,
            @ToolParam(description = "Updated quantity.") Double quantity,
            @ToolParam(description = "Updated average price in INR.") Double avgPrice) {
        try {
            String owner = UserIdResolver.requireJwtUserId();
            String ac = (assetClass != null && !assetClass.isBlank()) ? assetClass.toUpperCase() : "EQUITY";
            return response.toJson(client.put(
                    client.portfolioBaseUrl(),
                    "/v1/portfolios/" + portfolioId + "/asset-classes/" + ac,
                    Map.of(
                            "userId", owner,
                            "operation", "UPDATE",
                            "symbol", symbol.trim().toUpperCase(),
                            "quantity", quantity,
                            "avgPrice", avgPrice
                    )));
        } catch (Exception e) {
            return response.errorJson("update_portfolio_holding", e);
        }
    }

    @Tool(name = "remove_portfolio_holding",
          description = "[portfolio][write][T2] Remove a single holding from a portfolio owned by the authenticated user (never deletes the portfolio). Requires HITL confirmation.")
    public String removePortfolioHolding(
            @ToolParam(description = "Portfolio ID.") String portfolioId,
            @ToolParam(description = "Asset class e.g. EQUITY.") String assetClass,
            @ToolParam(description = "Stock symbol to remove.") String symbol) {
        try {
            String owner = UserIdResolver.requireJwtUserId();
            String ac = (assetClass != null && !assetClass.isBlank()) ? assetClass.toUpperCase() : "EQUITY";
            return response.toJson(client.put(
                    client.portfolioBaseUrl(),
                    "/v1/portfolios/" + portfolioId + "/asset-classes/" + ac,
                    Map.of(
                            "userId", owner,
                            "operation", "REMOVE",
                            "symbol", symbol.trim().toUpperCase()
                    )));
        } catch (Exception e) {
            return response.errorJson("remove_portfolio_holding", e);
        }
    }

    // ── Phase 3.5: T2 Writes — Basket Drafts ──────────────────────────────────

    @Tool(name = "create_basket_draft",
          description = "[basket][write][T2] Save a basket draft for the authenticated user. Items are stocks with quantities, e.g. [{\"symbol\":\"TCS\",\"quantity\":2}]. The source portfolio is picked automatically. Requires HITL confirmation.")
    public String createBasketDraft(
            @ToolParam(description = "Draft name.") String name,
            @ToolParam(description = "Investment amount in INR (optional).") Double amount,
            @ToolParam(description = "Stocks with quantities, e.g. [{\"symbol\":\"TCS\",\"quantity\":2}].") Object items) {
        try {
            String owner = UserIdResolver.requireJwtUserId();
            String source = pickPortfolioId(client.get(client.portfolioBaseUrl(), "/v1/portfolios/list"));
            if (source == null) {
                return response.toJson(Map.of("error", "NO_PORTFOLIO", "message", "Create a portfolio first; a basket draft needs a source portfolio."));
            }
            return response.toJson(client.post(client.portfolioBaseUrl(), "/v1/basket/drafts",
                    basketDraftBody(owner, source, name, amount, items)));
        } catch (Exception e) {
            return response.errorJson("create_basket_draft", e);
        }
    }

    /** Prefer the PAPER portfolio, else the first one. Accepts a bare list or {"items":[...]}. */
    static String pickPortfolioId(Object listResp) {
        Object items = listResp instanceof Map<?, ?> m ? m.get("items") : listResp;
        String first = null;
        if (items instanceof List<?> list) {
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> p)) continue;
                Object id = p.get("portfolioId") != null ? p.get("portfolioId") : p.get("id");
                if (id == null) continue;
                if ("PAPER".equalsIgnoreCase(String.valueOf(p.get("kind")))) return String.valueOf(id);
                if (first == null) first = String.valueOf(id);
            }
        }
        return first;
    }

    /** UpsertBasketDraftRequest: items become manualQtyOverrides (symbol -> quantity). */
    static Map<String, Object> basketDraftBody(String owner, String sourcePortfolioId, String name, Double amount, Object items) {
        Map<String, Object> qty = new LinkedHashMap<>();
        if (items instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m && m.get("symbol") != null) {
                    Object q = m.get("quantity") != null ? m.get("quantity") : m.get("qty");
                    qty.put(String.valueOf(m.get("symbol")).trim().toUpperCase(), q != null ? q : 1);
                }
            }
        } else if (items instanceof Map<?, ?> m) {
            m.forEach((k, v) -> qty.put(String.valueOf(k).trim().toUpperCase(), v));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("userId", owner);
        body.put("sourcePortfolioId", sourcePortfolioId);
        String basketName = name != null && !name.isBlank() ? name.trim() : "Fin AI basket";
        body.put("basketName", basketName);
        // Drafts are keyed by (user, source portfolio, etfIsin); a custom stock basket has no ETF.
        body.put("etfIsin", "CUSTOM-" + basketName.toUpperCase().replaceAll("[^A-Z0-9]+", "-"));
        body.put("etfName", basketName);
        body.put("investmentAmount", amount != null ? amount : 0.0);
        body.put("hasCalculated", false);
        body.put("manualQtyOverrides", qty);
        return body;
    }

    @Tool(name = "update_basket_draft",
          description = "[basket][write][T2] Update an existing basket draft owned by the authenticated user. Requires HITL confirmation.")
    public String updateBasketDraft(
            @ToolParam(description = "Draft ID.") String draftId,
            @ToolParam(description = "Updated draft name.") String name,
            @ToolParam(description = "Updated investment amount in INR.") Double amount,
            @ToolParam(description = "Updated constituent items.") Object items) {
        try {
            String owner = UserIdResolver.requireJwtUserId();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("userId", owner);
            body.put("draftId", draftId);
            if (name != null) body.put("name", name);
            if (amount != null) body.put("amount", amount);
            if (items != null) body.put("items", items);
            return response.toJson(client.put(client.portfolioBaseUrl(), "/v1/basket/drafts", body));
        } catch (Exception e) {
            return response.errorJson("update_basket_draft", e);
        }
    }

    // ── Phase 3.6: T3 Writes — Live OMS Orders & Create Portfolio from Basket ─

    @Tool(name = "place_order",
          description = "[order][write][T3] Place a live broker/OMS order for the authenticated user. High-risk real-money action; requires T3 HITL confirmation.")
    public String placeOrder(
            @ToolParam(description = "NSE stock symbol (e.g. RELIANCE).") String symbol,
            @ToolParam(description = "BUY or SELL.") String side,
            @ToolParam(description = "Share quantity.") Integer quantity,
            @ToolParam(description = "MARKET or LIMIT.") String orderType,
            @ToolParam(description = "Limit price in INR (required for LIMIT).") Double price,
            @ToolParam(description = "Idempotency key.") String clientOrderId) {
        try {
            String owner = UserIdResolver.requireJwtUserId();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("userId", owner);
            body.put("symbol", symbol.trim().toUpperCase());
            body.put("side", side.trim().toUpperCase());
            body.put("quantity", quantity);
            body.put("orderType", orderType != null ? orderType.toUpperCase() : "MARKET");
            if (price != null) body.put("price", price);
            if (clientOrderId != null && !clientOrderId.isBlank()) body.put("clientOrderId", clientOrderId);
            return response.toJson(client.post(client.omsBaseUrl(), "/v1/orders", body));
        } catch (Exception e) {
            return response.errorJson("place_order", e);
        }
    }

    @Tool(name = "modify_order",
          description = "[order][write][T3] Replace/modify an open OMS order owned by the authenticated user. Requires T3 HITL confirmation.")
    public String modifyOrder(
            @ToolParam(description = "OMS order ID.") String orderId,
            @ToolParam(description = "New share quantity (optional).") Integer quantity,
            @ToolParam(description = "New limit price in INR (optional).") Double price) {
        try {
            String owner = UserIdResolver.requireJwtUserId();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("userId", owner);
            if (quantity != null) body.put("quantity", quantity);
            if (price != null) body.put("price", price);
            return response.toJson(client.post(client.omsBaseUrl(), "/v1/orders/" + orderId + "/replace", body));
        } catch (Exception e) {
            return response.errorJson("modify_order", e);
        }
    }

    @Tool(name = "cancel_order",
          description = "[order][write][T3] Cancel an open OMS order owned by the authenticated user. Requires T3 HITL confirmation.")
    public String cancelOrder(@ToolParam(description = "OMS order ID.") String orderId) {
        try {
            String owner = UserIdResolver.requireJwtUserId();
            return response.toJson(client.post(client.omsBaseUrl(), "/v1/orders/" + orderId + "/cancel", Map.of("userId", owner)));
        } catch (Exception e) {
            return response.errorJson("cancel_order", e);
        }
    }

    @Tool(name = "create_portfolio_from_basket",
          description = "[basket][write][T3] Materialize a new portfolio from an approved basket draft for the authenticated user. Requires T3 HITL confirmation.")
    public String createPortfolioFromBasket(
            @ToolParam(description = "Basket or draft ID.") String basketId,
            @ToolParam(description = "New portfolio name.") String portfolioName,
            @ToolParam(description = "Investment amount in INR.") Double amount) {
        try {
            String owner = UserIdResolver.requireJwtUserId();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("userId", owner);
            body.put("basketId", basketId);
            body.put("portfolioName", portfolioName);
            body.put("amount", amount);
            return response.toJson(client.post(client.portfolioBaseUrl(), "/v1/basket/create-portfolio", body));
        } catch (Exception e) {
            return response.errorJson("create_portfolio_from_basket", e);
        }
    }
}
