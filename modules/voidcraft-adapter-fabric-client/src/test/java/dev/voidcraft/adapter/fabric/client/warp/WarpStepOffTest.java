package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Live finding 5 (2026-12-28, filmed in all three warps): her hull went dark for about 0.2 s after a player stepped off
 * her in her spin-up, because her outside picture began only {@link WarpStepOff#WAIT_TICKS} ticks after her crew's
 * light had stopped being theirs. These run the decision tick by tick as {@code WarpClient.leftBehind} counts them:
 * one more tick out of her bubble each client tick, the decision asked at the end of the tick.
 */
class WarpStepOffTest {

    /** Where she spun up (the live run's numbers), the corridor her jump puts her in, and a player just off her. */
    private static final double[] PLACE = {600.5, 68.4, 40003.4};
    private static final double[] CORRIDOR = {5_600_000.5, 128.5, 5_600_000.5};
    private static final double[] OFF_HER = {608.4, 92.0, 39995.6};
    /** Clearly past her bubble, metres; and a hand-breadth past it. */
    private static final double CLEAR = 6;
    private static final double EDGE = 0.4;

    /** @return the first tick out of her bubble on which they step off, or -1 within {@code ticks} */
    private static int firstStepOff(int ticks, Optional<double[]> herNow, double[] player) {
        for (int out = 1; out <= ticks; out++) {
            if (WarpStepOff.now(out, CLEAR, PLACE, herNow, player)) {
                return out;
            }
        }
        return -1;
    }

    @Test
    void oneWhoWalksOrFliesOffHerWhereSheLiesStepsOffOnTheFirstTickOut() {
        // Before: five ticks with nothing lighting her. Now: the tick her crew's light ends, her outside one starts.
        assertEquals(1, firstStepOff(10, Optional.of(PLACE), OFF_HER));
        // She has drifted a few metres in her spin-up: still where she lay (her place follows her until she jumps).
        double[] drifted = {PLACE[0] + 3, PLACE[1], PLACE[2] + 1};
        assertEquals(1, firstStepOff(10, Optional.of(drifted), OFF_HER));
    }

    @Test
    void oneStillInHerBubbleNeverStepsOff() {
        assertFalse(WarpStepOff.now(0, CLEAR, PLACE, Optional.of(PLACE), OFF_HER));
    }

    @Test
    void whenTheClientDoesNotHoldHerTheyWaitForHerRecordAsBefore() {
        // Her chunks or her ship gone from this client at the jump: nothing says where she is, so the record that says
        // she has gone (a few ticks away) decides, and only after the wait are they off her.
        assertEquals(WarpStepOff.WAIT_TICKS, firstStepOff(10, Optional.empty(), OFF_HER));
    }

    @Test
    void whenHerJumpHasMovedHerTheyWaitAsBefore() {
        // Her new transform reached this client first; they are kept aboard by the jump itself (WarpHold.parted) and,
        // should that not hold, are not stepped off on the first tick.
        assertEquals(WarpStepOff.WAIT_TICKS, firstStepOff(10, Optional.of(CORRIDOR), OFF_HER));
    }

    @Test
    void whenTheServerPlacedThemInTheCorridorBeforeHerTransformCameTheyWaitAsBefore() {
        // The placement reached this client first: she still lies at her place, but they are a jump from it.
        double[] placed = {CORRIDOR[0] + 8, CORRIDOR[1] + 24, CORRIDOR[2] - 8};
        assertEquals(WarpStepOff.WAIT_TICKS, firstStepOff(10, Optional.of(PLACE), placed));
    }

    @Test
    void theWaitIsStillTheLongestAnyoneOutOfHerBubbleStaysAboard() {
        for (Optional<double[]> her : java.util.List.of(Optional.<double[]>empty(), Optional.of(PLACE),
                Optional.of(CORRIDOR))) {
            assertTrue(WarpStepOff.now(WarpStepOff.WAIT_TICKS, 0.1, PLACE, her, CORRIDOR));
        }
    }

    @Test
    void oneAHandBreadthPastHerBubbleWaitsAsBeforeAndOneClearlyPastItDoesNot() {
        for (int out = 1; out < WarpStepOff.WAIT_TICKS; out++) {
            assertFalse(WarpStepOff.now(out, EDGE, PLACE, Optional.of(PLACE), OFF_HER), "tick " + out);
            assertFalse(WarpStepOff.now(out, WarpStepOff.EDGE_METRES, PLACE, Optional.of(PLACE), OFF_HER));
        }
        assertTrue(WarpStepOff.now(WarpStepOff.WAIT_TICKS, EDGE, PLACE, Optional.of(PLACE), OFF_HER));
        assertTrue(WarpStepOff.now(1, WarpStepOff.EDGE_METRES + 0.01, PLACE, Optional.of(PLACE), OFF_HER),
                "the first tick off stays immediate");
        assertTrue(WarpStepOff.now(1, Double.POSITIVE_INFINITY, PLACE, Optional.of(PLACE), OFF_HER),
                "the client cannot tell how far: she still lies there, and they are near it");
    }

    @Test
    void oneDriftingInAndOutAtHerBubblesEdgeNeverFlipsToTheOutsideView() {
        // WarpClient.leftBehind's count: back in her bubble is no tick out.
        int out = 0;
        for (int tick = 0; tick < 400; tick++) {
            boolean outside = tick % 4 >= 2;
            out = outside ? out + 1 : 0;
            double past = outside ? 0.3 + (tick % 7) * 0.15 : 0;
            assertFalse(WarpStepOff.now(out, past, PLACE, Optional.of(PLACE), OFF_HER), "tick " + tick);
        }
    }
}
