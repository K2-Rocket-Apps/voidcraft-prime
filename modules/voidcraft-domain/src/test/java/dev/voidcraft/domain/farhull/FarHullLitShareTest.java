package dev.voidcraft.domain.farhull;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.farhull.FarHullLevel;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #999, the live run of 2026-12-28: from several kilometres the Cosco was drawn almost all window-blue. A lit
 * block won its whole grid cell, and a lit child won its coarse cell level after level, so a hull with many windows
 * became all window at the coarse levels. The share of a hull's outside that glows must stay about the same at every
 * level: rows of small windows thin out to scattered lit cells, a big solid glowing part stays lit, and the rest is
 * hull.
 *
 * <p>Red without the change: with lit-wins cells {@link #windowsAtOneInSixteenKeepTheirShareAtEveryLevel} finds L0 at
 * about a quarter lit and L1 and L2 all lit; {@link #theResultDoesNotDependOnTheOrderSectionsArrive} finds a cell kept
 * by whichever block came first and a palette in arrival order; {@link #lightsInsideTheHullDoNotLightItsOutside} finds
 * lit coarse cells over an interior that cannot be seen.
 */
class FarHullLitShareTest {

    private static final BlockTypeId PLATE = new BlockTypeId("voidcraft", "hull_plate");
    private static final BlockTypeId DARK = new BlockTypeId("voidcraft", "hull_plate_dark");
    private static final BlockTypeId WINDOW = new BlockTypeId("minecraft", "glass");
    private static final BlockTypeId LAMP = new BlockTypeId("voidcraft", "engine_glow");

    private static final FarHullPalette TINTS = type -> type.equals(PLATE) ? 0x707070
            : type.equals(DARK) ? 0x404448
            : type.equals(WINDOW) ? 0x99ccff | FarHullLevel.LIT
            : type.equals(LAMP) ? 0xffaa44 | FarHullLevel.LIT : FarHullPalette.INVISIBLE;

    /** What stands at a block, or null for air. */
    private interface Hull {
        BlockTypeId at(int x, int y, int z);
    }

    /** The hull cut into its 16-block sections, in x, y, z order; sections holding nothing are left out. */
    private static List<BlockSection> sections(BlockRegion extent, Hull hull) {
        List<BlockSection> out = new ArrayList<>();
        BlockCell min = extent.min();
        BlockCell max = extent.max();
        int edge = BlockSection.EDGE;
        for (int sx = Math.floorDiv(min.x(), edge) * edge; sx <= max.x(); sx += edge) {
            for (int sy = Math.floorDiv(min.y(), edge) * edge; sy <= max.y(); sy += edge) {
                for (int sz = Math.floorDiv(min.z(), edge) * edge; sz <= max.z(); sz += edge) {
                    List<BlockSection.Entry> palette = new ArrayList<>();
                    palette.add(BlockSection.Entry.AIR);
                    List<BlockTypeId> types = new ArrayList<>();
                    short[] indices = new short[BlockSection.CELLS];
                    boolean any = false;
                    for (int dx = 0; dx < edge; dx++) {
                        for (int dy = 0; dy < edge; dy++) {
                            for (int dz = 0; dz < edge; dz++) {
                                int x = sx + dx;
                                int y = sy + dy;
                                int z = sz + dz;
                                if (x > max.x() || y > max.y() || z > max.z() || x < min.x() || y < min.y()
                                        || z < min.z()) {
                                    continue;
                                }
                                BlockTypeId type = hull.at(x, y, z);
                                if (type == null) {
                                    continue;
                                }
                                int index = types.indexOf(type);
                                if (index < 0) {
                                    types.add(type);
                                    palette.add(new BlockSection.Entry(type, true, Optional.empty()));
                                    index = types.size() - 1;
                                }
                                indices[BlockSection.index(dx, dy, dz)] = (short) (index + 1);
                                any = true;
                            }
                        }
                    }
                    if (any) {
                        out.add(BlockSection.of(new BlockCell(sx, sy, sz), palette, indices));
                    }
                }
            }
        }
        return out;
    }

    private static FarHullGrid.Sealed fold(BlockRegion extent, List<BlockSection> sections) {
        FarHullGrid grid = new FarHullGrid(extent, TINTS);
        sections.forEach(grid::accept);
        return grid.seal();
    }

    private static boolean lit(FarHullLevel level, int quad) {
        return (level.paletteColour(level.colour(quad)) & FarHullLevel.LIT) != 0;
    }

    /** @return the share of a level's outer surface, by area, that glows */
    private static double litShare(FarHullLevel level) {
        long lit = 0;
        long all = 0;
        for (int i = 0; i < level.quadCount(); i++) {
            long area = (long) level.w(i) * level.h(i);
            all += area;
            lit += lit(level, i) ? area : 0;
        }
        return all == 0 ? 0 : (double) lit / all;
    }

    /** A 256 x 64 x 64 hollow hull a block thick, windows in rows: every fourth block of every fourth row. */
    private static final BlockRegion LINER = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(255, 63, 63));

    private static BlockTypeId liner(int x, int y, int z) {
        boolean xFace = x == 0 || x == 255;
        boolean yFace = y == 0 || y == 63;
        boolean zFace = z == 0 || z == 63;
        if (!xFace && !yFace && !zFace) {
            return null;
        }
        boolean window = xFace ? y % 4 == 2 && z % 4 == 2 : yFace ? x % 4 == 2 && z % 4 == 2 : x % 4 == 2 && y % 4 == 2;
        return window ? WINDOW : PLATE;
    }

    /** Within 40% of the hull's own lit share: about 3.5 standard deviations of the coarsest level's sample. */
    private static final double TOLERANCE = 0.4;

    @Test
    @DisplayName("windows at one block in sixteen glow over about a sixteenth of the outside at every level")
    void windowsAtOneInSixteenKeepTheirShareAtEveryLevel() {
        long windows = 0;
        long shell = 0;
        for (int x = 0; x <= 255; x++) {
            for (int y = 0; y <= 63; y++) {
                for (int z = 0; z <= 63; z++) {
                    BlockTypeId type = liner(x, y, z);
                    shell += type == null ? 0 : 1;
                    windows += type == WINDOW ? 1 : 0;
                }
            }
        }
        double share = (double) windows / shell;
        assertEquals(1.0 / 16, share, 0.005, "the hull is a sixteenth window");
        FarHullGrid.Sealed sealed = fold(LINER, sections(LINER, FarHullLitShareTest::liner));
        assertEquals(2, sealed.cellBlocks(), "a 256-block hull is folded two blocks a cell");
        List<FarHullLevel> levels = FarHullMesher.mesh(sealed);
        assertEquals(3, levels.size());
        for (FarHullLevel level : levels) {
            double drawn = litShare(level);
            assertEquals(share, drawn, share * TOLERANCE, "L" + level.level() + " glows over " + drawn
                    + " of her outside, against the hull's " + share);
        }
    }

    @Test
    @DisplayName("a solid glowing slab, such as an engine's strip, stays lit at every level")
    void aSolidGlowingSlabStaysLitAtEveryLevel() {
        BlockRegion extent = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(63, 15, 63));
        Hull hull = (x, y, z) -> y >= 12 && x >= 16 && x < 48 && z >= 16 && z < 48 ? LAMP : PLATE;
        List<FarHullLevel> levels = FarHullMesher.mesh(fold(extent, sections(extent, hull)));
        assertEquals(3, levels.size());
        for (FarHullLevel level : levels) {
            int cell = Math.round(level.cellSize());
            long litTop = 0;
            for (int i = 0; i < level.quadCount(); i++) {
                if (level.axis(i) != 1 || !level.positive(i)) {
                    continue;
                }
                // +y faces: u is z, v is x.
                int z0 = level.u0(i) * cell;
                int x0 = level.v0(i) * cell;
                int z1 = z0 + level.w(i) * cell;
                int x1 = x0 + level.h(i) * cell;
                boolean over = x0 >= 16 && x1 <= 48 && z0 >= 16 && z1 <= 48;
                if (over) {
                    assertTrue(lit(level, i), "L" + level.level() + ": the slab's top is lit at quad " + i);
                    litTop += (long) (x1 - x0) * (z1 - z0);
                } else {
                    assertTrue(!lit(level, i), "L" + level.level() + ": the plating round it is not lit");
                }
            }
            assertEquals(32 * 32, litTop, "L" + level.level() + ": the whole of the slab's top is drawn lit");
        }
    }

    @Test
    @DisplayName("the same hull folds to the same cells, palette and levels whatever order her sections arrive in")
    void theResultDoesNotDependOnTheOrderSectionsArrive() {
        // Cells of two blocks that straddle sections, two hull colours and two lit ones, all mixed in one cell.
        Hull hull = (x, y, z) -> {
            BlockTypeId shell = liner(x, y, z);
            if (shell == null) {
                return null;
            }
            int mix = Math.floorMod(x * 7 + y * 13 + z * 3, 11);
            return mix == 0 ? LAMP : mix < 4 ? DARK : shell;
        };
        List<BlockSection> sections = sections(LINER, hull);
        FarHullGrid.Sealed first = fold(LINER, sections);
        List<FarHullLevel> expected = FarHullMesher.mesh(first);
        Random shuffle = new Random(999);
        for (int run = 0; run < 3; run++) {
            List<BlockSection> again = new ArrayList<>(sections);
            if (run == 0) {
                Collections.reverse(again);
            } else {
                Collections.shuffle(again, shuffle);
            }
            FarHullGrid.Sealed sealed = fold(LINER, again);
            assertArrayEquals(first.palette(), sealed.palette(), "the palette does not follow arrival order");
            assertArrayEquals(first.cells(), sealed.cells(), "no cell is kept by whichever block came first");
            assertEquals(expected, FarHullMesher.mesh(sealed), "every level is the same");
        }
    }

    @Test
    @DisplayName("a block changed and the hull scanned again changes the one cell it stands in, and nothing else")
    void aRescanAfterOneBlockChangesTouchesOnlyItsCell() {
        FarHullGrid.Sealed before = fold(LINER, sections(LINER, FarHullLitShareTest::liner));
        Hull changed = (x, y, z) -> x == 101 && y == 0 && z == 30 ? LAMP : liner(x, y, z);
        FarHullGrid.Sealed after = fold(LINER, sections(LINER, changed));
        int at = (50 * after.sizeY() + 0) * after.sizeZ() + 15;
        for (int i = 0; i < after.cells().length; i++) {
            if (i != at) {
                assertEquals(before.palette()[before.cells()[i]], after.palette()[after.cells()[i]],
                        "cell " + i + " is as it was");
            }
        }
    }

    @Test
    @DisplayName("lamps behind the plating, which no eye outside can see, do not light her outside at a coarse level")
    void lightsInsideTheHullDoNotLightItsOutside() {
        // A solid hull a plate thick, lamps packed behind it: the inside of a lit hangar or a lit deck.
        BlockRegion extent = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(63, 31, 63));
        Hull hull = (x, y, z) -> x == 0 || y == 0 || z == 0 || x == 63 || y == 31 || z == 63 ? PLATE : LAMP;
        List<FarHullLevel> levels = FarHullMesher.mesh(fold(extent, sections(extent, hull)));
        assertEquals(3, levels.size());
        for (FarHullLevel level : levels) {
            assertEquals(0.0, litShare(level), "L" + level.level() + " shows only her plating");
        }
    }

    @Test
    @DisplayName("a hull with nothing that glows has no lit cell at any level")
    void anUnlitHullHasNoLitCell() {
        Hull hull = (x, y, z) -> {
            BlockTypeId shell = liner(x, y, z);
            return shell == null ? null : (x + z) % 3 == 0 ? DARK : PLATE;
        };
        for (FarHullLevel level : FarHullMesher.mesh(fold(LINER, sections(LINER, hull)))) {
            for (int i = 0; i < level.quadCount(); i++) {
                assertTrue(!lit(level, i), "L" + level.level() + " quad " + i + " is unlit");
            }
        }
    }
}
