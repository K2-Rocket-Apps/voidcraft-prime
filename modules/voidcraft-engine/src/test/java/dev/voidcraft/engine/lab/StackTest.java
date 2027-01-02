package dev.voidcraft.engine.lab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.model.block.BlockTypeId;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Who stands on whom when the lab sets down two ships at once. */
class StackTest {

    private static final MaterialTable TABLE = LabTables.named("today");
    private static final BlockTypeId ARMOR = LabTables.block("voidcraft:strategic_armor");

    private final LabHull cart = LabHull.box("cart", ARMOR, 5, 3, 5);
    private final LabHull boat = LabHull.box("boat", ARMOR, 3, 2, 3);

    /** A long flat ship with her keel at one end: she tips over on it. */
    private static LabHull lopsided() {
        LabHull.Builder hull = LabHull.builder("lopsided");
        for (int x = 0; x < 30; x++) {
            for (int z = 0; z < 9; z++) {
                for (int y = x < 3 ? 0 : 1; y < 4; y++) {
                    hull.put(x, y, z, ARMOR);
                }
            }
        }
        return hull.build();
    }

    @Test
    void theFirstThatFindsAPlaceStandsOnHerBack() {
        Stack stack = Stack.with(cart, List.of(boat), LabHull.box("quay", ARMOR, 9, 1, 9), TABLE, 1.0);
        assertEquals("cart boat 3 0", stack.lowest().hull().name() + " " + stack.upper().name() + " "
                + stack.seat().height() + " " + stack.lowest().feet().size());
    }

    @Test
    void aShipThatStandsOnFeetOnlyHasABackToo() {
        LabHull she = lopsided();
        Stack stack = Stack.with(she, List.of(boat), cart, TABLE, 1.0);
        assertEquals("lopsided on feet, with boat on her back", stack.lowest().hull().name() + ", with "
                + stack.upper().name() + " on her back");
    }

    @Test
    void weakKeelAndUnevenDeckDoNotRuleOutFittingBothSetsOfFeet() {
        LabHull.Builder hull = LabHull.builder("carrier");
        for (int x = 0; x < 11; x++) {
            for (int z = 0; z < 11; z++) {
                hull.put(x, 1, z, ARMOR);
            }
        }
        hull.put(5, 0, 5, LabTables.block("minecraft:stone"));
        hull.put(5, 2, 5, LabTables.block("minecraft:glass"));
        LabHull carrier = hull.build();
        LabHull cargo = LabHull.box("cargo", ARMOR, 11, 3, 11);
        Stack stack = Stack.with(carrier, List.of(cargo, boat), cart, TABLE, 1.0);
        assertEquals(cargo, stack.upper());
        assertFalse(stack.lowest().feet().isEmpty());
        assertFalse(stack.riding().feet().isEmpty());
        assertTrue(stack.seat().load().holds());
    }

    @Test
    void aSupportedDeckCanNeedMoreFeetBelowTheCombinedLoad() {
        LabHull.Builder lower = LabHull.builder("carrier");
        LabHull.Builder upper = LabHull.builder("cargo");
        for (int x = 0; x < 11; x++) {
            for (int z = 0; z < 11; z++) {
                lower.put(x, 1, z, ARMOR);
                for (int y = 0; x > 0 && y < 11; y++) {
                    upper.put(x, y, z, ARMOR);
                }
            }
        }
        lower.put(5, 0, 5, LabTables.block("minecraft:stone"));
        lower.put(5, 2, 5, LabTables.block("minecraft:glass"));
        LabHull cargo = upper.build();
        // Fifteen feet have 105 MN between them. They can balance only 96.34 MN under the loaded centre.
        Stack stack = Stack.with(lower.build(), List.of(cargo), boat, TABLE, 0.5);
        assertEquals(cargo, stack.upper());
        assertFalse(stack.riding().feet().isEmpty());
        assertTrue(stack.lowest().feet().size() > 15);
        assertEquals(0, stack.seat().x());
        assertEquals(0, stack.seat().z());
        assertTrue(stack.seat().load().holds());
        assertEquals(stack.seat(), Seat.find(stack.lowest().hull(), stack.riding().hull(), TABLE).orElseThrow());
    }

    @Test
    void aRaisedRibCannotTrapTheSideOfADeckFoot() {
        LabHull.Builder lower = LabHull.builder("deck");
        for (int x = 0; x < 11; x++) {
            for (int z = 0; z < 11; z++) {
                lower.put(x, 0, z, ARMOR);
            }
        }
        lower.put(0, 1, 1, ARMOR);
        var upper = LabHull.box("cargo", ARMOR, 11, 2, 11);
        var gear = LabDeck.fit(lower.build(), upper, TABLE, 0.5).orElseThrow();
        assertTrue(gear.feet().size() >= 4);
        for (var foot : gear.feet()) {
            var cell = foot.cell();
            int away = Math.abs(cell.x()) + Math.abs(cell.z() - 1);
            assertTrue(away != 1, () -> "gear rubs the vertical face of the rib at " + cell);
        }
    }

    @Test
    void aStrongKeelDoesNotMakeAWeakSideOfTheDeckSafe() {
        LabHull.Builder lower = LabHull.builder("carrier");
        for (int x = 0; x < 12; x++) {
            for (int z = 0; z < 12; z++) {
                lower.put(x, 0, z, ARMOR);
            }
        }
        for (int z : List.of(0, 11)) {
            lower.put(0, 1, z, ARMOR);
            lower.put(11, 1, z, LabTables.block("minecraft:stone"));
        }
        LabHull cargo = LabHull.box("cargo", ARMOR, 12, 1, 12);
        // Two 0.256 MN supports on the right can balance just as much on the left.
        // The upper hull weighs 8.64 MN, well over the balanced total of 1.024 MN.
        Stack stack = Stack.with(lower.build(), List.of(cargo), cart, TABLE, 1.0);
        assertEquals(cargo, stack.upper());
        assertFalse(stack.riding().feet().isEmpty());
        assertTrue(stack.seat().load().holds());
    }

    /** The one block at the tip of her mast does not hold a tower, with feet or without. */
    @Test
    void aShipWithoutAPlaceOnHerBackStandsOnAnother() {
        LabHull.Builder hull = LabHull.builder("mast");
        for (int y = 0; y < 5; y++) {
            for (int x = -y; x <= y; x++) {
                hull.put(x, 4 - y, 0, ARMOR);
            }
        }
        hull.put(0, 5, 0, LabTables.block("minecraft:glass"));
        Stack stack = Stack.with(hull.build(), List.of(LabHull.box("tower", ARMOR, 5, 40, 5)), cart, TABLE,
                1.0);
        assertEquals("cart mast", stack.lowest().hull().name() + " " + stack.upper().name());
    }
}
