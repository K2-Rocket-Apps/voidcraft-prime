package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.navigation.NavigationChartsParser;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.WarpFactors;
import org.junit.jupiter.api.Test;

/**
 * The master plan's B10: the slipstream catch. Your chase factor must be higher than hers (Warp counts one higher in
 * a chase), and you must reach her place on her lane before she arrives. Once level you hold station beside her.
 * Each ship is "at permille p at tick t, moving at v permille a tick" along the one lane, so a fresh lane, a resumed
 * one and a re-based one are all the same to it.
 */
class SlipstreamSolveTest {

    private static final double LIGHT_YEAR = NavigationChartsParser.METRES_PER_LIGHT_YEAR;

    /** The plan's example line: "HER WARP 5 · YOURS 7 · CATCH IN 18 S, 62% DOWN THE LANE". */
    @Test
    void herFiveYoursSevenCatchesInEighteenSecondsAtSixtyTwoPercent() {
        SlipstreamSolve.Run her = new SlipstreamSolve.Run(260, 260, 1.0);
        SlipstreamSolve.Run yours = new SlipstreamSolve.Run(260, 116, 1.4);
        SlipstreamSolve.Catch caught = SlipstreamSolve.solve(her, 5, yours, 7, 260);
        assertTrue(caught.catchable(), caught.toString());
        assertEquals(Warp.Refusal.NONE, caught.why());
        assertEquals(620, caught.catchTick());
        assertEquals(360, caught.catchTick() - 260, "18 s");
        assertEquals(620, caught.catchPermille(), "62% down the lane");
        assertEquals(1_000, her.arrivalTick());
    }

    @Test
    void equalFactorNeverCatches() {
        SlipstreamSolve.Catch caught = SlipstreamSolve.solve(new SlipstreamSolve.Run(0, 300, 1.0), 5,
                new SlipstreamSolve.Run(0, 0, 3.0), 5, 0);
        assertFalse(caught.catchable(), "however fast she closes, an equal warp never catches");
        assertEquals(Warp.Refusal.NOT_FASTER, caught.why());
        assertEquals("raise your warp factor", caught.why().fix());
    }

    @Test
    void warpCountsOneHigherInAChaseAndNeverPastNine() {
        assertEquals(8, SlipstreamSolve.chaseFactor(7, Warp.Kind.NORMAL));
        assertEquals(9, SlipstreamSolve.chaseFactor(9, Warp.Kind.NORMAL));
        assertEquals(7, SlipstreamSolve.chaseFactor(7, Warp.Kind.TRANSWARP));
        assertEquals(7, SlipstreamSolve.chaseFactor(7, Warp.Kind.RIPTIDE));
    }

    /**
     * B10's "a Warp ship catching an equal-class Transwarp ship", both ways. Capital coils top at factor 7. In a chase
     * the Warp ship counts as factor 8 and rides her slipstream at its speed (1.7x); the Transwarp ship flies factor 7
     * (1.4x), times her drive's lane multiplier. On a 3 ly lane that is 1.0, so the Warp ship closes. On a 4 ly lane it
     * is 1.5 (2.1x), so the Warp ship, though her chase factor is the higher, is the slower and never catches her.
     */
    @Test
    void warpChasesAnEqualClassTranswarpShip() {
        int warp = SlipstreamSolve.chaseFactor(7, Warp.Kind.NORMAL);
        int transwarp = SlipstreamSolve.chaseFactor(7, Warp.Kind.TRANSWARP);
        assertTrue(warp > transwarp);
        for (double years : new double[] {3.0, 4.0}) {
            double lane = years * LIGHT_YEAR;
            double herSpeed = SlipstreamSolve.permillePerTick(lane, 7, Warp.Kind.TRANSWARP, 30.0);
            double yourSpeed = SlipstreamSolve.permillePerTick(lane, warp, Warp.Kind.NORMAL, 30.0);
            SlipstreamSolve.Catch caught = SlipstreamSolve.solve(new SlipstreamSolve.Run(0, 100, herSpeed), transwarp,
                    new SlipstreamSolve.Run(0, 0, yourSpeed), warp, 0);
            if (years <= 3.0) {
                assertTrue(caught.catchable(), years + " ly: " + caught);
            } else {
                assertFalse(caught.catchable(), years + " ly: " + caught);
                assertEquals(Warp.Refusal.SHE_IS_FASTER, caught.why());
            }
        }
    }

    /** A lane's permille a tick: 1,000 over her transit, a light-year in 30 s at 1.0x. */
    @Test
    void aLanesSpeedIsItsTransitAtThatFactorAndDrive() {
        double fourYears = 4.0 * LIGHT_YEAR;
        double ticks = 4.0 * 30.0 / WarpFactors.speed(5) * 20;
        assertEquals(1000.0 / ticks, SlipstreamSolve.permillePerTick(fourYears, 5, Warp.Kind.NORMAL, 30.0), 1e-9);
        assertEquals(1.5 * 1000.0 / ticks, SlipstreamSolve.permillePerTick(fourYears, 5, Warp.Kind.TRANSWARP, 30.0),
                1e-9);
    }

    @Test
    void catchAfterHerArrivalFails() {
        // She is at 900 at 1.0 a tick, so she arrives at tick 100; you would reach her at tick 450.
        SlipstreamSolve.Catch caught = SlipstreamSolve.solve(new SlipstreamSolve.Run(0, 900, 1.0), 5,
                new SlipstreamSolve.Run(0, 0, 3.0), 7, 0);
        assertFalse(caught.catchable());
        assertEquals(Warp.Refusal.CATCH_TOO_LATE, caught.why());
        assertEquals("INTERCEPT her at her arrival instead", caught.why().fix());
    }

    /**
     * The owner's live chase of 30 Dec 2026: a catch is a catch whenever it comes before she reaches the end of her
     * lane. The room the break-in needs is made by her arrival waiting for it ({@code WarpChases#holds}), never by
     * calling a catch the lane allows too late.
     */
    @Test
    void aCatchAnyTimeBeforeHerArrivalIsACatch() {
        // She is at 640 at 1.0 a tick, so she arrives at tick 360. You, at 0 and 5.0, close 4.0 a tick: on her at 160.
        SlipstreamSolve.Catch early = SlipstreamSolve.solve(new SlipstreamSolve.Run(0, 640, 1.0), 5,
                new SlipstreamSolve.Run(0, 0, 5.0), 7, 0);
        assertTrue(early.catchable());
        assertEquals(160, early.catchTick());
        assertEquals(800, early.catchPermille());
        // At 790 she arrives at tick 210; you are on her at 198: twelve ticks before, and still a catch.
        SlipstreamSolve.Catch late = SlipstreamSolve.solve(new SlipstreamSolve.Run(0, 790, 1.0), 5,
                new SlipstreamSolve.Run(0, 0, 5.0), 7, 0);
        assertTrue(late.catchable(), late.toString());
        assertEquals(198, late.catchTick());
        // At 800 you would be on her at 200, the tick she arrives: she reaches the end first.
        SlipstreamSolve.Catch first = SlipstreamSolve.solve(new SlipstreamSolve.Run(0, 800, 1.0), 5,
                new SlipstreamSolve.Run(0, 0, 5.0), 7, 0);
        assertFalse(first.catchable());
        assertEquals(Warp.Refusal.CATCH_TOO_LATE, first.why());
    }

    /** Re-solved every 20 ticks: when she raises her factor to match yours, the catch fails. */
    @Test
    void sheSpeedsUpToMatchAndTheCatchFails() {
        SlipstreamSolve.Run yours = new SlipstreamSolve.Run(260, 116, 1.4);
        assertTrue(SlipstreamSolve.solve(new SlipstreamSolve.Run(260, 260, 1.0), 5, yours, 7, 260).catchable());
        long next = 260 + SlipstreamSolve.RESOLVE_TICKS;
        SlipstreamSolve.Catch after = SlipstreamSolve.solve(new SlipstreamSolve.Run(next, 280, 1.4), 7, yours, 7,
                next);
        assertFalse(after.catchable());
        assertEquals(Warp.Refusal.NOT_FASTER, after.why());
    }

    /** Ahead of her on her lane, you can only wait at her arrival. */
    @Test
    void aheadOfHerNeverCatches() {
        SlipstreamSolve.Catch caught = SlipstreamSolve.solve(new SlipstreamSolve.Run(0, 100, 1.0), 5,
                new SlipstreamSolve.Run(0, 300, 1.4), 7, 0);
        assertFalse(caught.catchable());
        assertEquals(Warp.Refusal.AHEAD_OF_HER, caught.why());
    }

    /**
     * The live run of 2026-12-29: a chaser on top factor snapped into the lane 25 ticks behind a factor 1 Kestrel and
     * was past her before the first solve, 20 ticks on. She came up on her between two solves, so she has caught her
     * now; she was refused AHEAD_OF_HER, told nobody, and arrived alone.
     */
    @Test
    void aChaserWhoPassedHerSinceBothWereMovingHasCaughtHerNow() {
        SlipstreamSolve.Catch caught = SlipstreamSolve.solve(new SlipstreamSolve.Run(0, 0, 1.0), 5,
                new SlipstreamSolve.Run(25, 0, 4.0), 7, 40);
        // At tick 25 she is at 25 and you at 0; at 40 she is at 40 and you at 60: on her or past her since.
        assertTrue(caught.catchable(), caught.toString());
        assertEquals(40, caught.catchTick());
        assertEquals(40, caught.catchPermille());
    }

    /**
     * A ship not yet in the lane holds her place until her own tick: a chaser still spinning up starts at 0 when she
     * snaps, and is solved from then.
     */
    @Test
    void aChaserStillToSnapIsSolvedFromHerSnap() {
        SlipstreamSolve.Catch caught = SlipstreamSolve.solve(new SlipstreamSolve.Run(0, 0, 1.0), 5,
                new SlipstreamSolve.Run(100, 0, 2.0), 7, 0);
        assertTrue(caught.catchable(), caught.toString());
        // At tick 100 she is at 100 and you at 0; you close 1.0 a tick: on her at tick 200, permille 200.
        assertEquals(200, caught.catchTick());
        assertEquals(200, caught.catchPermille());
    }

    /** Already level: caught now. */
    @Test
    void levelIsCaughtNow() {
        SlipstreamSolve.Catch caught = SlipstreamSolve.solve(new SlipstreamSolve.Run(40, 400, 1.0), 5,
                new SlipstreamSolve.Run(40, 400, 1.4), 7, 40);
        assertTrue(caught.catchable());
        assertEquals(40, caught.catchTick());
        assertEquals(400, caught.catchPermille());
    }

    @Test
    void aRunIsOnItsLaneAndMoving() {
        assertThrows(IllegalArgumentException.class, () -> new SlipstreamSolve.Run(0, -1, 1.0));
        assertThrows(IllegalArgumentException.class, () -> new SlipstreamSolve.Run(0, 1001, 1.0));
        assertThrows(IllegalArgumentException.class, () -> new SlipstreamSolve.Run(0, 10, 0.0));
        assertThrows(IllegalArgumentException.class, () -> new SlipstreamSolve.Run(-1, 10, 1.0));
        assertThrows(IllegalArgumentException.class, () -> new SlipstreamSolve.Catch(true, 10, 10,
                Warp.Refusal.NOT_FASTER), "a catch is refused by nothing");
        for (Warp.Refusal refusal : new Warp.Refusal[] {Warp.Refusal.NOT_FASTER, Warp.Refusal.CATCH_TOO_LATE,
                Warp.Refusal.SHE_IS_FASTER, Warp.Refusal.AHEAD_OF_HER}) {
            assertFalse(refusal.overridable(), refusal.name());
            assertFalse(refusal.text().isEmpty());
            assertFalse(refusal.fix().isEmpty());
        }
    }

    /** Level with her, but her own drive is the faster: she draws away from you, and that is said so. */
    @Test
    void levelButSlowerIsOutrun() {
        SlipstreamSolve.Catch caught = SlipstreamSolve.solve(new SlipstreamSolve.Run(40, 400, 1.4), 5,
                new SlipstreamSolve.Run(40, 400, 1.0), 7, 40);
        assertFalse(caught.catchable());
        assertEquals(Warp.Refusal.SHE_IS_FASTER, caught.why());
    }

    /** One that comes level holds station beside her at her pace: she never passes her, nor arrives first. */
    @Test
    void oneWhoComesLevelHoldsStationBesideHer() {
        SlipstreamSolve.Run her = new SlipstreamSolve.Run(0, 300, 1.0);
        SlipstreamSolve.Run yours = new SlipstreamSolve.Run(0, 0, 4.0);
        // Not yet: at 99 you are at 396 against her 399, and next tick past her.
        assertEquals(new SlipstreamSolve.Keep(false, java.util.Optional.empty()),
                SlipstreamSolve.keep(her, yours, 4.0, false, 98));
        SlipstreamSolve.Keep level = SlipstreamSolve.keep(her, yours, 4.0, false, 99);
        assertTrue(level.keeping());
        SlipstreamSolve.Pace pace = level.pace().orElseThrow();
        assertEquals(99, pace.tick());
        assertEquals(399, pace.permille(), "put level with her");
        assertEquals(her.arrivalTick(), pace.end(), "and out with her");
        SlipstreamSolve.Run kept = new SlipstreamSolve.Run(99, 399, (1000.0 - 399) / (her.arrivalTick() - 99));
        for (long t = 99; t <= her.arrivalTick(); t++) {
            assertTrue(kept.at(t) <= her.at(t) + 1e-9, "never past her at " + t);
            assertTrue(her.at(t) - kept.at(t) <= 1.0, "level with her at " + t);
        }
        assertEquals(new SlipstreamSolve.Keep(true, java.util.Optional.empty()),
                SlipstreamSolve.keep(her, kept, 4.0, true, 150), "already beside her: nothing to write");
        // She speeds up to 2.0 at tick 150: you go with her, your own drive being faster still.
        SlipstreamSolve.Run faster = new SlipstreamSolve.Run(150, her.at(150), 2.0);
        SlipstreamSolve.Pace up = SlipstreamSolve.keep(faster, kept, 4.0, true, 150).pace().orElseThrow();
        assertEquals(faster.arrivalTick(), up.end());
        // She goes faster than your own drive: you fall back to it, and her solve will say she is getting away.
        SlipstreamSolve.Run fastest = new SlipstreamSolve.Run(150, her.at(150), 5.0);
        SlipstreamSolve.Keep back = SlipstreamSolve.keep(fastest, kept, 4.0, true, 150);
        assertFalse(back.keeping());
        assertEquals(150 + (long) Math.ceil((1000 - back.pace().orElseThrow().permille()) / 4.0),
                back.pace().orElseThrow().end());
    }

    /** One slower than her never holds station: she has nothing to hold. */
    @Test
    void oneSlowerThanHerKeepsHerOwnPace() {
        SlipstreamSolve.Run her = new SlipstreamSolve.Run(0, 300, 2.0);
        SlipstreamSolve.Run yours = new SlipstreamSolve.Run(0, 300, 1.0);
        assertEquals(new SlipstreamSolve.Keep(false, java.util.Optional.empty()),
                SlipstreamSolve.keep(her, yours, 1.0, false, 0));
    }

    /** One already ahead of her is not slowed to her: the solve says she is ahead of her, and nothing is flown. */
    @Test
    void oneAheadOfHerIsNotSlowedToHer() {
        SlipstreamSolve.Run her = new SlipstreamSolve.Run(0, 300, 1.0);
        SlipstreamSolve.Run yours = new SlipstreamSolve.Run(0, 320, 4.0);
        assertEquals(new SlipstreamSolve.Keep(false, java.util.Optional.empty()),
                SlipstreamSolve.keep(her, yours, 4.0, false, 0));
    }
}
