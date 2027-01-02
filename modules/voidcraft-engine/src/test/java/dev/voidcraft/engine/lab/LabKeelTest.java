package dev.voidcraft.engine.lab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.model.block.BlockTypeId;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The hand sums about what a ship stands on. */
class LabKeelTest {

    private static final MaterialTable TABLE = LabTables.named(LabTables.TODAY);
    private static final BlockTypeId STONE = LabTables.block("minecraft:stone");
    private static final BlockTypeId ARMOR = LabTables.block("voidcraft:capital_armor");

    @Test
    void aShortArmCanBeLessThanHalfABlockLong() {
        List<int[]> cells = List.of(new int[] {0, 0}, new int[] {0, 1}, new int[] {1, 0}, new int[] {1, 1});
        List<Double> push = List.of(100.0, 100.0, 1.0, 1.0);
        assertTrue(LabKeel.around(cells, 0.75, 1));
        // The two one-newton supports at 0.75 m balance only six newtons at 0.25 m.
        assertEquals(8, LabKeel.level(cells, push, 0.75, 1), 1e-6);
        assertEquals(2.0 / 0.01, LabKeel.level(cells, push, 0.51, 1), 1e-5);
    }

    /** Three wide, eleven long, on nine stones under one end and one or nine stones under the other. */
    private static LabHull onStones(boolean many) {
        LabHull.Builder ship = LabHull.builder("a ship on stones");
        stones(ship, many, 0);
        for (int y = 1; y <= 4; y++) {
            floor(ship, y, 0, 11, ARMOR);
        }
        return ship.build();
    }

    private static void stones(LabHull.Builder ship, boolean many, int y) {
        floor(ship, y, 0, 3, STONE);
        if (many) {
            floor(ship, y, 8, 11, STONE);
        } else {
            ship.put(1, y, 10, STONE);
        }
    }

    private static void floor(LabHull.Builder ship, int y, int from, int to, BlockTypeId block) {
        for (int x = 0; x < 3; x++) {
            for (int z = from; z < to; z++) {
                ship.put(x, y, z, block);
            }
        }
    }

    /**
     * The one stone under her stern holds only its own share, and those under her bow can push no harder than keeps
     * her level: she tips over that one stone, however strong the bow is.
     */
    @Test
    void aKeelThatIsWeakOnOneSideDoesNotCarryHer() {
        LabKeel weak = LabKeel.onRock(onStones(false), TABLE);
        LabKeel strong = LabKeel.onRock(onStones(true), TABLE);
        assertTrue(weak.balanced() && weak.share() > 1.5, () -> "all together they hold " + weak.share());
        assertTrue(strong.carriesHer(), "nine stones at both ends carry her");
        assertFalse(weak.carriesHer(), "one stone under her stern does not");
    }

    /**
     * Straight above, the upper ship has nine blocks under one end and one under the other. Four blocks to the side the
     * nine are under her middle.
     */
    @Test
    void anotherShipStandsWhereSheStaysLevel() {
        LabHull.Builder lower = LabHull.builder("a back on which one end holds little");
        for (int y = 0; y < 2; y++) {
            floor(lower, y, 0, 11, ARMOR);
        }
        stones(lower, false, 2);
        LabHull.Builder upper = LabHull.builder("a flat ship");
        for (int y = 0; y < 4; y++) {
            floor(upper, y, 0, 11, ARMOR);
        }
        Seat seat = Seat.find(lower.build(), upper.build(), TABLE).orElseThrow();
        assertEquals(List.of(0, -4, 9), List.of(seat.x(), seat.z(), seat.cells()), () -> "she stands at " + seat);
    }
}
