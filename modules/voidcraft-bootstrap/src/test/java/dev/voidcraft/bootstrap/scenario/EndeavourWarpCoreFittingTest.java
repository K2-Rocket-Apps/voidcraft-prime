package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.warp.WarpDriveCoreTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * ADR-0185: every Endeavour carries both drive cores in her coils' class, in two nacelle cells that were plating, on
 * the same power run that feeds her coils, so `scenario warp transwarp|riptide` still finds a core to fly by.
 */
class EndeavourWarpCoreFittingTest {

    static Stream<Arguments> endeavours() {
        return Stream.of(
                Arguments.of("endeavour", (Supplier<Blueprint>) EndeavourHull::blueprint, ComponentGrade.LIGHT),
                Arguments.of("endeavour2", (Supplier<Blueprint>) EndeavourTwoHull::blueprint, ComponentGrade.CAPITAL),
                Arguments.of("endeavour3", (Supplier<Blueprint>) EndeavourThreeHull::blueprint,
                        ComponentGrade.STANDARD),
                Arguments.of("endeavour4", (Supplier<Blueprint>) EndeavourFourHull::blueprint,
                        ComponentGrade.SUPERCAPITAL),
                Arguments.of("endeavour5", (Supplier<Blueprint>) EndeavourFiveHull::blueprint,
                        ComponentGrade.STRATEGIC));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("endeavours")
    void eachEndeavourCarriesBothCoresInItsCoilClass(String id, Supplier<Blueprint> hull, ComponentGrade grade) {
        var blocks = hull.get().blocks();
        assertEquals(GradedBlocks.variant(WarpDriveCoreTypes.TRANSWARP_CORE_BLOCK, grade),
                type(blocks, EndeavourHull.TRANSWARP_CORE_CELL), id);
        assertEquals(GradedBlocks.variant(WarpDriveCoreTypes.RIPTIDE_CORE_BLOCK, grade),
                type(blocks, EndeavourHull.RIPTIDE_CORE_CELL), id);
        assertEquals(GradedBlocks.variant(dev.voidcraft.domain.warp.WarpCoilTypes.COIL_BLOCK, grade),
                type(blocks, EndeavourHull.WARP_COILS.get(0)), id + ": the cores are her coils' class");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("endeavours")
    void coresTakeNoRoom(String id, Supplier<Blueprint> hull, ComponentGrade grade) {
        var ship = hull.get();
        assertEquals(2_388, ship.size(), id + ": each core is set in place of one plating cell");
        assertEquals(EndeavourHull.blueprint().blocks().keySet(), ship.blocks().keySet(), id);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("endeavours")
    void coresAreOnTheCoilNetwork(String id, Supplier<Blueprint> hull, ComponentGrade grade) {
        var blocks = hull.get().blocks();
        assertTrue(GradedBlocks.isVariantOf(type(blocks, EndeavourHull.TRANSWARP_CORE_CELL),
                WarpDriveCoreTypes.TRANSWARP_CORE_BLOCK, WarpDriveCoreTypes.GRADES), id);
        assertTrue(GradedBlocks.isVariantOf(type(blocks, EndeavourHull.RIPTIDE_CORE_CELL),
                WarpDriveCoreTypes.RIPTIDE_CORE_BLOCK, WarpDriveCoreTypes.GRADES), id);
        for (BlockCell coil : EndeavourHull.WARP_COILS) {
            Set<BlockCell> run = powerRun(blocks, coil);
            assertTrue(run.contains(EndeavourHull.TRANSWARP_CORE_CELL)
                    || !sameSide(coil, EndeavourHull.TRANSWARP_CORE_CELL), id + " " + coil);
            assertTrue(run.contains(EndeavourHull.RIPTIDE_CORE_CELL)
                    || !sameSide(coil, EndeavourHull.RIPTIDE_CORE_CELL), id + " " + coil);
        }
        assertTrue(powerRun(blocks, EndeavourHull.TRANSWARP_CORE_CELL).stream()
                .anyMatch(cell -> type(blocks, cell).path().startsWith("reactor_core")), id + " Transwarp core");
        assertTrue(powerRun(blocks, EndeavourHull.RIPTIDE_CORE_CELL).stream()
                .anyMatch(cell -> type(blocks, cell).path().startsWith("reactor_core")), id + " Riptide core");
    }

    private static boolean sameSide(BlockCell a, BlockCell b) {
        return Integer.signum(a.x()) == Integer.signum(b.x());
    }

    private static BlockTypeId type(Map<BlockCell, Blueprint.Placement> blocks, BlockCell cell) {
        var placed = blocks.get(cell);
        return placed == null ? new BlockTypeId("minecraft", "air") : placed.type();
    }

    /** The load at {@code start} and every conduit, breaker or load cell a face-walk through power blocks reaches. */
    private static Set<BlockCell> powerRun(Map<BlockCell, Blueprint.Placement> blocks, BlockCell start) {
        Set<BlockCell> seen = new HashSet<>();
        ArrayDeque<BlockCell> open = new ArrayDeque<>();
        open.add(start);
        seen.add(start);
        while (!open.isEmpty()) {
            BlockCell cell = open.poll();
            boolean conducts = cell.equals(start) || type(blocks, cell).path().startsWith("power_conduit")
                    || type(blocks, cell).path().startsWith("power_breaker");
            if (!conducts) {
                continue;
            }
            for (BlockCell next : List.of(cell.offset(1, 0, 0), cell.offset(-1, 0, 0), cell.offset(0, 1, 0),
                    cell.offset(0, -1, 0), cell.offset(0, 0, 1), cell.offset(0, 0, -1))) {
                if (blocks.containsKey(next) && seen.add(next)) {
                    open.add(next);
                }
            }
        }
        return seen;
    }
}
