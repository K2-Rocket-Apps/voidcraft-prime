package dev.voidcraft.model.transporter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockTypeId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@code voidcraft:hull_appearance}'s wire form (ADR-0154 D3). */
class HullAppearanceShellTest {

    private static HullAppearanceShell big() {
        int size = 190;
        byte[] cells = new byte[size * 40 * 60];
        for (int x = 0; x < size; x++) {
            for (int y = 0; y < 40; y++) {
                for (int z = 0; z < 60; z++) {
                    boolean surface = x == 0 || y == 0 || z == 0 || x == size - 1 || y == 39 || z == 59;
                    cells[(x * 40 + y) * 60 + z] = (byte) (surface ? 1 + (x + y + z) % 3 : 0);
                }
            }
        }
        List<HullAppearanceShell.Material> palette = List.of(
                new HullAppearanceShell.Material(AppearanceMaterial.HULL, Optional.of("voidcraft:hull_plate")),
                new HullAppearanceShell.Material(AppearanceMaterial.GLASS, Optional.empty()),
                new HullAppearanceShell.Material(AppearanceMaterial.WEAPON, Optional.empty()));
        return new HullAppearanceShell(7, 3, true, size, 40, 60, 1.0f, palette, cells,
                Optional.of(new float[] {0f, 0.38f, 0f, 0.92f}));
    }

    @Test
    @DisplayName("a Bastion-sized DEEP shell is split into chunks and joined back whole, in any order")
    void roundTrip() {
        HullAppearanceShell shell = big();
        List<HullAppearanceShell.Chunk> chunks = new ArrayList<>(shell.chunks());
        assertTrue(chunks.size() <= HullAppearanceShell.MAX_CHUNKS, "chunks: " + chunks.size());
        Collections.reverse(chunks);
        List<HullAppearanceShell.Chunk> wire = new ArrayList<>();
        for (HullAppearanceShell.Chunk chunk : chunks) {
            wire.add(HullAppearanceShell.Chunk.decode(chunk.encode()));
        }
        HullAppearanceShell joined = HullAppearanceShell.join(wire);
        assertArrayEquals(shell.cells(), joined.cells());
        assertEquals(shell.palette(), joined.palette());
        assertArrayEquals(shell.orientation().orElseThrow(), joined.orientation().orElseThrow());
        assertEquals(shell.filled(), joined.filled());
        assertThrows(IllegalArgumentException.class, () -> HullAppearanceShell.join(wire.subList(0,
                wire.size() - 1)), "a chunk missing");
    }

    @Test
    @DisplayName("a BETTER shell names no block and carries no orientation; a weapon's id is never named")
    void disclosureRules() {
        byte[] cells = new byte[8];
        assertThrows(IllegalArgumentException.class, () -> new HullAppearanceShell(1, 1, false, 2, 2, 2, 1f,
                List.of(new HullAppearanceShell.Material(AppearanceMaterial.HULL, Optional.of("a:b"))), cells,
                Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> new HullAppearanceShell(1, 1, false, 2, 2, 2, 1f,
                List.of(), cells, Optional.of(new float[] {0, 0, 0, 1})));
        assertThrows(IllegalArgumentException.class, () -> new HullAppearanceShell.Material(
                AppearanceMaterial.WEAPON, Optional.of("voidcraft:phaser_array")));
        assertThrows(IllegalArgumentException.class, () -> new HullAppearanceShell(1, 1, false, 65, 1, 1, 1f,
                List.of(), new byte[65], Optional.empty()), "past BETTER's 64 cells");
    }

    @Test
    @DisplayName("blocks fall in their class by the words of their id")
    void classes() {
        assertEquals(AppearanceMaterial.GLASS, AppearanceMaterial.of(new BlockTypeId("voidcraft", "canopy_glass")));
        assertEquals(AppearanceMaterial.ENGINE, AppearanceMaterial.of(new BlockTypeId("voidcraft", "main_engine")));
        assertEquals(AppearanceMaterial.WEAPON, AppearanceMaterial.of(new BlockTypeId("voidcraft", "phaser_array")));
        assertEquals(AppearanceMaterial.SENSOR, AppearanceMaterial.of(new BlockTypeId("voidcraft", "search_array")),
                "a search array is a sensor, not a weapon");
        assertEquals(AppearanceMaterial.LIGHT, AppearanceMaterial.of(new BlockTypeId("minecraft", "sea_lantern")));
        assertEquals(AppearanceMaterial.HULL, AppearanceMaterial.of(new BlockTypeId("minecraft", "iron_block")));
        assertTrue(AppearanceMaterial.ENGINE.allowListed());
        assertFalse(AppearanceMaterial.WEAPON.allowListed());
    }
}
