package dev.voidcraft.model.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * ADR-0187 as the owner had it on 2026-12-29: a cue of a break-in carries its staging, the Movie's berth, her turn
 * among those who come in together, how many come and the longest of them, the same in every stage. She who outruns
 * them ends it with GOT_AWAY.
 */
class WarpBreachStagingTest {

    @Test
    void gotAwayIsTheLastStageSoTheWireNumbersStand() {
        Warp.BreachStage[] stages = Warp.BreachStage.values();
        assertEquals(6, stages.length);
        assertEquals(Warp.BreachStage.FAILED, stages[4]);
        assertEquals(Warp.BreachStage.GOT_AWAY, stages[5]);
    }

    @Test
    void aCueCarriesItsStagingThroughEveryRoleItIsToldTo() {
        Warp.Breach tear = Warp.Breach.tear(Warp.BreachRole.HOST, 41, 9, 0).staged(3, 1, 4, 96);
        assertEquals(3, tear.berth());
        assertEquals(1, tear.order());
        assertEquals(4, tear.together());
        assertEquals(96, tear.longest());
        for (Warp.BreachRole role : Warp.BreachRole.values()) {
            Warp.Breach told = tear.toldTo(role);
            assertEquals(3, told.berth());
            assertEquals(1, told.order());
            assertEquals(4, told.together());
            assertEquals(96, told.longest());
        }
    }

    @Test
    void aCueWithoutStagingIsTheFirstOfOneOnHerSidesFirstBerth() {
        Warp.Breach above = new Warp.Breach(Warp.BreachStage.CLOSING, Warp.BreachRole.HOST, 41, 9, 1, 340, 0, 0);
        assertEquals(ChaseBerths.of(1, 0), above.berth());
        assertEquals(0, above.order());
        assertEquals(1, above.together());
        assertEquals(0, above.longest());
    }

    @Test
    void stagingOutOfTheMoviesRangeIsRefused() {
        Warp.Breach cue = Warp.Breach.tear(Warp.BreachRole.CHASER, 41, 9, 0);
        assertThrows(IllegalArgumentException.class, () -> cue.staged(5, 0, 1, 10), "five berths");
        assertThrows(IllegalArgumentException.class, () -> cue.staged(0, 1, 1, 10), "her turn is among them");
        assertThrows(IllegalArgumentException.class, () -> cue.staged(0, 0, 0, 10), "at least herself");
        assertThrows(IllegalArgumentException.class, () -> cue.staged(0, 0, 6, 10), "five at most");
        assertThrows(IllegalArgumentException.class, () -> cue.staged(0, 0, 1, -1));
        assertThrows(IllegalArgumentException.class, () -> cue.staged(0, 0, 1, 0x10000));
    }
}
