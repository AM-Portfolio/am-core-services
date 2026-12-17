package com.am.gateway.service;

import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Tracks F&O contract interest per authenticated STOMP session.
 *
 * The registry is deliberately small and in-memory: it only controls the
 * gateway's current process subscriptions. Existing equity/index flow is not
 * routed through this class. A key is returned from subscribe/unsubscribe only
 * when the process-wide reference count changes, allowing the upstream market
 * streamer to avoid duplicate subscriptions and premature disconnects.
 */
@Service
public class FnoSubscriptionRegistry {

    private final Map<String, Set<String>> sessionKeys = new HashMap<>();
    private final Map<String, Integer> keyCounts = new HashMap<>();

    public synchronized Set<String> subscribe(String sessionId, Set<String> instrumentKeys) {
        if (sessionId == null || sessionId.isBlank() || instrumentKeys == null || instrumentKeys.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> normalized = normalize(instrumentKeys);
        Set<String> sessionSet = sessionKeys.computeIfAbsent(sessionId, ignored -> new HashSet<>());
        Set<String> newlyReferenced = new HashSet<>();
        for (String key : normalized) {
            if (sessionSet.add(key)) {
                int count = keyCounts.merge(key, 1, Integer::sum);
                if (count == 1) {
                    newlyReferenced.add(key);
                }
            }
        }
        return newlyReferenced;
    }

    public synchronized Set<String> unsubscribe(String sessionId, Set<String> instrumentKeys) {
        if (sessionId == null || sessionId.isBlank()) {
            return Collections.emptySet();
        }
        Set<String> sessionSet = sessionKeys.get(sessionId);
        if (sessionSet == null) {
            return Collections.emptySet();
        }
        Set<String> normalized = instrumentKeys == null || instrumentKeys.isEmpty()
                ? new HashSet<>(sessionSet)
                : normalize(instrumentKeys);
        Set<String> noLongerReferenced = new HashSet<>();
        for (String key : normalized) {
            if (sessionSet.remove(key)) {
                int count = keyCounts.merge(key, -1, Integer::sum);
                if (count <= 0) {
                    keyCounts.remove(key);
                    noLongerReferenced.add(key);
                }
            }
        }
        if (sessionSet.isEmpty()) {
            sessionKeys.remove(sessionId);
        }
        return noLongerReferenced;
    }

    public synchronized Set<String> disconnect(String sessionId) {
        return unsubscribe(sessionId, Collections.emptySet());
    }

    private static Set<String> normalize(Set<String> keys) {
        Set<String> normalized = new HashSet<>();
        for (String key : keys) {
            if (key != null && !key.isBlank()) {
                normalized.add(key.trim());
            }
        }
        return normalized;
    }
}
