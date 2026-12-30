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
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

/** The movie's readout: each emitter's number and heat, the exact strain, and what charges, from the server's word. */
class TractorReadoutTest {

    private static final long COSCO = 7L;
    private static final BlockCell E0 = new BlockCell(90, 64, 200);
    private static final BlockCell E1 = new BlockCell(100, 64, 200);
    private static final BlockCell E2 = new BlockCell(104, 64, 200);

    private static TractorEmitterSample at(BlockCell cell, TractorEmitterPhase phase, int ticks, int elapsed,
            int group, int flags, int strain, int heat) {
        return new TractorEmitterSample(cell, 1, phase, ticks, elapsed, TractorMode.HOLD, group, flags, strain, heat);
    }

    private static List<TractorEmitterStates.View> ship(long tick, TractorEmitterSample... samples) {
        TractorEmitterStates states = new TractorEmitterStates();
        states.accept(COSCO, List.of(samples), tick);
        return List.copyOf(states.forShip(COSCO));
    }

    @Test
    void whileTheLeadBootsTheReadoutSaysHowFarAndHowLong() {
        List<TractorEmitterStates.View> views = ship(100, at(E0, TractorEmitterPhase.COLD, 0, 0, 0, 0, 0, 0),
                at(E1, TractorEmitterPhase.BOOTING, 36, 0, 0, 0, 0, 80));
        TractorReadout.Readout read = TractorReadout.of(views, E1.centreInModel(), null, 118, 0.0);
        TractorReadout.Charge charge = read.charge().orElseThrow();
        assertTrue(charge.booting());
        assertEquals(0.5, charge.done(), 1e-9);
        assertEquals(0.9, charge.left(), 1e-9, "18 ticks left");
        assertEquals(List.of(new TractorMovieCard.Emitter(2, 80)), read.emitters(), "E1 is the ship's second");
    }

    @Test
    void whileHoldingItShowsEveryBeamOfTheGroupAndTheWorstStrain() {
        List<TractorEmitterStates.View> views = ship(400, at(E0, TractorEmitterPhase.COLD, 0, 0, 0, 0, 0, 0),
                at(E1, TractorEmitterPhase.HOLDING, 0, 0, 1, 0, 9, 610),
                at(E2, TractorEmitterPhase.HOLDING, 0, 0, 1, 0, 14, 450));
        TractorReadout.Readout read = TractorReadout.of(views, E1.centreInModel(), E2.centreInModel(), 401, 0.0);
        assertEquals(List.of(new TractorMovieCard.Emitter(2, 610), new TractorMovieCard.Emitter(3, 450)),
                read.emitters());
        assertEquals(OptionalInt.of(14), read.twentieths());
        assertFalse(read.charge().isPresent(), "nothing charges");
    }

    @Test
    void aHelperQuickChargingIsNamedByItsNumber() {
        List<TractorEmitterStates.View> views = ship(600, at(E1, TractorEmitterPhase.HOLDING, 0, 0, 1, 0, 11, 500),
                at(E2, TractorEmitterPhase.CHARGING, 20, 5, 1, TractorEmitterSample.QUICK, 0, 100));
        TractorReadout.Charge charge = TractorReadout.of(views, E1.centreInModel(), E2.centreInModel(), 600, 0.0)
                .charge().orElseThrow();
        assertFalse(charge.booting());
        assertEquals(OptionalInt.of(2), charge.quick());
        assertEquals(0.25, charge.done(), 1e-9);
        assertEquals(0.75, charge.left(), 1e-9);
    }

    @Test
    void anEmitterTheServerHasNotSpokenOfShowsNothing() {
        TractorReadout.Readout read = TractorReadout.of(List.of(), E1.centreInModel(), null, 10, 0.0);
        assertTrue(read.emitters().isEmpty());
        assertEquals(OptionalInt.empty(), read.twentieths());
        assertFalse(read.charge().isPresent());
    }
}
