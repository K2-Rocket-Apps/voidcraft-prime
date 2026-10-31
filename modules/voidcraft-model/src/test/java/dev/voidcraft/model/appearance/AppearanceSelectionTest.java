package dev.voidcraft.model.appearance;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.appearance.AppearanceSelection.Extents;
import dev.voidcraft.model.appearance.AppearanceSelection.Shape;
import dev.voidcraft.model.appearance.AppearanceSelection.Side;
import dev.voidcraft.model.space.BlockCell;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The appearance tool's selection must reach exactly the cells the player chose, in a fixed nearest-first order. */
class AppearanceSelectionTest {

    private static final BlockCell ANCHOR = new BlockCell(10, 64, -5);

    @Test
    @DisplayName("a single block is the anchor alone")
    void singleIsTheAnchor() {
        AppearanceSelection single = AppearanceSelection.single(ANCHOR);
        assertEquals(1, single.boxVolume());
        assertArrayEquals(new int[] {AppearanceSelection.pack(0, 0, 0)}, single.orderedOffsets());
        assertTrue(single.contains(ANCHOR));
        assertFalse(single.contains(ANCHOR.offset(1, 0, 0)));
    }

    @Test
    @DisplayName("extents reach each direction independently, so a selection can grow up only, or sideways only")
    void extentsAreIndependent() {
        AppearanceSelection upOnly = new AppearanceSelection(ANCHOR, new Extents(3, 0, 0, 0, 0, 0), Shape.BOX);
        assertEquals(4, upOnly.boxVolume());
        assertTrue(upOnly.contains(ANCHOR.offset(0, 3, 0)));
        assertFalse(upOnly.contains(ANCHOR.offset(0, -1, 0)), "nothing below");
        assertFalse(upOnly.contains(ANCHOR.offset(1, 0, 0)), "nothing sideways");

        AppearanceSelection eastAndSouth = new AppearanceSelection(ANCHOR, new Extents(0, 0, 0, 2, 4, 0), Shape.BOX);
        assertEquals(5 * 3, eastAndSouth.boxVolume());
        assertEquals(ANCHOR.x(), eastAndSouth.minX());
        assertEquals(ANCHOR.x() + 4, eastAndSouth.maxX());
        assertEquals(ANCHOR.z(), eastAndSouth.minZ());
        assertEquals(ANCHOR.z() + 2, eastAndSouth.maxZ());
        assertEquals(ANCHOR.y(), eastAndSouth.minY());
        assertEquals(ANCHOR.y(), eastAndSouth.maxY());
    }

    @Test
    @DisplayName("a radius reaches only toward the sides it is given")
    void radiusHonoursSides() {
        Extents horizontal = Extents.radius(5, EnumSet.of(Side.NORTH, Side.SOUTH, Side.EAST, Side.WEST));
        assertEquals(new Extents(0, 0, 5, 5, 5, 5), horizontal);
        Extents upAndEast = Extents.radius(2, EnumSet.of(Side.UP, Side.EAST));
        assertEquals(2, upAndEast.toward(Side.UP));
        assertEquals(2, upAndEast.toward(Side.EAST));
        assertEquals(0, upAndEast.toward(Side.DOWN));
        assertEquals(0, upAndEast.toward(Side.WEST));
    }

    @Test
    @DisplayName("two corners make the box between them, whichever way round they are")
    void cornersMakeTheBoxBetweenThem() {
        BlockCell far = ANCHOR.offset(-3, 2, 4);
        AppearanceSelection box = AppearanceSelection.corners(ANCHOR, far);
        AppearanceSelection reversed = AppearanceSelection.corners(far, ANCHOR);
        assertEquals(4 * 3 * 5, box.boxVolume());
        assertEquals(box.boxVolume(), reversed.boxVolume());
        assertEquals(cells(box), cells(reversed));
        assertEquals(Math.min(ANCHOR.x(), far.x()), box.minX());
        assertEquals(Math.max(ANCHOR.z(), far.z()), box.maxZ());
        assertTrue(AppearanceSelection.cornersFit(ANCHOR, far));
        assertFalse(AppearanceSelection.cornersFit(ANCHOR, ANCHOR.offset(AppearanceSelection.MAX_EXTENT + 1, 0, 0)));
        assertThrows(IllegalArgumentException.class,
                () -> AppearanceSelection.corners(ANCHOR, ANCHOR.offset(0, 0, -AppearanceSelection.MAX_EXTENT - 1)));
    }

    @Test
    @DisplayName("corners on two different ships or a ship and the ground cannot make a selection")
    void distantCornersDoNotFit() {
        // A ship's blocks live in the shipyard, millions of blocks from the world they fly over.
        BlockCell shipyard = new BlockCell(28_000_000, 64, 28_000_000);
        assertFalse(AppearanceSelection.cornersFit(ANCHOR, shipyard));
    }

    @Test
    @DisplayName("an ellipsoid stays inside its box and reaches the middle of each face")
    void ellipsoidIsInscribed() {
        AppearanceSelection sphere = new AppearanceSelection(ANCHOR, Extents.radius(4, EnumSet.allOf(Side.class)),
                Shape.ELLIPSOID);
        AppearanceSelection box = new AppearanceSelection(ANCHOR, sphere.extents(), Shape.BOX);
        Set<BlockCell> inSphere = cells(sphere);
        assertTrue(cells(box).containsAll(inSphere));
        assertTrue(inSphere.size() < box.boxVolume());
        for (Side side : Side.values()) {
            BlockCell tip = switch (side) {
                case UP -> ANCHOR.offset(0, 4, 0);
                case DOWN -> ANCHOR.offset(0, -4, 0);
                case NORTH -> ANCHOR.offset(0, 0, -4);
                case SOUTH -> ANCHOR.offset(0, 0, 4);
                case EAST -> ANCHOR.offset(4, 0, 0);
                case WEST -> ANCHOR.offset(-4, 0, 0);
            };
            assertTrue(inSphere.contains(tip), "reaches " + side);
        }
        assertFalse(inSphere.contains(ANCHOR.offset(4, 4, 4)), "the box's corner is outside");
    }

    @Test
    @DisplayName("a half-ellipsoid is cut at the anchor's plane when a side is off")
    void halfEllipsoid() {
        AppearanceSelection dome = new AppearanceSelection(ANCHOR,
                Extents.radius(3, EnumSet.complementOf(EnumSet.of(Side.DOWN))), Shape.ELLIPSOID);
        for (BlockCell cell : cells(dome)) {
            assertTrue(cell.y() >= ANCHOR.y(), "nothing below the anchor");
        }
        assertTrue(dome.contains(ANCHOR.offset(0, 3, 0)));
        assertTrue(dome.contains(ANCHOR.offset(3, 0, 0)));
    }

    @Test
    @DisplayName("the cells come nearest first, and the order is the same every time")
    void orderIsNearestFirstAndStable() {
        AppearanceSelection box = new AppearanceSelection(ANCHOR, Extents.radius(3, EnumSet.allOf(Side.class)),
                Shape.BOX);
        int[] first = box.orderedOffsets();
        int[] second = box.orderedOffsets();
        assertArrayEquals(first, second);
        assertEquals(box.boxVolume(), first.length);
        assertEquals(AppearanceSelection.pack(0, 0, 0), first[0], "the anchor comes first");
        long previous = -1;
        for (int packed : first) {
            int dx = AppearanceSelection.offsetX(packed);
            int dy = AppearanceSelection.offsetY(packed);
            int dz = AppearanceSelection.offsetZ(packed);
            long distance = (long) dx * dx + (long) dy * dy + (long) dz * dz;
            assertTrue(distance >= previous, "nearest first");
            previous = distance;
        }
        assertEquals(cells(box).size(), first.length, "every cell exactly once");
    }

    @Test
    @DisplayName("packing round-trips every offset a selection can hold")
    void packingRoundTrips() {
        int max = AppearanceSelection.MAX_EXTENT;
        for (int dx : new int[] {-max, -1, 0, 1, max}) {
            for (int dy : new int[] {-max, 0, max}) {
                for (int dz : new int[] {-max, 7, max}) {
                    int packed = AppearanceSelection.pack(dx, dy, dz);
                    assertEquals(dx, AppearanceSelection.offsetX(packed));
                    assertEquals(dy, AppearanceSelection.offsetY(packed));
                    assertEquals(dz, AppearanceSelection.offsetZ(packed));
                }
            }
        }
        assertThrows(IllegalArgumentException.class, () -> AppearanceSelection.pack(max + 1, 0, 0));
    }

    @Test
    @DisplayName("a selection over the volume cap is refused before a single cell is listed")
    void volumeCap() {
        int max = AppearanceSelection.MAX_EXTENT;
        AppearanceSelection huge = new AppearanceSelection(ANCHOR, new Extents(max, max, max, max, max, max),
                Shape.BOX);
        assertFalse(huge.withinLimits());
        assertThrows(IllegalStateException.class, huge::orderedOffsets);
        assertThrows(IllegalArgumentException.class, () -> new Extents(max + 1, 0, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Extents(0, -1, 0, 0, 0, 0));
        assertEquals(max, Extents.NONE.with(Side.WEST, max + 50).west(), "with() clamps");
    }

    @Test
    @DisplayName("chunk cell keys keep x, z and a signed y")
    void chunkCellKeys() {
        for (int y : new int[] {-2048, -384, -1, 0, 1, 639, 2047}) {
            int key = ChunkCellKey.of(-17, y, 33);
            assertEquals(15, ChunkCellKey.localX(key));
            assertEquals(1, ChunkCellKey.localZ(key));
            assertEquals(y, ChunkCellKey.y(key));
        }
    }

    private static Set<BlockCell> cells(AppearanceSelection selection) {
        Set<BlockCell> cells = new HashSet<>();
        for (int packed : selection.orderedOffsets()) {
            cells.add(selection.anchor().offset(AppearanceSelection.offsetX(packed),
                    AppearanceSelection.offsetY(packed), AppearanceSelection.offsetZ(packed)));
        }
        return cells;
    }
}
