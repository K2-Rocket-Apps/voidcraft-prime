package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Who is told a warp event of a ship they are not aboard (ADR-0171 D9, ADR-0148 D5). The event carries where she is,
 * her size and her heading, and a client draws her bubble and her lit hull there: one whose stealth field hides her
 * from a watcher must not be told it, or the warp shows the watcher a ship the cloak hides from them. One who was told
 * of her spin-up is told how it ended, cloaked since or not, so that a picture already begun is not left hanging.
 */
class WarpEventAudienceTest {

    private static final double NEAR = 2_000.0 * 2_000.0;
    private static final double BEYOND = (WarpRuntime.EVENT_RANGE + 1) * (WarpRuntime.EVENT_RANGE + 1);

    @Test
    void aWatcherInRangeWhoCanSeeHerIsTold() {
        assertTrue(WarpRuntime.tellsOfEvent(false, NEAR, false, false));
    }

    @Test
    void aWatcherHerCloakHidesHerFromIsNotTold() {
        assertFalse(WarpRuntime.tellsOfEvent(false, NEAR, true, false), "she is hidden from them");
    }

    @Test
    void herOwnRidersAndThoseOutOfRangeAreNotTold() {
        assertFalse(WarpRuntime.tellsOfEvent(true, NEAR, false, false), "a rider has the tunnel");
        assertFalse(WarpRuntime.tellsOfEvent(true, NEAR, false, true), "a rider, even one told of the spin-up");
        assertFalse(WarpRuntime.tellsOfEvent(false, BEYOND, false, false), "out of range");
    }

    @Test
    void oneToldOfHerSpinUpIsToldHowItEndedEvenIfSheHasCloakedOrMovedOffSince() {
        assertTrue(WarpRuntime.tellsOfEvent(false, NEAR, true, true), "cloaked since her spin-up was told");
        assertTrue(WarpRuntime.tellsOfEvent(false, BEYOND, false, true), "out of range since");
    }
}
