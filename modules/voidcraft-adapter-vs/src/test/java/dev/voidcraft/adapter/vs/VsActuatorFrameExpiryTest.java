package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
}
