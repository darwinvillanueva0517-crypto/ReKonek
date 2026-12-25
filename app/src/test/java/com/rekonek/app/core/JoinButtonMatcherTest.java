package com.rekonek.app.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class JoinButtonMatcherTest {
    @Test
    public void matchesExactSafeLabels() {
        assertTrue(JoinButtonMatcher.isSafeJoinLabel("Rejoin"));
        assertTrue(JoinButtonMatcher.isSafeJoinLabel("JOIN NOW"));
        assertTrue(JoinButtonMatcher.isSafeJoinLabel("Ask to join"));
        assertTrue(JoinButtonMatcher.isSafeJoinLabel("Muling sumali"));
        assertTrue(JoinButtonMatcher.isSafeJoinLabel("Continue"));
        assertTrue(JoinButtonMatcher.isSafeJoinLabel("Magpatuloy"));
        assertTrue(JoinButtonMatcher.isSafeJoinLabel("Join here too"));
        assertTrue(JoinButtonMatcher.isSafeJoinLabel("Switch here"));
        assertTrue(JoinButtonMatcher.isSafeJoinLabel("Sumali rin dito"));
        assertTrue(JoinButtonMatcher.isSafeJoinLabel("Lumipat dito"));
    }

    @Test
    public void matchesJoinAsLabels() {
        assertTrue(JoinButtonMatcher.isSafeJoinLabel("Join as Juan Dela Cruz"));
        assertTrue(JoinButtonMatcher.isSafeJoinLabel("Continue as Juan"));
        assertTrue(JoinButtonMatcher.isSafeJoinLabel("Sumali bilang Maria"));
        assertTrue(JoinButtonMatcher.isSafeJoinLabel("Magpatuloy bilang Maria"));
    }

    @Test
    public void rejectsBroadOrUnrelatedLabels() {
        assertFalse(JoinButtonMatcher.isSafeJoinLabel("Join"));
        assertFalse(JoinButtonMatcher.isSafeJoinLabel("Join another meeting"));
        assertFalse(JoinButtonMatcher.isSafeJoinLabel("Allow microphone"));
    }

    @Test
    public void plainJoinIsAllowedOnlyForAnExplicitRecovery() {
        assertFalse(JoinButtonMatcher.isSafeJoinLabel("Join"));
        assertTrue(JoinButtonMatcher.isSafeTriggeredJoinLabel("Join"));
        assertTrue(JoinButtonMatcher.isSafeTriggeredJoinLabel("Sumali"));
    }
}
