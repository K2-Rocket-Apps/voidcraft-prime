package dev.voidcraft.model.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class VesselTemplateTest {

    private static final CelestialKey KEY = new CelestialKey("test", "tug");
    private static final BlockTypeId HULL = new BlockTypeId("voidcraft", "hull_plating");
    private static final BlockTypeId CONSOLE = new BlockTypeId("voidcraft", "helm_console");

    private static VesselTemplate.Block block(int x, int y, int z, BlockTypeId type, BlockFacing facing) {
        return new VesselTemplate.Block(new BlockCell(x, y, z), type, Optional.ofNullable(facing));
    }

    private static VesselTemplate tug() {
        return new VesselTemplate(KEY, "Tug", List.of(
                block(0, 1, 0, HULL, null), block(1, 1, 0, HULL, null), block(0, 2, 5, CONSOLE, BlockFacing.NORTH),
                block(-3, 4, -7, HULL, null)), List.of());
    }

    @Test
    @DisplayName("blocks are held in canonical order, and so two orderings of one template are equal")
    void canonical() {
        List<VesselTemplate.Block> blocks = new ArrayList<>(tug().blocks());
        Collections.reverse(blocks);
        VesselTemplate reversed = new VesselTemplate(KEY, "Tug", blocks, List.of());
        assertEquals(tug(), reversed);
        assertEquals(tug().fingerprint(), reversed.fingerprint());
        BlockCell first = tug().blocks().get(0).cell();
        assertEquals(new BlockCell(0, 1, 0), first, "bottom up, then z, then x");
    }

    @Test
    @DisplayName("any change to a block, a facing or a plate removal changes the fingerprint")
    void fingerprintSeesEverything() {
        long base = tug().fingerprint();
        assertNotEquals(base, new VesselTemplate(KEY, "Tug", List.of(
                block(0, 1, 0, HULL, null), block(1, 1, 0, HULL, null), block(0, 2, 5, CONSOLE, BlockFacing.SOUTH),
                block(-3, 4, -7, HULL, null)), List.of()).fingerprint());
        assertNotEquals(base, new VesselTemplate(KEY, "Tug", tug().blocks(), List.of(new BlockCell(3, 0, 3)))
                .fingerprint());
        assertNotEquals(
                new VesselTemplate(KEY, "Tug", tug().blocks(), List.of(new BlockCell(3, 0, 3))).fingerprint(),
                new VesselTemplate(KEY, "Tug", tug().blocks(), List.of(new BlockCell(3, 0, -3))).fingerprint(),
                "which plate cell is emptied is part of what a ship is");
        assertEquals(base, new VesselTemplate(KEY, "A different title", tug().blocks(), List.of()).fingerprint(),
                "a title is for diagnostics and is not part of what a ship is");
    }

    @Test
    @DisplayName("four quarter turns come home, and a turn keeps every block")
    void turns() {
        VesselTemplate west = tug().turnedBowToward(BlockFacing.WEST);
        assertEquals(tug().blockCount(), west.blockCount());
        assertEquals(tug(), west.turnedBowToward(BlockFacing.WEST).turnedBowToward(BlockFacing.WEST)
                .turnedBowToward(BlockFacing.WEST));
        assertEquals(tug(), tug().turnedBowToward(BlockFacing.SOUTH), "south is the template's own bow");
        // The console at z = 5 faces north. With the bow turned to the west, +Z points to -X, so it is at x = -5,
        // and a north facing turns with it.
        VesselTemplate.Block console = west.blocks().stream().filter(b -> b.type().equals(CONSOLE)).findFirst()
                .orElseThrow();
        assertEquals(new BlockCell(-5, 2, 0), console.cell());
        assertEquals(Optional.of(BlockFacing.EAST), console.facing());
        assertThrows(IllegalArgumentException.class, () -> tug().turnedBowToward(BlockFacing.UP));
    }

    @Test
    @DisplayName("bounds always include the whole 7x7 plate")
    void bounds() {
        BlockRegion bounds = tug().bounds();
        assertEquals(new BlockCell(-3, 0, -7), bounds.min());
        assertEquals(new BlockCell(3, 4, 5), bounds.max());
        // A template that sits wholly off one side of the plate still has the plate inside its bounds, and one that
        // reaches below the plate layer has that depth: neither is visible in the tug, whose blocks straddle both.
        VesselTemplate off = new VesselTemplate(KEY, "", List.of(block(10, 5, 10, HULL, null),
                block(10, -4, 10, HULL, null)), List.of());
        assertEquals(new BlockCell(-3, -4, -3), off.bounds().min());
        assertEquals(new BlockCell(10, 5, 10), off.bounds().max());
        VesselTemplate below = new VesselTemplate(KEY, "", List.of(block(0, -4, 0, HULL, null)), List.of());
        assertEquals(new BlockCell(3, 0, 3), below.bounds().max(), "the plate layer tops a hull hung below it");
    }

    @Test
    @DisplayName("what a template may not be")
    void refusals() {
        assertThrows(IllegalArgumentException.class, () -> new VesselTemplate(KEY, "", List.of(), List.of()), "empty");
        assertThrows(IllegalArgumentException.class, () -> block(65, 1, 0, HULL, null), "outside x");
        assertThrows(IllegalArgumentException.class, () -> block(0, 128, 0, HULL, null), "above y 127");
        assertThrows(IllegalArgumentException.class, () -> block(0, -33, 0, HULL, null), "below y -32");
        assertThrows(IllegalArgumentException.class, () -> block(0, 1, 0, BlockTypeId.AIR, null), "air");
        assertThrows(IllegalArgumentException.class, () -> new VesselTemplate(KEY, "", List.of(
                block(0, 1, 0, HULL, null), block(0, 1, 0, CONSOLE, null)), List.of()), "two blocks at one cell");
        assertThrows(IllegalArgumentException.class, () -> new VesselTemplate(KEY, "", tug().blocks(),
                List.of(new BlockCell(4, 0, 0))), "a removal outside the plate");
        assertThrows(IllegalArgumentException.class, () -> new VesselTemplate(KEY, "", List.of(
                block(0, 0, 0, HULL, null)), List.of(new BlockCell(0, 0, 0))), "a removal of a cell that is set");
        assertThrows(IllegalArgumentException.class, () -> new VesselTemplate(KEY, "x".repeat(65), tug().blocks(),
                List.of()), "title");
        assertTrue(VesselTemplate.isPlateCell(new BlockCell(3, 0, -3)));
        assertTrue(!VesselTemplate.isPlateCell(new BlockCell(3, 1, -3)));
    }
}
