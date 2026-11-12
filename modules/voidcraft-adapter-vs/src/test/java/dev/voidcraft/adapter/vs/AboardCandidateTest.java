package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Spatial-index hits must still lose to a tighter transform-only candidate (shuttle in a bay).
 */
final class AboardCandidateTest {

    @Test
    @DisplayName("a tighter transform candidate replaces a spatial winner")
    void tighterTransformWins() {
        assertTrue(AboardCandidate.tighter(1_000.0, true, 40.0));
    }

    @Test
    @DisplayName("a looser transform candidate leaves the spatial winner alone")
    void looserTransformLoses() {
        assertFalse(AboardCandidate.tighter(40.0, true, 1_000.0));
    }

    @Test
    @DisplayName("a transform candidate is taken when spatial found nothing")
    void transformWhenSpatialEmpty() {
        assertTrue(AboardCandidate.tighter(Double.POSITIVE_INFINITY, false, 40.0));
    }

    @Test
    @DisplayName("a miss (negative volume) never replaces the current pick")
    void missDoesNotReplace() {
        assertFalse(AboardCandidate.tighter(40.0, true, -1.0));
        assertFalse(AboardCandidate.tighter(Double.POSITIVE_INFINITY, false, -1.0));
    }
}
