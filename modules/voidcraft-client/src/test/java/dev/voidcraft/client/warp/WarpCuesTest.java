package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Issue #43: the warp's sounds follow the crew's committed record, one cue a change at most. */
class WarpCuesTest {

    private static Warp.Progress at(long request, State state, Refusal refusal, DropCause cause) {
        return new Warp.Progress(request, state, refusal, cause, "Sol", "Alpha Centauri", 0, 0, 0, 0, false, 0f, 0f,
                List.of());
    }

    private static Warp.Progress at(long request, State state) {
        return at(request, state, Refusal.NONE, DropCause.NONE);
    }

    @Test
    void theOpeningDoesNotFlashAndSoundAnEarlyArrivalInClassicMode() {
        List<Warp.EventKind> outside = List.of(Warp.EventKind.ENGAGE, Warp.EventKind.DEPART,
                Warp.EventKind.OPENING, Warp.EventKind.ARRIVE);
        assertEquals(List.of(Warp.EventKind.DEPART, Warp.EventKind.ARRIVE),
                outside.stream().filter(WarpCues::classicOutside).toList());
        assertTrue(WarpCues.classicOutside(Warp.EventKind.DROP_OUT));
        assertFalse(WarpCues.classicOutside(Warp.EventKind.CANCEL));
        assertFalse(WarpCues.classicOutside(Warp.EventKind.TURBULENCE));
    }

    @Test
    void aWholeWarpSoundsEachStepOnce() {
        Warp.Progress[] run = {at(0, State.IDLE), at(1, State.VALIDATING), at(1, State.CHARGING), at(1, State.READY),
            at(1, State.ENGAGING), at(1, State.TRANSIT), at(1, State.ARRIVING), at(1, State.COOLDOWN),
            at(1, State.IDLE)};
        List<Optional<CombatCue>> expected = List.of(Optional.empty(), Optional.of(CombatCue.WARP_ARM),
                Optional.of(CombatCue.WARP_READY), Optional.of(CombatCue.WARP_ENGAGE), Optional.of(CombatCue.WARP_JUMP),
                Optional.of(CombatCue.WARP_DROP_OUT), Optional.empty(), Optional.empty());
        for (int i = 1; i < run.length; i++) {
            assertEquals(expected.get(i - 1), WarpCues.on(run[i - 1], run[i]), run[i - 1].state() + " -> "
                    + run[i].state());
        }
    }

    @Test
    void theSameRecordAgainIsSilent() {
        assertEquals(Optional.empty(), WarpCues.on(at(1, State.TRANSIT), at(1, State.TRANSIT)));
    }

    @Test
    void aFieldDippingBelowFullDoesNotSoundTheArmAgain() {
        assertEquals(Optional.empty(), WarpCues.on(at(1, State.READY), at(1, State.CHARGING)));
    }

    @Test
    void aFaultDropSoundsTheAbortAndAnOrderedDropTheDropOut() {
        assertEquals(Optional.of(CombatCue.WARP_ABORT), WarpCues.on(at(1, State.TRANSIT),
                at(1, State.DROPPING_OUT, Refusal.NONE, DropCause.POWER_LOST)));
        assertEquals(Optional.of(CombatCue.WARP_DROP_OUT), WarpCues.on(at(1, State.TRANSIT),
                at(1, State.DROPPING_OUT, Refusal.NONE, DropCause.ABORTED)));
    }

    @Test
    void aSpinUpThatEndsWithoutAJumpSoundsTheAbort() {
        assertEquals(Optional.of(CombatCue.WARP_ABORT), WarpCues.on(at(1, State.ENGAGING), at(1, State.COOLDOWN)));
    }

    @Test
    void theHumSoundsOnlyInTransit() {
        assertTrue(WarpCues.transitHum(at(1, State.TRANSIT)));
        assertFalse(WarpCues.transitHum(at(1, State.ARRIVING)));
    }

    private static Warp.Progress charging(int permille) {
        return new Warp.Progress(1, State.CHARGING, Refusal.NONE, DropCause.NONE, "Sol", "Alpha Centauri", permille,
                0, 0, 0, false, 0f, 0f, List.of());
    }

    @Test
    void aPlayerWhoHasJustComeAboardHearsOnlyAJustArmedDrive() {
        // 2026-12-28: a player boarding a ship already under way heard her engage, or her jump, as they came aboard.
        assertEquals(Optional.empty(), WarpCues.on(Warp.Progress.idle(), at(1, State.TRANSIT), true));
        assertEquals(Optional.empty(), WarpCues.on(Warp.Progress.idle(), at(1, State.ENGAGING), true));
        assertEquals(Optional.empty(), WarpCues.on(Warp.Progress.idle(), at(1, State.READY), true));
        assertEquals(Optional.empty(), WarpCues.on(Warp.Progress.idle(), charging(600), true));
        assertEquals(Optional.empty(), WarpCues.on(Warp.Progress.idle(), at(1, State.ARRIVING), true),
                "her drop-out is not played to one who boards as she arrives");
        assertEquals(Optional.empty(), WarpCues.on(Warp.Progress.idle(), at(1, State.DROPPING_OUT), true));
        assertEquals(Optional.of(CombatCue.WARP_DROP_OUT), WarpCues.on(Warp.Progress.idle(), at(1, State.ARRIVING)),
                "where the base rule would play it");
        assertEquals(Optional.of(CombatCue.WARP_ARM), WarpCues.on(Warp.Progress.idle(), charging(10), true),
                "a drive armed as they board is heard arming");
        assertEquals(Optional.of(CombatCue.WARP_JUMP), WarpCues.on(at(1, State.ENGAGING), at(1, State.TRANSIT),
                false), "aboard already, every step sounds");
    }
}
