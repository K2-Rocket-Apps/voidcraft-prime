package dev.voidcraft.client.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorWire;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TractorEmitterStatesTest {

    private static final BlockCell E1 = new BlockCell(10, 64, 20);
    private static final BlockCell E2 = new BlockCell(-10, 64, 20);

    private static TractorEmitterSample booting(BlockCell cell, int elapsed) {
        return new TractorEmitterSample(cell, 1, TractorEmitterPhase.BOOTING, 36, elapsed, TractorMode.HOLD, 1,
                TractorEmitterSample.LEAD, 0, 120);
    }

    @Test
    @DisplayName("a booting emitter's progress counts on by the client's clock between packets")
    void progressCountsOn() {
        TractorEmitterStates states = new TractorEmitterStates();
        states.accept(7L, List.of(booting(E1, 9)), 100L);

        TractorEmitterStates.View view = states.find(7L, E1).orElseThrow();
        assertEquals(9.0 / 36.0, view.progress(100L, 0.0), 1e-9);
        assertEquals(18.0 / 36.0, view.progress(109L, 0.0), 1e-9);
        assertEquals(18.5 / 36.0, view.progress(109L, 0.5), 1e-9);
        assertEquals(1.0, view.progress(200L, 0.0), 1e-9, "never past the end of its phase");
        assertEquals(36.0 - 18.0, view.remainingTicks(109L, 0.0), 1e-9);
    }

    @Test
    @DisplayName("an emitter the client was told nothing of reads as cold, and so does one whose packet left it out")
    void untoldIsCold() {
        TractorEmitterStates states = new TractorEmitterStates();
        assertEquals(TractorEmitterPhase.COLD, states.phaseOf(7L, E1, 0L));

        states.accept(7L, List.of(booting(E1, 0), booting(E2, 0)), 10L);
        assertEquals(TractorEmitterPhase.BOOTING, states.phaseOf(7L, E2, 10L));
        states.accept(7L, List.of(booting(E1, 1)), 11L);
        assertEquals(TractorEmitterPhase.COLD, states.phaseOf(7L, E2, 11L), "the newest set replaces the ship's");
        assertEquals(1, states.forShip(7L).size());
    }

    @Test
    @DisplayName("a ship the server stopped refreshing is forgotten after the stale time")
    void staleShipsAreForgotten() {
        TractorEmitterStates states = new TractorEmitterStates();
        states.accept(7L, List.of(booting(E1, 0)), 0L);
        states.expire(TractorWire.EMITTER_STALE_TICKS - 1L);
        assertTrue(states.find(7L, E1).isPresent());
        states.expire(TractorWire.EMITTER_STALE_TICKS);
        assertTrue(states.find(7L, E1).isEmpty());
        assertEquals(0, states.ships());
    }

    @Test
    @DisplayName("a reset forgets every ship, as on a disconnect")
    void resetForgets() {
        TractorEmitterStates states = new TractorEmitterStates();
        states.accept(7L, List.of(booting(E1, 0)), 0L);
        states.accept(8L, List.of(booting(E2, 0)), 0L);
        states.reset();
        assertEquals(0, states.ships());
    }
}
