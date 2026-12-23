package dev.voidcraft.engine.lab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.Place;
import dev.voidcraft.model.block.BlockTypeId;
import org.junit.jupiter.api.Test;

/** The hand sums about floating, checked on boxes that can be done on paper. */
class LabFloatTest {

    private static final MaterialTable TABLE = LabTables.named(LabTables.TODAY);
    private static final BlockTypeId STONE = LabTables.block("minecraft:stone");
    private static final BlockTypeId WOOD = LabTables.block("minecraft:oak_planks");

    private static double tonnes(BlockTypeId block) {
        return TABLE.row(TABLE.number(block, Place.HULL)).kilograms() / 1000;
    }

    private static LabHull tub(BlockTypeId block, int x, int y, int z, boolean shut) {
        return tubWithLoad(block, x, y, z, shut, 0);
    }

    /** A box with walls one block thick. The lid may miss its middle block, and blocks may lie along one side. */
    private static LabHull tubWithLoad(BlockTypeId block, int x, int y, int z, boolean shut, int load) {
        LabHull.Builder box = LabHull.builder("tub");
        for (int cy = 0; cy < y; cy++) {
            for (int cz = 0; cz < z; cz++) {
                for (int cx = 0; cx < x; cx++) {
                    boolean wall = cx == 0 || cy == 0 || cz == 0 || cx == x - 1 || cy == y - 1 || cz == z - 1;
                    if (wall && (shut || cy < y - 1 || cx != x / 2 || cz != z / 2)
                            || cx == 1 && cy == 1 && cz > 0 && cz <= load) {
                        box.put(cx, cy, cz, block);
                    }
                }
            }
        }
        return box.build();
    }

    /** 10 x 6 x 20 with 624 blocks of wall: they push away 1,200 m3 when shut. */
    @Test
    void aShutBoxLiesAsDeepAsItsWeightSays() {
        LabFloat box = LabFloat.sealed(tub(WOOD, 10, 6, 20, true), TABLE);
        double tonnes = 624 * tonnes(WOOD);
        assertEquals(1200.0, box.volume());
        assertEquals(1000 * tonnes, box.kilograms(), 1e-6);
        assertTrue(box.floats());
        double draught = tonnes / 200;
        assertEquals(draught, box.draught(), 1e-9);
        // Her width is 10, so she swings about a point 10 x 10 / (12 x draught) above the middle of what floats her.
        assertEquals(100.0 / 12 / draught + draught / 2 - 3.0, box.righting(), 1e-9);
        assertFalse(box.tips());
        assertEquals(0.0, box.lean(), 1e-6);
    }

    /** Stone with that much room in it weighs more than the water it pushes away. */
    @Test
    void aShutBoxThatIsTooHeavySinks() {
        LabFloat box = LabFloat.sealed(tub(STONE, 10, 6, 20, true), TABLE);
        assertTrue(624 * tonnes(STONE) > 1200);
        assertEquals(1200.0, box.volume());
        assertFalse(box.floats());
    }

    /** With a hole only her own blocks keep the water out. Wood floats by itself, a big stone tub does not. */
    @Test
    void aHoleLetsTheWaterIn() {
        LabHull open = tub(WOOD, 10, 6, 20, false);
        assertEquals(623.0, LabFloat.sealed(open, TABLE).volume());
        assertTrue(LabFloat.sealed(open, TABLE).floats());
        assertTrue(LabFloat.sealed(tub(STONE, 20, 20, 20, true), TABLE).floats());
        assertFalse(LabFloat.sealed(tub(STONE, 20, 20, 20, false), TABLE).floats());
    }

    /** A tower that is 4 wide and 20 high tips over: its middle is far above the point it swings about. */
    @Test
    void aTowerTipsOver() {
        LabFloat tower = LabFloat.sealed(tub(WOOD, 4, 20, 4, true), TABLE);
        double draught = 248 * tonnes(WOOD) / 16;
        assertTrue(tower.floats());
        assertTrue(tower.tips(), tower::toString);
        assertEquals(16.0 / 12 / draught + draught / 2 - 10.0, tower.righting(), 1e-9);
    }

    /** 18 blocks along one side, 4.5 beside the middle, make her lean to it. */
    @Test
    void aWeightOnOneSideMakesHerLean() {
        LabHull ship = tubWithLoad(WOOD, 12, 5, 20, true, 18);
        LabFloat loaded = LabFloat.sealed(ship, TABLE);
        double beside = 18 * 4.5 / ship.count();
        assertEquals(Math.toDegrees(Math.atan(beside / loaded.righting())), loaded.lean(), 1e-6);
        assertTrue(loaded.lean() > 0.5, loaded::toString);
    }
}
