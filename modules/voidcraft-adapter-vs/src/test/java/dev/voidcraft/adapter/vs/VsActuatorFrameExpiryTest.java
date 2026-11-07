package dev.voidcraft.adapter.vs;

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
}
