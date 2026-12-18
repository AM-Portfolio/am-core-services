package com.am.gateway.service;

import com.am.gateway.metrics.GatewayBusinessMetrics;
import com.am.observability.flow.FlowLogger;
import com.am.observability.flow.FlowSpan;
import com.am.observability.sanitize.Sanitizer;
import com.am.portfolio.domain.dto.PortfolioUpdateDto;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import com.am.observability.trace.IgnoreTracing;

@Service
@Slf4j
@RequiredArgsConstructor
@IgnoreTracing
public class KafkaRelayService {

    private final SimpMessagingTemplate messagingTemplate;
    private final ObjectMapper objectMapper;
    private final com.am.analysis.adapter.mapper.AnalysisEventMapper analysisEventMapper;
    private final FlowLogger flowLogger;
    private final Sanitizer sanitizer;
    private final GatewayBusinessMetrics businessMetrics;

    @KafkaListener(topics = com.am.kafka.config.KafkaTopics.STOCK_UPDATE, groupId = "am-gateway-stock-group")
    public void handleStockUpdate(String message) {
        try (FlowSpan span = flowLogger.start("gateway.kafka.relay.stock_update",
                "payload_bytes", message == null ? 0 : message.length())) {
            try {
                JsonNode event = objectMapper.readTree(message);
                int count = 0;
                JsonNode prices = event.get("equityPrices");
                if (prices != null && prices.isArray()) {
                    for (JsonNode price : prices) {
                        JsonNode symbolNode = price.get("symbol");
                        if (symbolNode == null || symbolNode.asText().isBlank()) {
                            continue;
                        }

                        String symbol = symbolNode.asText();
                        // The gateway is a transport relay. Forward the original price node so
                        // new market fields are not removed by an older gateway model.
                        String priceJson = objectMapper.writeValueAsString(price);
                        messagingTemplate.convertAndSend("/topic/stock/" + symbol, priceJson);
                        count++;
                    }
                }
                JsonNode derivativePrices = event.get("derivativePrices");
                if (derivativePrices != null && derivativePrices.isArray()) {
                    for (JsonNode price : derivativePrices) {
                        JsonNode instrumentKey = price.get("instrumentKey");
                        if (instrumentKey == null || instrumentKey.asText().isBlank()) {
                            continue;
                        }
                        String payload = objectMapper.writeValueAsString(price);
                        messagingTemplate.convertAndSend("/topic/fno/" + instrumentKey.asText(), payload);
                        count++;
                    }
                }
                flowLogger.complete(span, "prices", count);
                businessMetrics.kafkaRelay("stock", "success");
            } catch (Exception e) {
                log.debug("Stock update parse failed, preview={}", sanitizer.preview(message));
                flowLogger.fail(span, e);
                businessMetrics.kafkaRelay("stock", "failure");
            }
        }
    }

    @KafkaListener(
            topics = {
                    com.am.kafka.config.KafkaTopics.PORTFOLIO_UPDATE,
                    com.am.kafka.config.KafkaTopics.PORTFOLIO_STREAM
            },
            groupId = "am-gateway-portfolio-group")
    public void handlePortfolioStreamUpdate(String message) {
        try (FlowSpan span = flowLogger.start("gateway.kafka.relay.portfolio_update",
                "payload_bytes", message == null ? 0 : message.length())) {
            try {
                com.am.portfolio.domain.events.PortfolioUpdateEvent event = objectMapper.readValue(message,
                        com.am.portfolio.domain.events.PortfolioUpdateEvent.class);

                if (event.getUserId() == null) {
                    flowLogger.fail(span, null, "reason", "missing_userId");
                    businessMetrics.kafkaRelay("portfolio", "failure");
                    return;
                }
                String userId = event.getUserId();
                String portfolioId = event.getPortfolioId();

                PortfolioUpdateDto optimizedPayload = analysisEventMapper.mapToDto(event);
                int holdingCount = (optimizedPayload.getEquities() != null) ? optimizedPayload.getEquities().size() : 0;

                flowLogger.step("gateway.ws.send.queue_portfolio",
                        "userId", userId,
                        "portfolioId", portfolioId != null ? portfolioId : "ALL",
                        "holdings", holdingCount);
                messagingTemplate.convertAndSendToUser(userId, "/queue/portfolio", optimizedPayload);
                flowLogger.complete(span,
                        "userId", userId,
                        "portfolioId", portfolioId != null ? portfolioId : "ALL",
                        "holdings", holdingCount);
                businessMetrics.kafkaRelay("portfolio", "success");
            } catch (Exception e) {
                log.debug("Portfolio update parse/dispatch failed, preview={}", sanitizer.preview(message));
                flowLogger.fail(span, e);
                businessMetrics.kafkaRelay("portfolio", "failure");
            }
        }
    }

    @KafkaListener(topics = com.am.kafka.config.KafkaTopics.TRADE_UPDATE, groupId = "am-gateway-trade-group")
    public void handleTradeUpdate(String message) {
        try (FlowSpan span = flowLogger.start("gateway.kafka.relay.trade_update",
                "payload_bytes", message == null ? 0 : message.length())) {
            try {
                JsonNode node = objectMapper.readTree(message);
                if (!node.has("userId")) {
                    flowLogger.fail(span, null, "reason", "missing_userId");
                    log.debug("Trade update preview={}", sanitizer.preview(message));
                    businessMetrics.kafkaRelay("trade", "failure");
                    return;
                }
                String userId = node.get("userId").asText();
                messagingTemplate.convertAndSendToUser(userId, "/queue/trade", message);
                flowLogger.complete(span, "userId", userId);
                businessMetrics.kafkaRelay("trade", "success");
            } catch (Exception e) {
                log.debug("Trade update parse failed, preview={}", sanitizer.preview(message));
                flowLogger.fail(span, e);
                businessMetrics.kafkaRelay("trade", "failure");
            }
        }
    }

    @KafkaListener(topics = com.am.kafka.config.KafkaTopics.DASHBOARD_UPDATE, groupId = "am-gateway-dashboard-legacy-group")
    public void handleDashboardUpdate(String message) {
        try (FlowSpan span = flowLogger.start("gateway.kafka.relay.dashboard_update",
                "payload_bytes", message == null ? 0 : message.length())) {
            try {
                JsonNode node = objectMapper.readTree(message);
                if (!node.has("userId")) {
                    flowLogger.fail(span, null, "reason", "missing_userId");
                    businessMetrics.kafkaRelay("dashboard", "failure");
                    return;
                }
                String userId = node.get("userId").asText();
                messagingTemplate.convertAndSend("/topic/dashboard/" + userId, message);
                flowLogger.complete(span, "userId", userId);
                businessMetrics.kafkaRelay("dashboard", "success");
            } catch (Exception e) {
                log.debug("Dashboard update parse failed, preview={}", sanitizer.preview(message));
                flowLogger.fail(span, e);
                businessMetrics.kafkaRelay("dashboard", "failure");
            }
        }
    }

    @KafkaListener(topics = com.am.kafka.config.KafkaTopics.DASHBOARD_SUMMARY_UPDATE, groupId = "am-gateway-dashboard-summary-group")
    public void handleDashboardSummaryUpdate(String message) {
        relayDashboardWidget(message, "/queue/dashboard/summary", "gateway.kafka.relay.dashboard_summary");
    }

    @KafkaListener(topics = com.am.kafka.config.KafkaTopics.DASHBOARD_MOVERS_UPDATE, groupId = "am-gateway-dashboard-movers-group")
    public void handleDashboardMoversUpdate(String message) {
        relayDashboardWidget(message, "/queue/dashboard/movers", "gateway.kafka.relay.dashboard_movers");
    }

    @KafkaListener(topics = com.am.kafka.config.KafkaTopics.DASHBOARD_ACTIVITY_UPDATE, groupId = "am-gateway-dashboard-activity-group")
    public void handleDashboardActivityUpdate(String message) {
        relayDashboardWidget(message, "/queue/dashboard/activity", "gateway.kafka.relay.dashboard_activity");
    }

    @KafkaListener(topics = com.am.kafka.config.KafkaTopics.DASHBOARD_ALLOCATION_UPDATE, groupId = "am-gateway-dashboard-allocation-group")
    public void handleDashboardAllocationUpdate(String message) {
        relayDashboardWidget(message, "/queue/dashboard/allocation", "gateway.kafka.relay.dashboard_allocation");
    }

    @KafkaListener(topics = com.am.kafka.config.KafkaTopics.DASHBOARD_HISTORY_UPDATE, groupId = "am-gateway-dashboard-history-group")
    public void handleDashboardHistoryUpdate(String message) {
        relayDashboardWidget(message, "/queue/dashboard/history", "gateway.kafka.relay.dashboard_history");
    }

    private void relayDashboardWidget(String message, String destination, String spanName) {
        String destTag = destinationTag(destination);
        try (FlowSpan span = flowLogger.start(spanName, "payload_bytes", message == null ? 0 : message.length())) {
            try {
                JsonNode node = objectMapper.readTree(message);
                if (!node.has("userId")) {
                    flowLogger.fail(span, null, "reason", "missing_userId");
                    businessMetrics.kafkaRelay(destTag, "failure");
                    return;
                }
                String userId = node.get("userId").asText();
                JsonNode dataNode = node.get("data");

                flowLogger.step("gateway.ws.send.dashboard_widget",
                        "userId", userId,
                        "destination", destination);
                messagingTemplate.convertAndSendToUser(userId, destination, dataNode);
                flowLogger.complete(span, "userId", userId, "destination", destination);
                businessMetrics.kafkaRelay(destTag, "success");
            } catch (Exception e) {
                log.error("Failed to relay dashboard widget to {}", destination, e);
                flowLogger.fail(span, e);
                businessMetrics.kafkaRelay(destTag, "failure");
            }
        }
    }

    private static String destinationTag(String destination) {
        if (destination == null) {
            return "dashboard_unknown";
        }
        int slash = destination.lastIndexOf('/');
        return slash >= 0 ? "dashboard_" + destination.substring(slash + 1) : destination;
    }
}
