package com.am.analysis.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * Rich activity item representing a single portfolio holding or event.
 *
 * type = HOLDING         → live position with full P&L metrics
 * type = PORTFOLIO_UPDATE → portfolio-level recalculation event
 * type = ALERT           → system notification
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ActivityItem {

    private String id;

    /** Typed discriminator — replaces raw String. Use ActivityType enum. */
    private ActivityType type;

    // ── Portfolio Identity ─────────────────────────────────────────────────
    /**
     * The source portfolio ID this holding/event belongs to.
     * Critical when viewing activity across ALL portfolios — lets the UI
     * group or link back to the correct portfolio.
     */
    @Schema(example = "pf-demo-001")
    private String portfolioId;
    private String portfolioName;   // Human-readable name

    // ── Holding Identity ──────────────────────────────────────────────────
    @Schema(example = "AAPL")
    private String symbol;          // e.g. "AAPL"
    private String companyName;     // e.g. "Apple Inc."
    private String exchange;        // e.g. "NSE", "BSE", "NASDAQ"
    private String sector;          // e.g. "Technology" — used for filter grouping

    private Double quantity;        // Number of shares/units held
    private Double avgBuyingPrice;  // Average cost basis per unit
    private Double currentPrice;    // Live market price per unit
    private Double investmentValue; // Total cost (qty × avgBuyingPrice)
    private Double currentValue;    // Current market value (qty × currentPrice)

    @com.fasterxml.jackson.annotation.JsonProperty("amount")
    public String getAmount() {
        Double val = currentValue != null && currentValue > 0 ? currentValue : investmentValue;
        if (val != null && val >= 0) {
            return String.format("₹%,.2f", val);
        }
        return null;
    }

    // ── P&L ───────────────────────────────────────────────────────────────
    private Double profitLoss;          // Absolute P&L (currentValue - investmentValue)
    private Double profitLossPercent;   // % gain/loss on investment
    private Double dayChange;           // Intraday change in value
    private Double dayChangePercent;    // Intraday change %

    @com.fasterxml.jackson.annotation.JsonProperty("isPositive")
    public Boolean isPositive() {
        Double change = profitLoss != null ? profitLoss : dayChangePercent;
        return change == null || change >= 0;
    }

    @com.fasterxml.jackson.annotation.JsonProperty("profitLossPercentage")
    public Double getProfitLossPercentage() {
        return profitLossPercent;
    }

    /**
     * WIN / LOSS use overall P&L when purchase cost is known, otherwise daily
     * movement when available. NEUTRAL means flat or no usable movement.
     */
    @Schema(description = "P&L bucket: WIN, LOSS, or NEUTRAL", example = "WIN")
    private String status;

    // ── Display ───────────────────────────────────────────────────────────
    private String title;
    private String description;
    @Schema(description = "Activity time", format = "date-time", example = "2026-07-22T10:15:30")
    private LocalDateTime timestamp;

    /** Resolve WIN / LOSS / NEUTRAL from an absolute P&L value. */
    public static String resolveStatus(Double profitLoss) {
        if (profitLoss == null) return "NEUTRAL";
        if (profitLoss > 0) return "WIN";
        if (profitLoss < 0) return "LOSS";
        return "NEUTRAL";
    }
}
