package dev.voidcraft.client.schematic.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.schematic.DisplayTransition;
import dev.voidcraft.client.schematic.SchematicPalette;
import dev.voidcraft.client.schematic.SystemsDisplayMode;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The figures behind a ship standing on a light table: her rise, her brightness and the table under her. */
class LightTableLookTest {

    @Test
    @DisplayName("she rises from nothing to whole in order, and is simply there for a viewer who asked for stillness")
    void rises() {
        assertEquals(0.0, LightTableLook.risen(0.0, false));
        assertEquals(1.0, LightTableLook.risen(LightTableLook.RISE_DELAY + LightTableLook.RISE_SECONDS, false));
        double before = 0.0;
        for (double age = 0.0; age < 2.0; age += 0.05) {
            double risen = LightTableLook.risen(age, false);
            assertTrue(risen >= before, "she never sinks back");
            before = risen;
        }
        assertEquals(1.0, LightTableLook.risen(0.0, true));
    }

    @Test
    @DisplayName("no block stands before she starts, every block stands when she is whole, and lower ones come first")
    void everyBlockArrives() {
        for (double height : new double[] {1.0, 12.0, 60.0, 400.0}) {
            for (double late : new double[] {0.0, 0.5, 1.0}) {
                assertTrue(LightTableLook.front(0.0, height, late) < 0.0, "nothing at the start");
                assertTrue(LightTableLook.front(1.0, height, late) > height, "everything at the end");
                assertTrue(LightTableLook.front(0.6, height, late) > LightTableLook.front(0.4, height, late));
            }
            assertEquals(LightTableLook.front(0.5, height, 1.0), LightTableLook.whole(0.5, height));
            assertEquals(Double.POSITIVE_INFINITY, LightTableLook.whole(1.0, height));
        }
    }

    @Test
    @DisplayName("her plates stay solid in every mode, and the mode's own systems are the brightest")
    void staysSolid() {
        for (SystemsDisplayMode mode : SystemsDisplayMode.values()) {
            float[] hull = LightTableLook.hull(new DisplayTransition(mode, 0.0));
            for (SchematicPalette.Family family : SchematicPalette.Family.values()) {
                assertTrue(hull[family.ordinal() * 4 + 3] >= LightTableLook.FAINTEST - 1.0e-6, mode + " " + family);
            }
        }
        DisplayTransition power = new DisplayTransition(SystemsDisplayMode.POWER, 0.0);
        int reactors = SchematicPalette.Family.POWER.ordinal() * 4 + 3;
        int guns = SchematicPalette.Family.WEAPONS.ordinal() * 4 + 3;
        assertTrue(LightTableLook.hull(power)[reactors] > LightTableLook.hull(power)[guns]);
        assertTrue(LightTableLook.parts(power)[reactors] > LightTableLook.parts(power)[guns]);
    }

    @Test
    @DisplayName("a system's block is its own size up close, grows to stay visible, and never grows past its limit")
    void partsStayVisible() {
        assertEquals(LightTableLook.PART_HALF, LightTableLook.partHalf(20.0));
        assertTrue(LightTableLook.partHalf(3.0) > LightTableLook.PART_HALF);
        assertEquals(LightTableLook.PART_HALF_MOST, LightTableLook.partHalf(0.01));
    }

    @Test
    @DisplayName("the table lies under the ship and reaches past her ends, whichever way she is longest")
    void tableFitsTheShip() {
        for (int[] size : new int[][] {{1, 1, 1}, {27, 14, 46}, {90, 20, 30}, {300, 80, 900}}) {
            BlockRegion extent = BlockRegion.between(new BlockCell(-4, 60, 7),
                    new BlockCell(-5 + size[0], 59 + size[1], 6 + size[2]));
            LightTableLook.Ground ground = LightTableLook.ground(extent);
            assertTrue(ground.floor() < 60, "under her");
            assertTrue(ground.radius() >= Math.max(size[0], size[2]) * 0.5, "past her ends");
        }
    }
}
