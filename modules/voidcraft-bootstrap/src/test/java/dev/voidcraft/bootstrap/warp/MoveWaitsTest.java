package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.warp.WarpRuntime.MoveGate;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.warp.Warp;
import org.junit.jupiter.api.Test;

/**
 * The exacthull review's finding 4: a move never goes without its ground, and its wait now tells. Only ticks waiting
 * for the ground are counted; a join past its tear still waiting has its tear told held, once; after 5 s her crew
 * read why; a ship still where she stood gives up after 3 minutes, and one already in the corridor never does.
 */
class MoveWaitsTest {

    private static final ShipKey HER = new ShipKey(5);

    @Test
    void onlyTicksWaitingForTheGroundAreCountedNotAJoinHeldForItsTear() {
        MoveWaits waits = new MoveWaits();
        for (long tick = 1; tick <= 80; tick++) {
            waits.step(HER, MoveGate.TEAR, tick, 100, true, false);
        }
        MoveWaits.Step step = null;
        for (long tick = 81; tick <= 90; tick++) {
            step = waits.step(HER, MoveGate.CHUNKS, tick, 100, true, false);
        }
        assertEquals(10, step.waited(), "the 80 ticks held for the tear are not a wait for her ground");
        assertEquals(10, waits.step(HER, MoveGate.MOVE, 91, 100, true, false).waited());
    }

    @Test
    void aJoinPastItsTearStillWaitingHasItsTearToldHeldOnce() {
        MoveWaits waits = new MoveWaits();
        int held = 0;
        for (long tick = 90; tick <= 140; tick++) {
            MoveWaits.Step step = waits.step(HER, MoveGate.CHUNKS, tick, 100, true, false);
            if (step.holdTear()) {
                held++;
                assertEquals(100, tick, "told on its tear's tick, not before");
            }
        }
        assertEquals(1, held);
        assertTrue(waits.tearHeld(HER));
        MoveWaits other = new MoveWaits();
        for (long tick = 90; tick <= 140; tick++) {
            assertFalse(other.step(HER, MoveGate.CHUNKS, tick, 0, false, false).holdTear(), "no tear but a join's");
        }
    }

    @Test
    void herCrewReadWhyOnceTheWaitPassesFiveSecondsAndNotAfterItEnds() {
        MoveWaits waits = new MoveWaits();
        for (int tick = 1; tick <= MoveWaits.SAY_TICKS; tick++) {
            waits.step(HER, MoveGate.CHUNKS, tick, 0, false, false);
            assertEquals(Warp.Waiting.NONE, waits.waiting(HER), "tick " + tick);
        }
        waits.step(HER, MoveGate.CHUNKS, MoveWaits.SAY_TICKS + 1, 0, false, false);
        assertEquals(Warp.Waiting.DESTINATION_LOADING, waits.waiting(HER));
        waits.forget(HER);
        assertEquals(Warp.Waiting.NONE, waits.waiting(HER));
    }

    @Test
    void aShipStillWhereSheStoodStandsDownAfterThreeMinutesAndOneInTheCorridorWaitsOn() {
        MoveWaits departing = new MoveWaits();
        MoveWaits inCorridor = new MoveWaits();
        int warnings = 0;
        for (int tick = 1; tick <= 10 * MoveWaits.STAND_DOWN_TICKS; tick++) {
            MoveWaits.Step leaving = departing.step(HER, MoveGate.CHUNKS, tick, 0, false, true);
            assertEquals(tick >= MoveWaits.STAND_DOWN_TICKS, leaving.standDown(), "tick " + tick);
            MoveWaits.Step in = inCorridor.step(HER, MoveGate.CHUNKS, tick, 0, false, false);
            assertFalse(in.standDown(), "a ship in the corridor is never stood down: tick " + tick);
            warnings += in.warn() ? 1 : 0;
        }
        assertEquals(10 * MoveWaits.STAND_DOWN_TICKS / MoveWaits.WARN_TICKS, warnings);
        assertEquals(3_600, MoveWaits.STAND_DOWN_TICKS, "3 minutes");
    }
}
