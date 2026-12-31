package dev.voidcraft.engine.solver;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.engine.body.CellDepth;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.lab.LabGround;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.model.space.BlockCell;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** What one cell of the ground holds. Soil: 300 kN and 300 kJ, 32 kN by shear on each side. Rock: 8 MN and 8 MJ. */
class GroundCellsTest {

    private static final long SHE = 1;
    private static final MaterialTable TABLE = LabTables.named(LabTables.TODAY);
    private static final GroundSource SOIL = LabGround.soil(TABLE);

    /** Soil with a shaft dug down to a height by one body. */
    private static Map<BlockCell, GroundCells.Damage> shaft(int bottom, long by) {
        Map<BlockCell, GroundCells.Damage> kept = new HashMap<>();
        for (int y = -1; y >= bottom; y--) {
            kept.put(new BlockCell(0, y, 0), new GroundCells.Damage(true, 1.0, CellDepth.NONE, by, -1 - y));
        }
        return kept;
    }

    private static Strength strength(GroundSource source, Map<BlockCell, GroundCells.Damage> kept, int y,
            boolean down) {
        GroundCells cells = new GroundCells(source, new Materials(TABLE), kept, Set.of(SHE));
        return cells.strength(0, y, 0, source.material(0, y, 0), down, down ? cells.packed(0, y, 0) : 0);
    }

    @Test
    void aReplayedSoilCellHasTheSameWearAsTheSectionItCameFrom() {
        BlockCell soil = new BlockCell(0, -1, 0);
        GroundCells first = new GroundCells(SOIL, new Materials(TABLE), Map.of(), Set.of(SHE));
        first.there(soil);
        first.damage(0, -1, 0, 0.123456789, 0, SHE);
        GroundCells next = new GroundCells(SOIL, new Materials(TABLE), first.changed(), Set.of(SHE));
        next.there(soil);
        assertEquals(first.wearAt(0, -1, 0), next.before(soil).wear());
        assertEquals(next.before(soil).wear(), next.wearAt(0, -1, 0));
    }

    @Test
    void eachPackedBlockAddsItsRowOnceMore() {
        assertEquals(300e3, strength(SOIL, Map.of(), -1, true).push());
        assertEquals(300e3 * 4, strength(SOIL, shaft(-3, SHE), -4, true).push());
        assertEquals(300e3 * 4, strength(SOIL, shaft(-3, SHE), -4, true).crush());
        assertEquals(120e3 * 4, strength(SOIL, shaft(-3, SHE), -4, true).tear());
    }

    @Test
    void itNeverHoldsMoreThanRock() {
        Strength rock = strength(LabGround.rock(TABLE), Map.of(), -1, true);
        assertEquals(8e6, rock.push());
        assertEquals(rock, strength(SOIL, shaft(-40, SHE), -41, true));
        assertEquals(rock, strength(LabGround.rock(TABLE), shaft(-3, SHE), -4, true), "rock does not get harder");
    }

    /** What lies in the ground has to be torn out to give way sideways, and packed soil holds more there as well. */
    @Test
    void whatLiesInTheGroundIsTornOutSideways() {
        assertEquals(120e3, strength(SOIL, Map.of(), -1, true).shear());
        assertEquals(120e3 * 4, strength(SOIL, shaft(-3, SHE), -4, true).shear());
        assertEquals(3.2e6, strength(LabGround.rock(TABLE), Map.of(), -1, false).shear());
    }

    @Test
    void whatIsPushedFromTheSideOrWasPackedBySomebodyElseHoldsItsRow() {
        assertEquals(300e3, strength(SOIL, shaft(-3, SHE), -4, false).push());
        assertEquals(300e3, strength(SOIL, shaft(-3, 7), -4, true).push());
    }

    @Test
    void aCellThatHangsOrStandsBareHoldsWhatItsSidesCarry() {
        double side = strength(SOIL, Map.of(), -1, false).shear();
        assertEquals(32_020, side);
        assertEquals(4 * side, strength(LabGround.cave(TABLE, 1), Map.of(), -1, true).push());
        Map<BlockCell, GroundCells.Damage> beside = new HashMap<>();
        beside.put(new BlockCell(1, -1, 0), new GroundCells.Damage(true, 1.0, CellDepth.NONE, 7, 0));
        assertEquals(3 * side, strength(SOIL, beside, -1, true).push());
        beside.put(new BlockCell(1, -1, 0), new GroundCells.Damage(true, 1.0, CellDepth.NONE, SHE, 0));
        assertEquals(300e3, strength(SOIL, beside, -1, true).push(), "what she broke herself fills the hole beside it");
        for (BlockCell cell : new BlockCell[] {new BlockCell(1, -1, 0), new BlockCell(-1, -1, 0),
                new BlockCell(0, -1, 1), new BlockCell(0, -1, -1)}) {
            beside.put(cell, new GroundCells.Damage(true, 1.0, CellDepth.NONE, 7, 0));
        }
        assertEquals(side, strength(SOIL, beside, -1, true).push(), "a lone block on the ground");
    }
}
