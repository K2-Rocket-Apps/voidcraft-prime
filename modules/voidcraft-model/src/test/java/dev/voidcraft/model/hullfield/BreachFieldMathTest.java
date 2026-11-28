package dev.voidcraft.model.hullfield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@link BreachFieldMath}: formation schedule, spread order, absorption and phases (ADR-0148 D3). */
class BreachFieldMathTest {

    @Test
    @DisplayName("the projection crosses 40 blocks a second and never takes longer than 0.6 s")
    void projectionTime() {
        assertEquals(1, BreachFieldMath.projectionTicks(0.0));
        assertEquals(5, BreachFieldMath.projectionTicks(10.0));
        assertEquals(BreachFieldMath.MAX_PROJECTION_TICKS, BreachFieldMath.projectionTicks(400.0));
    }

    @Test
    @DisplayName("the spread takes 0.3 to 0.7 s, longer for bigger holes")
    void spreadTime() {
        assertEquals(BreachFieldMath.MIN_SPREAD_TICKS, BreachFieldMath.spreadTicks(1));
        assertTrue(BreachFieldMath.spreadTicks(5) >= BreachFieldMath.spreadTicks(1));
        assertEquals(BreachFieldMath.MAX_SPREAD_TICKS, BreachFieldMath.spreadTicks(500));
    }

    @Test
    @DisplayName("an irregular five-cell hole fills outward from where the projection arrived")
    void spreadFillsOutwardAcrossAnIrregularHole() {
        BlockCell a = new BlockCell(0, 0, 0);
        BlockCell b = new BlockCell(1, 0, 0);
        BlockCell c = new BlockCell(2, 0, 0);
        BlockCell d = new BlockCell(2, 1, 0);
        BlockCell e = new BlockCell(2, 2, 0);
        Map<BlockCell, Integer> delays = BreachFieldMath.spreadDelays(List.of(a, b, c, d, e), a, 8);
        assertEquals(0, delays.get(a));
        assertTrue(delays.get(a) < delays.get(b) && delays.get(b) < delays.get(c)
                && delays.get(c) < delays.get(d) && delays.get(d) < delays.get(e));
        assertEquals(8, delays.get(e), "the furthest cell fills last, at the end of the spread");
    }

    @Test
    @DisplayName("a cell the hole does not connect to the arrival still fills, last")
    void disconnectedCellFillsLast() {
        BlockCell a = new BlockCell(0, 0, 0);
        BlockCell far = new BlockCell(9, 9, 9);
        Map<BlockCell, Integer> delays = BreachFieldMath.spreadDelays(List.of(a, far), a, 6);
        assertEquals(6, delays.get(far));
        assertThrows(IllegalArgumentException.class, () -> BreachFieldMath.spreadDelays(List.of(a), far, 6));
    }

    @Test
    @DisplayName("with a seal, the seal fills first and the rest of the hole after it, outward from the seal")
    void sealThenFill() {
        BlockCell s0 = new BlockCell(0, 0, 0);
        BlockCell s1 = new BlockCell(0, 1, 0);
        BlockCell f0 = new BlockCell(-1, 0, 0);
        BlockCell f1 = new BlockCell(-2, 0, 0);
        Map<BlockCell, Integer> delays = BreachFieldMath.sealThenFillDelays(List.of(s0, s1), List.of(f1, f0), s0, 6,
                8);
        assertEquals(4, delays.size());
        assertEquals(0, delays.get(s0));
        assertEquals(6, delays.get(s1), "the seal is done when its spread is");
        assertTrue(delays.get(f0) > 6 && delays.get(f1) > delays.get(f0), "the fill follows, outward: " + delays);
        assertEquals(14, delays.get(f1), "and ends when its own spread does");
    }

    @Test
    @DisplayName("a field may patch several times its containment, never more than a client is sent")
    void cellLimit() {
        assertEquals(4 * HullFieldTuning.LIGHT.breachCellsPerCluster(),
                BreachFieldMath.cellLimit(HullFieldTuning.LIGHT));
        assertEquals(BreachFieldMath.ORIGINAL_MAX_FIELD_CELLS, BreachFieldMath.cellLimit(HullFieldTuning.STANDARD));
        assertEquals(BreachFieldMath.ORIGINAL_MAX_FIELD_CELLS, BreachFieldMath.cellLimit(HullFieldTuning.CAPITAL));
        // ADR-0174: the two larger classes seal larger holes, up to the raised ceiling a client is sent.
        assertEquals(BreachFieldMath.MAX_FIELD_CELLS, BreachFieldMath.cellLimit(HullFieldTuning.SUPERCAPITAL));
        assertEquals(BreachFieldMath.MAX_FIELD_CELLS, BreachFieldMath.cellLimit(HullFieldTuning.STRATEGIC));
        assertEquals(384, BreachFieldMath.MAX_FIELD_CELLS);
        assertTrue(BreachFieldMath.cellLimit(HullFieldTuning.CAPITAL)
                >= HullFieldTuning.CAPITAL.breachCellsPerCluster());
    }

    @Test
    @DisplayName("a field takes up to its integrity; below 35 % it reads unstable; at zero it collapses")
    void absorbAndPhases() {
        assertEquals(400, BreachFieldMath.absorb(900, 400));
        assertEquals(100, BreachFieldMath.absorb(100, 400), "the excess continues into the hull");
        assertEquals(BreachFieldPhase.STABLE, BreachFieldMath.upPhaseOf(900, 900));
        assertEquals(BreachFieldPhase.UNSTABLE, BreachFieldMath.upPhaseOf(100, 900));
        assertEquals(BreachFieldPhase.COLLAPSED, BreachFieldMath.upPhaseOf(0, 900));
    }

    @Test
    @DisplayName("holes larger than a class's containment do not fit")
    void fits() {
        assertTrue(BreachFieldMath.fits(5, HullFieldTuning.LIGHT));
        assertFalse(BreachFieldMath.fits(7, HullFieldTuning.LIGHT));
        assertTrue(BreachFieldMath.fits(7, HullFieldTuning.STANDARD));
        assertFalse(BreachFieldMath.fits(0, HullFieldTuning.STANDARD));
    }

    @Test
    @DisplayName("forming a field costs three times holding it")
    void containmentDraw() {
        int unit = HullFieldTuning.STANDARD.containmentWatts();
        assertEquals(3 * unit, BreachFieldMath.containmentWatts(HullFieldTuning.STANDARD, 1, 0));
        assertEquals(2 * unit, BreachFieldMath.containmentWatts(HullFieldTuning.STANDARD, 0, 2));
    }

    @Test
    @DisplayName("the projection arrives at the hole cell nearest the emitter")
    void nearestCell() {
        BlockCell a = new BlockCell(0, 0, 0);
        BlockCell b = new BlockCell(5, 0, 0);
        assertEquals(b, BreachFieldMath.nearestCell(List.of(a, b), 9.0, 0.5, 0.5));
    }
}
