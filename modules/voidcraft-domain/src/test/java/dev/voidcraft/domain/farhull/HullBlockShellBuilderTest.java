package dev.voidcraft.domain.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockProperties;
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.farhull.HullBlockShell;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/** ADR-0182 Amendment 2: what of a hull an eye outside her sees, block for block. */
class HullBlockShellBuilderTest {

    static final BlockSection.Entry STONE = entry("stone");
    static final BlockSection.Entry GLASS = entry("glass");
    static final BlockSection.Entry CONSOLE = new BlockSection.Entry(new BlockTypeId("voidcraft", "helm_console"),
            true, Optional.of(BlockFacing.EAST), BlockProperties.of(Map.of("lit", "true")));
    static final BlockSection.Entry CHEST = entry("chest");
    static final Predicate<BlockTypeId> SEE_THROUGH = type -> type.path().equals("glass");

    static BlockSection.Entry entry(String path) {
        return new BlockSection.Entry(new BlockTypeId("minecraft", path), true, Optional.empty());
    }

    /** A hull as cells, read into sections as the Ship API reads them. */
    static final class Hull {
        final Map<BlockCell, BlockSection.Entry> cells = new HashMap<>();

        Hull box(int x0, int y0, int z0, int x1, int y1, int z1, BlockSection.Entry what) {
            for (int x = x0; x <= x1; x++) {
                for (int y = y0; y <= y1; y++) {
                    for (int z = z0; z <= z1; z++) {
                        boolean face = x == x0 || x == x1 || y == y0 || y == y1 || z == z0 || z == z1;
                        if (face) {
                            cells.put(new BlockCell(x, y, z), what);
                        }
                    }
                }
            }
            return this;
        }

        Hull put(int x, int y, int z, BlockSection.Entry what) {
            if (what == null) {
                cells.remove(new BlockCell(x, y, z));
            } else {
                cells.put(new BlockCell(x, y, z), what);
            }
            return this;
        }

        BlockRegion extent() {
            int[] min = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
            int[] max = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
            for (BlockCell c : cells.keySet()) {
                min[0] = Math.min(min[0], c.x());
                min[1] = Math.min(min[1], c.y());
                min[2] = Math.min(min[2], c.z());
                max[0] = Math.max(max[0], c.x());
                max[1] = Math.max(max[1], c.y());
                max[2] = Math.max(max[2], c.z());
            }
            return BlockRegion.between(new BlockCell(min[0], min[1], min[2]), new BlockCell(max[0], max[1], max[2]));
        }

        List<BlockSection> sections() {
            Map<BlockCell, Map<BlockCell, BlockSection.Entry>> by = new HashMap<>();
            cells.forEach((cell, what) -> by.computeIfAbsent(BlockSection.sectionMinOf(cell), k -> new HashMap<>())
                    .put(cell, what));
            List<BlockSection> out = new ArrayList<>();
            by.forEach((min, held) -> {
                List<BlockSection.Entry> palette = new ArrayList<>(List.of(BlockSection.Entry.AIR));
                short[] indices = new short[BlockSection.CELLS];
                held.forEach((cell, what) -> {
                    int at = palette.indexOf(what);
                    if (at < 0) {
                        at = palette.size();
                        palette.add(what);
                    }
                    indices[BlockSection.index(cell.x() - min.x(), cell.y() - min.y(), cell.z() - min.z())] =
                            (short) at;
                });
                out.add(BlockSection.of(min, palette, indices));
            });
            return out;
        }

        HullBlockShell shell() {
            HullBlockShellBuilder.Result result = HullBlockShellBuilder.build(extent(), sections(), SEE_THROUGH);
            return assertInstanceOf(HullBlockShellBuilder.Result.Built.class, result, result.toString()).shell();
        }
    }

    @Test
    void aClosedHullIsSentByItsSkinAndNothingInside() {
        // A 7-block cube, hollow, across a section boundary, with a chest and a console inside.
        Hull hull = new Hull().box(13, 13, 13, 19, 19, 19, STONE).put(16, 16, 16, CHEST).put(15, 14, 15, CONSOLE);
        HullBlockShell shell = hull.shell();
        assertEquals(7 * 7 * 7 - 5 * 5 * 5, shell.blocks(), "every block of her skin, nothing else");
        assertEquals(Optional.of(STONE), shell.at(13, 16, 16));
        assertEquals(Optional.of(STONE), shell.at(19, 19, 19));
        assertEquals(Optional.empty(), shell.at(16, 16, 16), "the chest inside is never sent");
        assertEquals(Optional.empty(), shell.at(15, 14, 15), "nor the console");
        assertEquals(List.of(STONE), shell.palette(), "nothing inside is named, not even in the palette");
        int counted = shell.sections().stream().mapToInt(HullBlockShell.Section::blocks).sum();
        assertEquals(shell.blocks(), counted);
        assertTrue(shell.sections().size() > 1, "her sections, each of them, as she is read");
    }

    @Test
    void throughAWindowOneBlockDeepIsSeenAndNoFurther() {
        // A 9 x 7 x 7 hull with a window in her west wall; behind it a console against the glass, and a chest a
        // block further in.
        Hull hull = new Hull().box(0, 0, 0, 8, 6, 6, STONE).put(0, 3, 3, GLASS).put(1, 3, 3, CONSOLE)
                .put(2, 3, 3, CHEST).put(1, 1, 1, CHEST);
        HullBlockShell shell = hull.shell();
        assertEquals(Optional.of(GLASS), shell.at(0, 3, 3));
        assertEquals(Optional.of(CONSOLE), shell.at(1, 3, 3), "the console behind the glass, as it stands");
        assertEquals(Optional.empty(), shell.at(2, 3, 3), "one block deep, no further");
        assertEquals(Optional.empty(), shell.at(1, 1, 1), "nothing away from the window");
        assertTrue(shell.palette().contains(CONSOLE), "facing and properties kept with it");
    }

    @Test
    void anOpenHatchShowsWhatTheEyeReachesThroughIt() {
        // An open hatch in the floor: the air inside is outside air now, so the inner faces of her far wall show.
        Hull hull = new Hull().box(0, 0, 0, 6, 6, 6, STONE).put(3, 0, 3, null).put(3, 3, 3, CHEST);
        HullBlockShell shell = hull.shell();
        assertEquals(Optional.of(CHEST), shell.at(3, 3, 3), "the chest seen through the hatch");
        assertEquals(Optional.empty(), shell.at(3, 0, 3));
    }

    @Test
    void aHullOverTheCapsIsRefusedAndSaysWhy() {
        BlockRegion huge = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(511, 127, 255));
        HullBlockShellBuilder.Result tooBig = HullBlockShellBuilder.build(huge, List.of(), SEE_THROUGH);
        HullBlockShellBuilder.Result.TooLarge refused = assertInstanceOf(HullBlockShellBuilder.Result.TooLarge.class,
                tooBig);
        assertTrue(refused.why().contains("cells"), refused.why());
        assertTrue(HullBlockShellBuilder.fits(BlockRegion.between(new BlockCell(0, 0, 0),
                new BlockCell(255, 59, 199))), "the Tempest's extent fits");
        assertTrue(!HullBlockShellBuilder.fits(huge));

        // More shell blocks than the cap: a flat plate one block thick, 300 x 300.
        Hull plate = new Hull();
        for (int x = 0; x < 300; x++) {
            for (int z = 0; z < 300; z++) {
                plate.put(x, 0, z, STONE);
            }
        }
        HullBlockShellBuilder.Result overBlocks = HullBlockShellBuilder.build(plate.extent(), plate.sections(),
                SEE_THROUGH);
        assertTrue(assertInstanceOf(HullBlockShellBuilder.Result.TooLarge.class, overBlocks).why().contains("blocks"));
    }

    @Test
    void theSameBlocksGiveTheSameShellWhateverOrderTheirSectionsCameIn() {
        Hull hull = new Hull().box(13, 13, 13, 40, 20, 19, STONE).put(13, 15, 15, GLASS).put(14, 15, 15, CONSOLE);
        List<BlockSection> sections = hull.sections();
        HullBlockShell one = ((HullBlockShellBuilder.Result.Built) HullBlockShellBuilder.build(hull.extent(),
                sections, SEE_THROUGH)).shell();
        List<BlockSection> reversed = new ArrayList<>(sections);
        java.util.Collections.reverse(reversed);
        HullBlockShell two = ((HullBlockShellBuilder.Result.Built) HullBlockShellBuilder.build(hull.extent(),
                reversed, SEE_THROUGH)).shell();
        assertEquals(one.palette(), two.palette());
        assertEquals(one.blocks(), two.blocks());
        for (int i = 0; i < one.sections().size(); i++) {
            assertEquals(one.sections().get(i).min(), two.sections().get(i).min());
            assertTrue(java.util.Arrays.equals(one.sections().get(i).cells(), two.sections().get(i).cells()));
        }
    }
}
