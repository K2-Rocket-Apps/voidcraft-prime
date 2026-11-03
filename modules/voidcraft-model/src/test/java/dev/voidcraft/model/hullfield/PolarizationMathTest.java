package dev.voidcraft.model.hullfield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@link PolarizationMath}: shared capacity, the stacking cap, the hit window and absorption (ADR-0148 D2). */
class PolarizationMathTest {

    private static final HullFieldTuning STANDARD = HullFieldTuning.STANDARD;

    @Test
    @DisplayName("an emitter backs each section with its capacity times its share of the cells it covers")
    void capacityIsSharedByCoverage() {
        // 300 of the emitter's 1,200 cells lie in this section: a quarter of 1,800.
        List<PolarizationMath.EmitterShare> shares = List.of(new PolarizationMath.EmitterShare(STANDARD, 300, 1200, 1));
        assertEquals(450, PolarizationMath.sectionCapacity(shares, 300, 1.0, 4, 1.0));
    }

    @Test
    @DisplayName("stacking emitters over the same plating stops adding once each cell is backed to its ceiling")
    void stackingIsCapped() {
        List<PolarizationMath.EmitterShare> twenty = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            twenty.add(new PolarizationMath.EmitterShare(STANDARD, 50, 50, 1));
        }
        int stacked = PolarizationMath.sectionCapacity(twenty, 50, 1.0, 4, 1.0);
        assertEquals(50 * STANDARD.perCellCeilingEnergy(), stacked, "twenty emitters on 50 cells: 50 cells x ceiling");
        List<PolarizationMath.EmitterShare> one = List.of(new PolarizationMath.EmitterShare(STANDARD, 50, 50, 1));
        assertEquals(stacked, PolarizationMath.sectionCapacity(one, 50, 1.0, 4, 1.0),
                "one emitter already saturates a small section");
    }

    @Test
    @DisplayName("camouflage halves capacity, a cloak removes it, and the power level and shields pip scale it")
    void capacityScales() {
        List<PolarizationMath.EmitterShare> shares = List.of(new PolarizationMath.EmitterShare(STANDARD, 300, 300, 1));
        int full = PolarizationMath.sectionCapacity(shares, 300, 1.0, 4, 1.0);
        assertEquals(full / 2, PolarizationMath.sectionCapacity(shares, 300, 0.5, 4, 1.0));
        assertEquals(0, PolarizationMath.sectionCapacity(shares, 300, 0.0, 4, 1.0));
        assertTrue(PolarizationMath.sectionCapacity(shares, 300, 1.0, 1, 1.0) < full);
        assertTrue(PolarizationMath.sectionCapacity(shares, 300, 1.0, 4, 2.0) > full, "more shields pips, more energy");
        assertTrue(PolarizationMath.sectionCapacity(shares, 300, 1.0, 4, 0.5) < full);
    }

    @Test
    @DisplayName("regeneration stops after a hit, runs at half rate, then recovers fully")
    void regenWindow() {
        assertEquals(0.0, PolarizationMath.regenWindow(0, STANDARD));
        assertEquals(0.0, PolarizationMath.regenWindow(STANDARD.regenPauseTicks() - 1, STANDARD));
        assertEquals(0.5, PolarizationMath.regenWindow(STANDARD.regenPauseTicks(), STANDARD));
        assertEquals(1.0, PolarizationMath.regenWindow(
                STANDARD.regenPauseTicks() + STANDARD.regenHalfRateTicks(), STANDARD));
    }

    @Test
    @DisplayName("an unpowered emitter restores nothing; a served one restores its share")
    void regenFollowsServedPower() {
        PolarizationMath.EmitterShare starved = new PolarizationMath.EmitterShare(STANDARD, 100, 100, 0.0);
        PolarizationMath.EmitterShare served = new PolarizationMath.EmitterShare(STANDARD, 100, 100, 1.0);
        assertEquals(0.0, PolarizationMath.sectionRegenPerTick(List.of(starved), 4, 1.0, 1.0));
        assertEquals(STANDARD.regenPerTick(), PolarizationMath.sectionRegenPerTick(List.of(served), 4, 1.0, 1.0), 1e-9);
        assertEquals(STANDARD.regenPerTick() / 2.0,
                PolarizationMath.sectionRegenPerTick(List.of(served), 4, 1.0, 0.5), 1e-9, "a warm emitter halves");
    }

    @Test
    @DisplayName("a section takes what it holds and no more, and charge never exceeds capacity")
    void absorbAndRegenClamp() {
        assertEquals(250, PolarizationMath.absorb(300.7, 250));
        assertEquals(300, PolarizationMath.absorb(300.7, 400), "the rest reaches the hull");
        assertEquals(0, PolarizationMath.absorb(0.4, 400), "less than a whole unit absorbs nothing");
        assertEquals(500.0, PolarizationMath.regenStep(499.0, 500, 6.0));
        assertEquals(0.0, PolarizationMath.regenStep(499.0, 0, 6.0), "no capacity, no charge");
    }

    @Test
    @DisplayName("bands: strong over two thirds, fair over a third, low under, depleted at nothing")
    void bands() {
        assertEquals(HullFieldBand.STRONG, PolarizationMath.bandOf(700, 1000));
        assertEquals(HullFieldBand.FAIR, PolarizationMath.bandOf(500, 1000));
        assertEquals(HullFieldBand.LOW, PolarizationMath.bandOf(100, 1000));
        assertEquals(HullFieldBand.DEPLETED, PolarizationMath.bandOf(0.5, 1000));
        assertEquals(HullFieldBand.DEPLETED, PolarizationMath.bandOf(10, 0));
    }

    @Test
    @DisplayName("an emitter draws its hold while energised and its regeneration on top while restoring")
    void draw() {
        assertEquals(0, PolarizationMath.polarizationWatts(STANDARD, false, true, 4));
        assertEquals(STANDARD.holdWatts(), PolarizationMath.polarizationWatts(STANDARD, true, false, 4));
        assertEquals(STANDARD.holdWatts() + STANDARD.regenWatts(),
                PolarizationMath.polarizationWatts(STANDARD, true, true, 4));
        assertTrue(PolarizationMath.polarizationWatts(STANDARD, true, true, 1)
                < PolarizationMath.polarizationWatts(STANDARD, true, true, 4));
    }
}
