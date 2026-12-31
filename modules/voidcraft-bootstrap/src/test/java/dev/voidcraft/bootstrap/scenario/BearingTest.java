package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import org.junit.jupiter.api.Test;

/** The geometry and the clock {@link CombatSteps#bearOn} turns a ship by, without a world. */
class BearingTest {

    private static final WorldPoint MUZZLE = new WorldPoint(10.0, 64.0, -5.0);
    /** A mount looking west, level. */
    private static final WorldVector WEST = new WorldVector(-1.0, 0.0, 0.0);

    @Test
    void aTargetDeadAheadBearsAtItsRange() {
        CombatSteps.Bearing on = CombatSteps.Bearing.of(MUZZLE, WEST, new WorldPoint(-190.0, 64.0, -5.0));
        assertEquals(0.0, on.yawDegrees(), 1e-9);
        assertEquals(0.0, on.elevationDegrees(), 1e-9);
        assertEquals(200.0, on.rangeMetres(), 1e-9);
    }

    /** Positive is a turn about up: a target to the mount's left (south of a west-looking mount) is one. */
    @Test
    void theYawErrorIsSignedAboutUp() {
        double south = CombatSteps.Bearing.of(MUZZLE, WEST, new WorldPoint(-90.0, 64.0, 95.0)).yawDegrees();
        double north = CombatSteps.Bearing.of(MUZZLE, WEST, new WorldPoint(-90.0, 64.0, -105.0)).yawDegrees();
        assertEquals(45.0, south, 1e-9);
        assertEquals(-45.0, north, 1e-9);
    }

    /** How far the line to the target leaves the plane the mount turns in, which no yaw can close. */
    @Test
    void theElevationIsTheLinesAngleOutOfTheMountsPlane() {
        assertEquals(45.0, CombatSteps.Bearing.of(MUZZLE, WEST, new WorldPoint(-90.0, 164.0, -5.0))
                .elevationDegrees(), 1e-9);
        assertEquals(-30.0, CombatSteps.Bearing.of(MUZZLE, WEST, new WorldPoint(10.0 - Math.sqrt(3.0) * 100.0,
                -36.0, -5.0)).elevationDegrees(), 1e-9);
        // Straight above, the yaw error means nothing, and the elevation says so.
        assertEquals(90.0, CombatSteps.Bearing.of(MUZZLE, WEST, new WorldPoint(10.0, 300.0, -5.0))
                .elevationDegrees(), 1e-9);
        // A mount tipped up 30 degrees, with a target 30 degrees up along it, is on.
        WorldVector tipped = new WorldVector(-Math.cos(Math.toRadians(30.0)), Math.sin(Math.toRadians(30.0)), 0.0);
        assertEquals(0.0, CombatSteps.Bearing.of(MUZZLE, tipped, new WorldPoint(10.0 - Math.sqrt(3.0) * 100.0,
                164.0, -5.0)).elevationDegrees(), 1e-9);
    }

    /** A target near dead astern flips the error from +179 to -179; that is a two-degree turn, not 358. */
    @Test
    void theRateIsUnwrappedAcrossDeadAstern() {
        assertEquals(2.0, CombatSteps.headingRate(179.0, -179.0, 1.0), 1e-9);
        assertEquals(-2.0, CombatSteps.headingRate(-179.0, 179.0, 1.0), 1e-9);
        assertEquals(-4.0, CombatSteps.headingRate(20.0, 18.0, 0.5), 1e-9);
    }

    /** She comes nearer the line half a degree every five seconds: slow, and not stalled. */
    @Test
    void slowProgressIsNotAStall() {
        CombatSteps.TurnWatch watch = new CombatSteps.TurnWatch(0L);
        for (long tick = 0; tick <= 1_000; tick++) {
            watch.observe(tick, 20.0 - 0.5 * (tick / 100));
            assertFalse(watch.stalled(tick), "stalled at tick " + tick);
        }
    }

    /**
     * Keys pressed back and forth while she comes no nearer the line are no progress: chatter does not hold the
     * stall off, so the step says she cannot turn after {@value CombatSteps#TURN_STALL_TICKS} ticks, not at its limit.
     */
    @Test
    void chatterWithoutProgressIsAStall() {
        CombatSteps.TurnWatch watch = new CombatSteps.TurnWatch(0L);
        long stalledAt = -1;
        for (long tick = 0; tick <= 1_000 && stalledAt < 0; tick++) {
            watch.observe(tick, (tick / 3) % 2 == 0 ? 10.0 : 12.0);
            if (tick % 3 == 0) {
                watch.pressed(tick, (tick / 3) % 2 == 0 ? "YAW LEFT" : "ALL STOP");
            }
            if (watch.stalled(tick)) {
                stalledAt = tick;
            }
        }
        assertTrue(stalledAt > 0 && stalledAt <= CombatSteps.TURN_STALL_TICKS + 1, "stalled at " + stalledAt);
    }
}
