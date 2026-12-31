package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Issue #599: a frame the game thread stopped replacing is applied in full only for a bounded number of steps. */
class VsActuatorFrameExpiryTest {

    @Test
    void aFrameReplacedEveryTickNeverExpires() {
        VsActuatorFrameExpiry expiry = new VsActuatorFrameExpiry(15);
        for (long version = 1; version <= 1_000; version++) {
            for (int step = 0; step < 3; step++) {
                assertFalse(expiry.expired(4L, version, version * 50_000_000L));
            }
        }
        assertTrue(expiry.drainEnded().isEmpty());
    }

    @Test
    void aFramesOneTimeImpulseStepIsItsFirstOnlyHoweverLongItIsHeld() {
        // Issue #672: a shield's impulse must not repeat when the game thread is late with the next frame.
        VsActuatorFrameExpiry expiry = new VsActuatorFrameExpiry(15);
        assertFalse(expiry.firstStep(4L, 7L), "nothing applied yet");
        expiry.expired(4L, 7L, 1L);
        assertTrue(expiry.firstStep(4L, 7L));
        for (int step = 2; step <= 40; step++) {
            expiry.expired(4L, 7L, step);
            assertFalse(expiry.firstStep(4L, 7L), "step " + step);
        }
        expiry.expired(4L, 8L, 41L);
        assertTrue(expiry.firstStep(4L, 8L), "the next frame's first step");
        assertFalse(expiry.firstStep(4L, 7L), "an older frame is not the one applied");
        assertFalse(expiry.firstStep(5L, 8L), "another ship");
    }

    @Test
    void aFrameNotReplacedExpiresAfterItsLimitAndTheNextIsAppliedAtOnce() {
        VsActuatorFrameExpiry expiry = new VsActuatorFrameExpiry(15);
        for (int step = 1; step <= 15; step++) {
            assertFalse(expiry.expired(4L, 7L, step), "step " + step);
        }
        for (int step = 16; step <= 150; step++) {
            assertTrue(expiry.expired(4L, 7L, step * 16_666_667L), "step " + step);
        }
        assertFalse(expiry.expired(4L, 8L, 3_000_000_000L), "the replacement is applied in full");
        List<VsActuatorFrameExpiry.Episode> ended = expiry.drainEnded();
        assertEquals(1, ended.size());
        assertEquals(7L, ended.get(0).frameVersion());
        assertEquals(135, ended.get(0).expiredSteps());
    }

    @Test
    void aLimitOfZeroKeepsTheOldUnboundedHold() {
        VsActuatorFrameExpiry expiry = new VsActuatorFrameExpiry(0);
        for (int step = 0; step < 10_000; step++) {
            assertFalse(expiry.expired(4L, 7L, step));
        }
    }

    @Test
    void shipsAreCountedApart() {
        VsActuatorFrameExpiry expiry = new VsActuatorFrameExpiry(2);
        assertFalse(expiry.expired(1L, 5L, 0));
        assertFalse(expiry.expired(2L, 5L, 0));
        assertFalse(expiry.expired(1L, 5L, 0));
        assertTrue(expiry.expired(1L, 5L, 0));
        assertFalse(expiry.expired(2L, 5L, 0));
    }

    @Test
    void theHoldCarriesAtMostHerWeightAndNeverMoreThanTheFrameGave() {
        double mass = 2.5e6;
        assertEquals(2.5e7, VsActuatorFrameExpiry.holdWorldUp(4.17e7, mass, 10.0), 1e-6, "a climb's excess is dropped");
        assertEquals(5.0e6, VsActuatorFrameExpiry.holdWorldUp(5.0e6, mass, 10.0), 1e-6, "a descent's lift is kept");
        assertEquals(0.0, VsActuatorFrameExpiry.holdWorldUp(-1.0e6, mass, 10.0), "never pushes down");
        assertEquals(0.0, VsActuatorFrameExpiry.holdWorldUp(4.17e7, mass, 0.0), "nothing to carry in space");
        assertEquals(0.0, VsActuatorFrameExpiry.holdWorldUp(Double.NaN, mass, 10.0));
    }

    @Test
    void theCollisionWitnessSubtractsOnlyTheForceAppliedAfterExpiry() {
        ShipFrame pose = new ShipFrame(new DimensionKey("minecraft", "overworld"),
                ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0);
        ActuatorFrame climbAndBurn = new ActuatorFrame(new ShipHandle(new ShipKey(1), new ShipEpoch(1)),
                1, new TickStamp(1), ActuatorGeneration.INITIAL,
                new Wrench(new ModelVector(20, 80, 100), ModelVector.ZERO));
        assertEquals(new WorldVector(20, 80, 100), VsShipAdapter.witnessAppliedForce(pose, climbAndBurn, false, 0));
        assertEquals(new WorldVector(0, 50, 0), VsShipAdapter.witnessAppliedForce(pose, climbAndBurn, true, 50));
        assertEquals(WorldVector.ZERO, VsShipAdapter.witnessAppliedForce(pose, climbAndBurn, true, 0));
        assertEquals(WorldVector.ZERO, VsShipAdapter.witnessAppliedForce(pose, null, false, 0));
    }

    @Test
    void theBrakeOpposesHerSpinAndNeverExceedsTheFramesTorque() {
        double[] inertia = {9.3e11, 0, 0, 0, 1.2e12, 0, 0, 0, 4.0e11};
        double dt = 1.0 / 60.0;
        double[] capped = VsActuatorFrameExpiry.brakeSpin(new double[] {0.2, 0.0, 0.0}, inertia, dt, 1.43e11);
        assertEquals(-1.43e11, capped[0], 1.0, "a capital spin is braked at the frame's own torque");
        assertEquals(0.0, capped[1], 0.0);
        assertEquals(0.0, capped[2], 0.0);

        double[] stop = VsActuatorFrameExpiry.brakeSpin(new double[] {0.0, 1.0e-4, 0.0}, inertia, dt, 1.43e11);
        assertEquals(-1.2e12 * 1.0e-4 / dt, stop[1], 1.0, "a small spin is stopped within the step");

        double[] both = VsActuatorFrameExpiry.brakeSpin(new double[] {0.1, 0.0, -0.1}, inertia, dt, 1.0e9);
        assertEquals(1.0e9, Math.hypot(both[0], both[2]), 1.0e-3, "the cap bounds the magnitude");
        assertTrue(both[0] < 0.0 && both[2] > 0.0, "against the spin on every axis");
    }

    @Test
    void noTorqueInTheFrameOrNothingFiniteMeansNoBrake() {
        double[] inertia = {1, 0, 0, 0, 1, 0, 0, 0, 1};
        double[] none = {0.0, 0.0, 0.0};
        assertArrayEquals(none,
                VsActuatorFrameExpiry.brakeSpin(new double[] {1, 0, 0}, inertia, 0.0167, 0.0));
        assertArrayEquals(none,
                VsActuatorFrameExpiry.brakeSpin(new double[] {Double.NaN, 0, 0}, inertia, 0.0167, 10.0));
        assertArrayEquals(none,
                VsActuatorFrameExpiry.brakeSpin(new double[] {0, 0, 0}, inertia, 0.0167, 10.0));
        assertArrayEquals(none,
                VsActuatorFrameExpiry.brakeSpin(new double[] {1, 0, 0}, inertia, 0.0, 10.0));
    }

    @Test
    void oneStallIsOneLineNamingEveryShip() {
        List<VsActuatorFrameExpiry.Episode> episodes = new java.util.ArrayList<>();
        for (int i = 0; i < 10; i++) {
            episodes.add(new VsActuatorFrameExpiry.Episode(100 + i, 3, 20 + i, 400 + 10 * i));
        }
        String line = VsActuatorFrameExpiry.summary(episodes, id -> "ship#" + (id - 99), 15);
        assertFalse(line.contains("\n"));
        assertTrue(line.startsWith("Issue #599: the server stalled while the physics thread kept stepping 10 ships."),
                line);
        assertTrue(line.contains("After 15 physics steps"), line);
        assertTrue(line.contains("ship#1 (engine ship 100, frame v3, 400 ms, 20 more steps)"), line);
        assertTrue(line.contains("ship#8 (engine ship 107"), line);
        assertFalse(line.contains("ship#9 ("), line);
        assertTrue(line.contains("and 2 more"), line);
        assertTrue(line.endsWith("Longest 490 ms."), line);
        String one = VsActuatorFrameExpiry.summary(List.of(episodes.get(0)), id -> "ship#1", 15);
        assertTrue(one.contains("stepping 1 ship."), one);
        assertFalse(one.contains("more;"), one);
    }
}
