package com.am.analysis.adapter.model.components;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MarketStats {
    public static final String PRICE_COST = "COST_BASIS";
    public static final String PRICE_NAV = "EOD_NAV";
    public static final String PRICE_QUOTE = "LIVE";

    private Double currentPrice;
    private String priceSource;
    private Double previousClose;
    private Double dayChange;
    private Double dayChangePercentage;
    private LocalDateTime lastUpdatedTime;
}
