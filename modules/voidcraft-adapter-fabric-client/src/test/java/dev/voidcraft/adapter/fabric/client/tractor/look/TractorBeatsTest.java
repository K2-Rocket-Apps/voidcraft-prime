package dev.voidcraft.adapter.fabric.client.tractor.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorGroupCue;
import dev.voidcraft.model.tractor.TractorGroupEventKind;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Which shot of the movie each of the server's tractor events cuts to, and that a hidden ship cuts to none. */
class TractorBeatsTest {

    private static final long COSCO = 7L;
    private static final long STRAKE = 9L;
    private static final BlockCell E1 = new BlockCell(100, 64, 200);
    private static final BlockCell E2 = new BlockCell(104, 64, 200);

    private static TractorGroupCue cue(TractorGroupEventKind kind, Optional<BlockCell> lead, long target,
            Optional<TractorFaultCode> reason) {
        return new TractorGroupCue(kind, COSCO, target, 1, 500L, lead, List.of(E1), List.of(), TractorMode.HOLD, 0,
                100, 0, reason);
    }

    private static TractorGroupCue cue(TractorGroupEventKind kind) {
        return cue(kind, Optional.of(E1), STRAKE, Optional.empty());
    }

    private static TractorReel.Beat beatOf(TractorGroupCue cue) {
        return TractorBeats.of(cue, ship -> false).orElseThrow().beat();
    }

    @Test
    void everyEventTheServerSendsCutsToItsShot() {
        assertEquals(TractorReel.Beat.CHARGE, beatOf(cue(TractorGroupEventKind.BOOT_START)));
        assertEquals(TractorReel.Beat.CHARGE, beatOf(cue(TractorGroupEventKind.CHARGE_START)));
        assertEquals(TractorReel.Beat.LATCH, beatOf(cue(TractorGroupEventKind.LATCH)));
        assertEquals(TractorReel.Beat.STRAIN, beatOf(cue(TractorGroupEventKind.STRAIN_WARNING)));
        assertEquals(TractorReel.Beat.SNAP, beatOf(cue(TractorGroupEventKind.SNAP)));
        assertEquals(TractorReel.Beat.SYNC_LATCH, beatOf(cue(TractorGroupEventKind.SYNC_LATCH)));
        assertEquals(TractorReel.Beat.HANDOVER, beatOf(cue(TractorGroupEventKind.HANDOVER)));
        assertEquals(TractorReel.Beat.TRIP, beatOf(cue(TractorGroupEventKind.TRIP)));
        assertEquals(TractorReel.Beat.DOCKED, beatOf(cue(TractorGroupEventKind.DOCKED)), "she is home");
        assertEquals(TractorReel.Beat.RELEASE, beatOf(cue(TractorGroupEventKind.RELEASE, Optional.of(E1), STRAKE,
                Optional.of(TractorFaultCode.RELEASED_BY_CREW))));
    }

    @Test
    void aPushThatCarriedHerClearIsItsOwnShot() {
        assertEquals(TractorReel.Beat.PUSHED_CLEAR, beatOf(cue(TractorGroupEventKind.RELEASE, Optional.of(E1),
                STRAKE, Optional.of(TractorFaultCode.PUSHED_CLEAR))));
    }

    @Test
    void theShotIsOfTheLeadEmitterAndBothShips() {
        TractorBeats.Told told = TractorBeats.of(cue(TractorGroupEventKind.LATCH, Optional.of(E2), STRAKE,
                Optional.empty()), ship -> false).orElseThrow();
        assertEquals(COSCO, told.source());
        assertEquals(STRAKE, told.target());
        assertEquals(E2.centreInModel(), told.lead());
    }

    @Test
    void withNoLeadNamedTheFirstHoldingEmitterIsFilmed() {
        TractorBeats.Told told = TractorBeats.of(cue(TractorGroupEventKind.STRAIN_WARNING, Optional.empty(), STRAKE,
                Optional.empty()), ship -> false).orElseThrow();
        assertEquals(E1.centreInModel(), told.lead());
    }

    @Test
    void aShipHiddenFromThisPlayerCutsToNothing() {
        assertTrue(TractorBeats.of(cue(TractorGroupEventKind.LATCH), ship -> ship == COSCO).isEmpty());
        assertTrue(TractorBeats.of(cue(TractorGroupEventKind.LATCH), ship -> ship == STRAKE).isEmpty());
    }

    @Test
    void anEmitterBootingWithNoHullToHoldHasNothingToFilm() {
        assertTrue(TractorBeats.of(cue(TractorGroupEventKind.BOOT_START, Optional.of(E1), 0L, Optional.empty()),
                ship -> false).isEmpty());
    }
}
