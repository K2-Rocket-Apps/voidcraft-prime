package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RestWatchTest {

    @Test
    void aHullIsAtRestOnlyAfterEnoughQuietTicksInARow() {
        RestWatch watch = new RestWatch(0.1, 0.005, 3);
        assertFalse(watch.observe(0.0, 0.0));
        assertFalse(watch.observe(0.0, 0.0));
        assertTrue(watch.observe(0.0, 0.0), "the third quiet tick in a row");
        assertTrue(watch.observe(0.05, 0.001), "and it stays at rest while it stays quiet");
    }

    @Test
    void aBounceStartsTheCountAgain() {
        RestWatch watch = new RestWatch(0.1, 0.005, 3);
        watch.observe(0.0, 0.0);
        watch.observe(0.0, 0.0);
        assertFalse(watch.observe(0.22, 0.0125), "the bounce measured on the Tempest's release");
        assertFalse(watch.observe(0.0, 0.0));
        assertFalse(watch.observe(0.0, 0.0));
        assertTrue(watch.observe(0.0, 0.0));
    }

    @Test
    void eitherLimitBreaksTheRest() {
        RestWatch fast = new RestWatch(0.1, 0.005, 1);
        assertFalse(fast.observe(0.1, 0.0), "at the speed limit is not under it");
        RestWatch turning = new RestWatch(0.1, 0.005, 1);
        assertFalse(turning.observe(0.0, 0.005), "at the spin limit is not under it");
        assertTrue(new RestWatch(0.1, 0.005, 1).observe(0.099, 0.0049));
    }

    @Test
    void theLimitsMustBePositive() {
        assertThrows(IllegalArgumentException.class, () -> new RestWatch(0.0, 0.005, 1));
        assertThrows(IllegalArgumentException.class, () -> new RestWatch(0.1, 0.0, 1));
        assertThrows(IllegalArgumentException.class, () -> new RestWatch(0.1, 0.005, 0));
    }
}
