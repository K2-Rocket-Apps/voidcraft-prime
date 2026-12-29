package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.sensor.WarpScannerTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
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
 * ADR-0186 B6: every Endeavour and every Resolution carries one warp scanner in her sensors' class, in a cell that
 * was already hers (a nose plating cell on an Endeavour, the reserved bow cell on a Resolution), on a power run that
 * reaches her plant. No hull part grows or moves to make room for it.
 */
class WarpScannerFittingTest {

    static Stream<Arguments> ships() {
        return Stream.of(
                // The logic plan's B12: Endeavour's coils are light, but her sensors are standard.
                Arguments.of("endeavour", (Supplier<Blueprint>) EndeavourHull::blueprint, ComponentGrade.STANDARD,
                        EndeavourHull.WARP_SCANNER_CELL),
                Arguments.of("endeavour2", (Supplier<Blueprint>) EndeavourTwoHull::blueprint, ComponentGrade.CAPITAL,
                        EndeavourHull.WARP_SCANNER_CELL),
                Arguments.of("endeavour3", (Supplier<Blueprint>) EndeavourThreeHull::blueprint,
                        ComponentGrade.STANDARD, EndeavourHull.WARP_SCANNER_CELL),
                Arguments.of("endeavour4", (Supplier<Blueprint>) EndeavourFourHull::blueprint,
                        ComponentGrade.SUPERCAPITAL, EndeavourHull.WARP_SCANNER_CELL),
                Arguments.of("endeavour5", (Supplier<Blueprint>) EndeavourFiveHull::blueprint,
                        ComponentGrade.STRATEGIC, EndeavourHull.WARP_SCANNER_CELL),
                Arguments.of("resolution", (Supplier<Blueprint>) ResolutionRefit.ONE::blueprint,
                        ComponentGrade.STANDARD, ResolutionHull.WARP_SCANNER_CELL),
                Arguments.of("resolution2", (Supplier<Blueprint>) ResolutionRefit.TWO::blueprint,
                        ComponentGrade.CAPITAL, ResolutionHull.WARP_SCANNER_CELL),
                Arguments.of("resolution3", (Supplier<Blueprint>) ResolutionRefit.THREE::blueprint,
                        ComponentGrade.STANDARD, ResolutionHull.WARP_SCANNER_CELL),
                Arguments.of("resolution4", (Supplier<Blueprint>) ResolutionRefit.FOUR::blueprint,
                        ComponentGrade.SUPERCAPITAL, ResolutionHull.WARP_SCANNER_CELL),
                Arguments.of("resolution5", (Supplier<Blueprint>) ResolutionRefit.FIVE::blueprint,
                        ComponentGrade.STRATEGIC, ResolutionHull.WARP_SCANNER_CELL));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("ships")
    void eachShipCarriesAScannerInItsSensorClass(String id, Supplier<Blueprint> hull, ComponentGrade grade,
            BlockCell cell) {
        var blocks = hull.get().blocks();
        assertEquals(GradedBlocks.variant(WarpScannerTypes.WARP_SCANNER_BLOCK, grade), type(blocks, cell), id);
        long scanners = blocks.values().stream().filter(placed -> GradedBlocks.isVariantOf(placed.type(),
                WarpScannerTypes.WARP_SCANNER_BLOCK, WarpScannerTypes.GRADES)).count();
        assertEquals(1, scanners, id + " carries one scanner");
        assertEquals(BlockFacing.SOUTH, blocks.get(cell).facing().orElseThrow(),
                id + ": it looks out over her bow");
    }

    /**
     * The scanner takes a cell she already had: on an Endeavour a nose plating cell open to space above it, so her
     * shape and every room's air are as they were; on a Resolution the bow cell her design kept for it.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("ships")
    void noInteriorAirChanged(String id, Supplier<Blueprint> hull, ComponentGrade grade, BlockCell cell) {
        var ship = hull.get();
        if (id.startsWith("endeavour")) {
            assertEquals(2_388, ship.size(), id + ": the scanner is set in place of one plating cell");
            assertEquals(EndeavourHull.blueprint().blocks().keySet(), ship.blocks().keySet(), id);
        } else {
            assertEquals(ResolutionHull.designBlueprint().blocks().keySet(), ship.blocks().keySet(),
                    id + ": the reserved cell is filled and nothing else moves");
        }
        assertTrue(outside(ship.blocks()).contains(cell.offset(0, 1, 0)), id + ": open to space above it");
        assertFalse(ship.rooms().containsKey(cell), id + ": no room is named at it");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("ships")
    void theScannerIsOnHerPlant(String id, Supplier<Blueprint> hull, ComponentGrade grade, BlockCell cell) {
        var blocks = hull.get().blocks();
        assertTrue(powerRun(blocks, cell).stream().anyMatch(each -> type(blocks, each).path()
                .startsWith("reactor_core")), id + ": a conduit run from the scanner reaches a reactor core");
    }

    /** Every air cell a face-walk from beyond her bounds reaches: space, not a room or a void inside her. */
    private static Set<BlockCell> outside(Map<BlockCell, Blueprint.Placement> blocks) {
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (BlockCell cell : blocks.keySet()) {
            minX = Math.min(minX, cell.x() - 1);
            minY = Math.min(minY, cell.y() - 1);
            minZ = Math.min(minZ, cell.z() - 1);
            maxX = Math.max(maxX, cell.x() + 1);
            maxY = Math.max(maxY, cell.y() + 1);
            maxZ = Math.max(maxZ, cell.z() + 1);
        }
        Set<BlockCell> seen = new HashSet<>();
        ArrayDeque<BlockCell> open = new ArrayDeque<>();
        BlockCell corner = new BlockCell(minX, minY, minZ);
        open.add(corner);
        seen.add(corner);
        while (!open.isEmpty()) {
            BlockCell cell = open.poll();
            for (BlockCell next : List.of(cell.offset(1, 0, 0), cell.offset(-1, 0, 0), cell.offset(0, 1, 0),
                    cell.offset(0, -1, 0), cell.offset(0, 0, 1), cell.offset(0, 0, -1))) {
                if (next.x() < minX || next.y() < minY || next.z() < minZ || next.x() > maxX || next.y() > maxY
                        || next.z() > maxZ || blocks.containsKey(next) || !seen.add(next)) {
                    continue;
                }
                open.add(next);
            }
        }
        return seen;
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
