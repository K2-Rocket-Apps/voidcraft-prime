package dev.voidcraft.domain.vessel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.VesselTemplate;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class VesselBuildPlanTest {

    private static final CelestialKey KEY = new CelestialKey("test", "hull");
    private static final BlockTypeId HULL = new BlockTypeId("voidcraft", "hull_plating");
    private static final BlockCell PLATE = new BlockCell(1_000, 128, 2_000);

    private static VesselTemplate.Block block(int x, int y, int z) {
        return new VesselTemplate.Block(new BlockCell(x, y, z), HULL, Optional.of(BlockFacing.NORTH));
    }

    /** A solid box of the given extent, 1..dx by 1..dy by 1..dz. */
    private static VesselTemplate solid(int dx, int dy, int dz, List<BlockCell> removals) {
        List<VesselTemplate.Block> blocks = new ArrayList<>();
        for (int x = 1; x <= dx; x++) {
            for (int y = 1; y <= dy; y++) {
                for (int z = 1; z <= dz; z++) {
                    blocks.add(block(x - 32, y, z - 32));
                }
            }
        }
        return new VesselTemplate(KEY, "", blocks, removals);
    }

    private static Set<BlockCell> cellsOf(List<List<BlockMutation>> plans) {
        Set<BlockCell> cells = new HashSet<>();
        int total = 0;
        for (List<BlockMutation> plan : plans) {
            for (BlockMutation mutation : plan) {
                cells.add(mutation.cell());
                total++;
            }
        }
        assertEquals(total, cells.size(), "every cell appears once");
        return cells;
    }

    @Test
    @DisplayName("a small hull is one plan: its blocks, with the template's facings, placed from the plate centre")
    void smallHull() {
        VesselTemplate template = new VesselTemplate(KEY, "", List.of(block(0, 1, 0), block(2, 1, -1)), List.of());
        List<List<BlockMutation>> plans = VesselBuildPlan.of(template, PLATE);
        assertEquals(1, plans.size());
        assertEquals(List.of(
                (BlockMutation) new BlockMutation.SetBlock(new BlockCell(1_000, 129, 2_000), HULL,
                        Optional.of(BlockFacing.NORTH)),
                new BlockMutation.SetBlock(new BlockCell(1_002, 129, 1_999), HULL, Optional.of(BlockFacing.NORTH))),
                plans.get(0).stream().sorted(java.util.Comparator.comparingInt(m -> m.cell().x())).toList());
    }

    @Test
    @DisplayName("plate removals are RemoveBlock mutations in the first plan")
    void plateRemovals() {
        VesselTemplate template = new VesselTemplate(KEY, "", List.of(block(0, 1, 0)),
                List.of(new BlockCell(3, 0, 3), new BlockCell(-3, 0, -3)));
        List<List<BlockMutation>> plans = VesselBuildPlan.of(template, PLATE);
        long removals = plans.get(0).stream().filter(m -> m instanceof BlockMutation.RemoveBlock).count();
        assertEquals(2, removals);
        assertTrue(plans.get(0).get(0) instanceof BlockMutation.RemoveBlock, "removals come first");
    }

    @Test
    @DisplayName("9,000 blocks make three plans of whole sections, none over 4,096, and every cell once")
    void manyBlocks() {
        VesselTemplate template = solid(20, 20, 23, List.of());
        assertEquals(9_200, template.blockCount());
        List<List<BlockMutation>> plans = VesselBuildPlan.of(template, PLATE);
        assertEquals(3, plans.size());
        int total = 0;
        for (List<BlockMutation> plan : plans) {
            assertTrue(plan.size() <= VesselBuildPlan.MAX_PLAN_MUTATIONS, "plan of " + plan.size());
            total += plan.size();
        }
        assertEquals(9_200, total);
        assertEquals(9_200, cellsOf(plans).size());
    }

    @Test
    @DisplayName("the union of the plans' cells is exactly the template's blocks plus its plate removals")
    void union() {
        List<BlockCell> removals = List.of(new BlockCell(0, 0, 0), new BlockCell(1, 0, 1));
        VesselTemplate template = solid(5, 5, 5, removals);
        Set<BlockCell> expected = new HashSet<>();
        for (VesselTemplate.Block b : template.blocks()) {
            expected.add(new BlockCell(PLATE.x() + b.cell().x(), PLATE.y() + b.cell().y(), PLATE.z() + b.cell().z()));
        }
        for (BlockCell r : removals) {
            expected.add(new BlockCell(PLATE.x() + r.x(), PLATE.y() + r.y(), PLATE.z() + r.z()));
        }
        assertEquals(expected, cellsOf(VesselBuildPlan.of(template, PLATE)));
    }

    @Test
    @DisplayName("plans are in keel-up order: no plan starts lower than the one before it")
    void keelUp() {
        VesselTemplate template = solid(20, 40, 23, List.of());
        List<List<BlockMutation>> plans = VesselBuildPlan.of(template, PLATE);
        int previousLowest = Integer.MIN_VALUE;
        for (List<BlockMutation> plan : plans) {
            int lowest = plan.stream().mapToInt(m -> m.cell().y()).min().orElseThrow();
            assertTrue(lowest >= previousLowest, "a plan starts at y " + lowest + " after one at " + previousLowest);
            previousLowest = lowest;
        }
    }

    @Test
    @DisplayName("two calls give equal lists, and a turned template gives the cells of the turned template")
    void deterministicAndTurned() {
        VesselTemplate template = solid(7, 4, 9, List.of(new BlockCell(2, 0, 2)));
        assertEquals(VesselBuildPlan.of(template, PLATE), VesselBuildPlan.of(template, PLATE));
        VesselTemplate east = template.turnedBowToward(BlockFacing.EAST);
        Set<BlockCell> turned = cellsOf(VesselBuildPlan.of(east, PLATE));
        Set<BlockCell> expected = new HashSet<>();
        for (VesselTemplate.Block b : east.blocks()) {
            expected.add(new BlockCell(PLATE.x() + b.cell().x(), PLATE.y() + b.cell().y(), PLATE.z() + b.cell().z()));
        }
        east.plateRemovals().forEach(r -> expected.add(
                new BlockCell(PLATE.x() + r.x(), PLATE.y() + r.y(), PLATE.z() + r.z())));
        assertEquals(expected, turned);
    }

    @Test
    @DisplayName("a plan is never larger than the budget it is cut for, a section larger than it is cut across plans "
            + "in the same order, and every cell is still committed once")
    void plansAreCutToTheBudget() {
        VesselTemplate template = solid(20, 20, 23, List.of(new BlockCell(3, 0, 3)));
        List<List<BlockMutation>> whole = VesselBuildPlan.of(template, PLATE);
        for (int budget : new int[] {1, 7, 256, 300, 2_048, 4_096}) {
            List<List<BlockMutation>> cut = VesselBuildPlan.of(template, PLATE, budget);
            assertTrue(cut.stream().allMatch(plan -> !plan.isEmpty() && plan.size() <= budget), "budget " + budget);
            assertEquals(cellsOf(whole), cellsOf(cut), "the same cells at budget " + budget);
            assertEquals(whole.stream().mapToInt(List::size).sum(), cut.stream().mapToInt(List::size).sum(),
                    "and each once, at budget " + budget);
            List<BlockMutation> flatWhole = whole.stream().flatMap(List::stream).toList();
            List<BlockMutation> flatCut = cut.stream().flatMap(List::stream).toList();
            assertEquals(flatWhole, flatCut, "and in the same order, at budget " + budget);
        }
    }

    @Test
    @DisplayName("a budget outside 1 to 4,096 is refused")
    void budgetBounds() {
        VesselTemplate template = solid(2, 2, 2, List.of());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> VesselBuildPlan.of(template, PLATE, 0));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> VesselBuildPlan.of(template, PLATE, 4_097));
    }

    /** Two full-width sections side by side: x 0 to 15 and 16 to 31, z 0 to 15 and y 1 to 11 (2,816 cells each). */
    private static VesselTemplate twoSections() {
        List<VesselTemplate.Block> blocks = new ArrayList<>();
        for (int x = 0; x < 32; x++) {
            for (int y = 1; y <= 11; y++) {
                for (int z = 0; z < 16; z++) {
                    blocks.add(block(x, y, z));
                }
            }
        }
        return new VesselTemplate(KEY, "", blocks, List.of());
    }

    @Test
    @DisplayName("sections stay whole where they fit: two sections of 2,816 are two plans at a budget of 4,096, not "
            + "one of 4,096 and one of 1,536, and a section larger than the budget is cut in order")
    void sectionsStayWhole() {
        VesselTemplate template = twoSections();
        assertEquals(List.of(2_816, 2_816),
                VesselBuildPlan.of(template, PLATE, 4_096).stream().map(List::size).toList());
        assertEquals(List.of(2_000, 816, 2_000, 816),
                VesselBuildPlan.of(template, PLATE, 2_000).stream().map(List::size).toList());
        assertEquals(5_632, VesselBuildPlan.of(template, PLATE, 4_096).stream().mapToInt(List::size).sum());
    }
}
