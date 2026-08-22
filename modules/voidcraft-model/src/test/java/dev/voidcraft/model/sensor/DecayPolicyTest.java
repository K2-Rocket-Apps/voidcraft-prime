package dev.voidcraft.model.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DecayPolicyTest {

    private static final DecayPolicy POLICY = DecayPolicy.DEFAULT;

    @Test
    @DisplayName("thresholds must strictly increase, or the state machine has no order to follow")
    void thresholdsOrdered() {
        assertThrows(IllegalArgumentException.class,
                () -> new DecayPolicy(120, 40, 300, 1200, 100, 8));
        assertThrows(IllegalArgumentException.class,
                () -> new DecayPolicy(40, 120, 1200, 300, 100, 8));
        assertThrows(IllegalArgumentException.class,
                () -> new DecayPolicy(40, 120, 300, 1200, 0, 8));
    }

    @Test
    @DisplayName("a policy whose confidence floor falls outside stale-to-lost cannot be built")
    void confidenceFloorIsEnforced() {
        // Too fast: confidence is gone while the track is still merely degraded.
        assertThrows(IllegalArgumentException.class,
                () -> new DecayPolicy(40, 120, 300, 1200, 100, 100));
        // Too slow: the contact is lost while it still claims confidence.
        assertThrows(IllegalArgumentException.class,
                () -> new DecayPolicy(40, 120, 300, 1200, 100, 1));
    }

    @Test
    @DisplayName("age alone decides the state, at exactly the declared boundaries")
    void stateBoundaries() {
        assertEquals(ContactState.TRACKED, POLICY.stateAfter(0));
        assertEquals(ContactState.TRACKED, POLICY.stateAfter(39));
        assertEquals(ContactState.DEGRADED, POLICY.stateAfter(40));
        assertEquals(ContactState.DEGRADED, POLICY.stateAfter(119));
        assertEquals(ContactState.STALE, POLICY.stateAfter(120));
        assertEquals(ContactState.LOST, POLICY.stateAfter(300));
        assertEquals(ContactState.DROPPED, POLICY.stateAfter(1200));
        assertEquals(ContactState.DROPPED, POLICY.stateAfter(100000));
    }

    @Test
    @DisplayName("depth sheds one tier at a time and never falls below nothing")
    void tierStepsDown() {
        assertEquals(ScanTier.DEEP, POLICY.tierAfter(ScanTier.DEEP, 0));
        assertEquals(ScanTier.DEEP, POLICY.tierAfter(ScanTier.DEEP, 99));
        assertEquals(ScanTier.BETTER, POLICY.tierAfter(ScanTier.DEEP, 100));
        assertEquals(ScanTier.BASIC, POLICY.tierAfter(ScanTier.DEEP, 200));
        assertEquals(ScanTier.NONE, POLICY.tierAfter(ScanTier.DEEP, 300));
        assertEquals(ScanTier.NONE, POLICY.tierAfter(ScanTier.DEEP, 30000));
        assertEquals(ScanTier.NONE, POLICY.tierAfter(ScanTier.BASIC, 100));
    }

    @Test
    @DisplayName("depth is gone before the track is, which is why deep intelligence is perishable")
    void depthDecaysBeforeTheTrack() {
        int firstTierLoss = POLICY.tierDropTicks();
        assertTrue(firstTierLoss > POLICY.degradeAfterTicks(),
                "a track degrades before it sheds depth");
        assertEquals(ScanTier.NONE, POLICY.tierAfter(ScanTier.DEEP, POLICY.loseAfterTicks()),
                "a lost contact retains no scan depth at all");
        assertEquals(ContactState.DEGRADED, POLICY.stateAfter(POLICY.tierDropTicks()),
                "the first tier is shed while the track is still plotted");
    }

    @Test
    @DisplayName("confidence falls linearly and saturates at zero between stale and lost")
    void confidenceDecay() {
        assertEquals(new Confidence(1000), POLICY.confidenceAfter(Confidence.FULL, 0));
        assertEquals(new Confidence(920), POLICY.confidenceAfter(Confidence.FULL, 10));
        assertEquals(Confidence.NONE, POLICY.confidenceAfter(Confidence.FULL, 125));
        assertEquals(Confidence.NONE, POLICY.confidenceAfter(Confidence.FULL, 100000));
        assertEquals(125, POLICY.confidenceFloorTicks());
        assertTrue(POLICY.confidenceFloorTicks() >= POLICY.staleAfterTicks()
                        && POLICY.confidenceFloorTicks() < POLICY.loseAfterTicks(),
                "confidence must reach zero between the stale and lost thresholds");
    }

    @Test
    @DisplayName("a negative age is a programming error, not a saturating input")
    void negativeAgeRefused() {
        assertThrows(IllegalArgumentException.class, () -> POLICY.stateAfter(-1));
        assertThrows(IllegalArgumentException.class, () -> POLICY.tierAfter(ScanTier.DEEP, -1));
        assertThrows(IllegalArgumentException.class,
                () -> POLICY.confidenceAfter(Confidence.FULL, -1));
    }
}
