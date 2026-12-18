package com.am.gateway;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PilotDevAgentSmokeTest {

    @Test
    void intentionalPilotFailureForDevAgent() {
        // Intentional typo (expected 2 instead of 3) so am-dev-agent can fix and open PR.
        assertEquals(2, 1 + 2);
    }
}
