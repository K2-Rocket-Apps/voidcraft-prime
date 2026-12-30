package dev.voidcraft.adapter.fabric.client.tractor.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.tractor.TractorEmitterStates;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.List;
import org.junit.jupiter.api.Test;

/** What the Graviton model is told of its emitter: only what the server said, and cold when it said nothing. */
class EmitterToldTest {

    private static final long SHIP = 42L;
    private static final BlockCell CELL = new BlockCell(12_000_010, 64, 12_000_020);

    private static TractorEmitterSample sample(TractorEmitterPhase phase, int phaseTicks, int elapsed, int flags,
            int strain, int heat) {
        return new TractorEmitterSample(CELL, 1, phase, phaseTicks, elapsed, TractorMode.HOLD, 1, flags, strain,
                heat);
    }

    @Test
    void anEmitterTheServerNeverSpokeOfIsFoldedCold() {
        EmitterMotion.Told told = EmitterTold.of(new TractorEmitterStates(), SHIP, CELL, 100L, 0.0f);
        assertEquals(TractorEmitterPhase.COLD, told.phase());
        assertEquals(0.0, told.strain());
        assertEquals(0.0, told.heat());
        assertFalse(told.quick());
    }

    @Test
    void aBootingEmitterOpensAsFarAsItsBootHasRun() {
        TractorEmitterStates states = new TractorEmitterStates();
        states.accept(SHIP, List.of(sample(TractorEmitterPhase.BOOTING, 36, 0, 0, 0, 120)), 100L);
        EmitterMotion.Told told = EmitterTold.of(states, SHIP, CELL, 118L, 0.0f);
        assertEquals(TractorEmitterPhase.BOOTING, told.phase());
        assertEquals(0.5, told.progress(), 1e-9, "18 of its 36 boot ticks");
        assertEquals(120.0, told.heat());
    }

    @Test
    void aQuickChargeUnderStrainIsToldAsSuch() {
        TractorEmitterStates states = new TractorEmitterStates();
        states.accept(SHIP, List.of(sample(TractorEmitterPhase.CHARGING, 20, 5, TractorEmitterSample.QUICK, 14,
                610)), 200L);
        EmitterMotion.Told told = EmitterTold.of(states, SHIP, CELL, 205L, 0.5f);
        assertTrue(told.quick());
        assertEquals(10.5 / 20.0, told.progress(), 1e-9, "5 elapsed at the sample, 5.5 since");
        assertEquals(0.7, told.strain(), 1e-9, "14 twentieths");
        assertEquals(610.0, told.heat());
    }

    @Test
    void anotherShipsEmitterAtTheSameCellIsNotThisOne() {
        TractorEmitterStates states = new TractorEmitterStates();
        states.accept(SHIP + 1, List.of(sample(TractorEmitterPhase.HOLDING, 0, 0, 0, 3, 300)), 10L);
        assertEquals(TractorEmitterPhase.COLD, EmitterTold.of(states, SHIP, CELL, 11L, 0.0f).phase());
    }
}
