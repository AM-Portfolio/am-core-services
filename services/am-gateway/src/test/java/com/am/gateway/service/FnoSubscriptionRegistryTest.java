package com.am.gateway.service;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class FnoSubscriptionRegistryTest {

    @Test
    void removesUpstreamInterestOnlyAfterLastSessionLeaves() {
        FnoSubscriptionRegistry registry = new FnoSubscriptionRegistry();

        assertThat(registry.subscribe("session-a", Set.of("NSE_FO|A"))).containsExactly("NSE_FO|A");
        assertThat(registry.subscribe("session-b", Set.of("NSE_FO|A"))).isEmpty();
        assertThat(registry.unsubscribe("session-a", Set.of("NSE_FO|A"))).isEmpty();
        assertThat(registry.unsubscribe("session-b", Set.of("NSE_FO|A"))).containsExactly("NSE_FO|A");
    }
}
