package dev.voidcraft.engine.lab;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
