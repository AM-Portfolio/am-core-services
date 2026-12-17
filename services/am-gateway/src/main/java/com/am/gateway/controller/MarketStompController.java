package com.am.gateway.controller;

import com.am.gateway.service.MarketStreamProxyService;
import com.am.observability.flow.FlowLogger;
import com.am.observability.flow.FlowSpan;
import lombok.RequiredArgsConstructor;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.context.event.EventListener;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;
import org.springframework.stereotype.Controller;

import java.util.Map;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * STOMP {@code /app/market/*} — proxies upstream symbol connect to am-market (no interest registry).
 */
@Controller
@RequiredArgsConstructor
public class MarketStompController {

    private final MarketStreamProxyService marketStreamProxyService;
    private final com.am.gateway.service.FnoSubscriptionRegistry fnoSubscriptionRegistry;
    private final StompPrincipalResolver principalResolver;
    private final FlowLogger flowLogger;

    @MessageMapping("/market/subscribe")
    public void subscribe(@Payload Map<String, Object> payload, SimpMessageHeaderAccessor headerAccessor) {
        String userId = principalResolver.resolve(headerAccessor);
        String sessionId = headerAccessor.getSessionId();

        try (FlowSpan span = flowLogger.start("gateway.stomp.market.subscribe.received",
                "userId", userId,
                "sessionId", sessionId,
                "payload_keys", payload != null ? payload.keySet().toString() : "null")) {

            relaySubscription(userId, sessionId, payload);
            flowLogger.complete(span);
        }
    }

    private void relaySubscription(String userId, String sessionId, Map<String, Object> payload) {
        String action = payload != null && payload.get("action") != null
                ? String.valueOf(payload.get("action")).toUpperCase()
                : "SUBSCRIBE";
        Set<String> fnoKeys = extractFnoKeys(payload);

        // Keep the existing payload untouched for equity/index subscriptions.
        if (fnoKeys.isEmpty()) {
            marketStreamProxyService.connect(userId, payload);
            return;
        }

        Set<String> affected = "UNSUBSCRIBE".equals(action)
                ? fnoSubscriptionRegistry.unsubscribe(sessionId, fnoKeys)
                : fnoSubscriptionRegistry.subscribe(sessionId, fnoKeys);
        if (affected.isEmpty()) {
            return;
        }

        Map<String, Object> forwarded = new java.util.HashMap<>(payload);
        forwarded.put("instrumentKeys", List.copyOf(affected));
        forwarded.put("action", action);
        marketStreamProxyService.connect(userId, forwarded);
    }

    private static Set<String> extractFnoKeys(Map<String, Object> payload) {
        if (payload == null || !(payload.get("instrumentKeys") instanceof List<?> keys)) {
            return Set.of();
        }
        Set<String> result = new HashSet<>();
        for (Object value : keys) {
            String key = value == null ? "" : value.toString().trim();
            if (key.contains("_FO|")) {
                result.add(key);
            }
        }
        return result;
    }

    @EventListener
    public void onSessionDisconnect(SessionDisconnectEvent event) {
        String sessionId = event.getSessionId();
        Set<String> released = fnoSubscriptionRegistry.disconnect(sessionId);
        if (released.isEmpty()) {
            return;
        }
        String userId = event.getUser() != null ? event.getUser().getName() : "unknown";
        marketStreamProxyService.connect(userId, Map.of(
                "action", "UNSUBSCRIBE",
                "instrumentKeys", List.copyOf(released)));
    }
}
