package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.viewscreen.HullCameraFraming;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacingAxes;
import dev.voidcraft.model.viewscreen.ViewerSector;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class ResolutionGeometryTest {
    @Test
    void everyDesignCellMatchesTheHandoffBlueprint() throws Exception {
        var design = ResolutionHull.designBlueprint();
        assertEquals(3_809, design.size());
        // SHA-256 of the handoff CSV data rows, sorted with LF endings and excluding the header.
        String cells = design.blocks().entrySet().stream().map(entry -> {
            var cell = entry.getKey();
            var placement = entry.getValue();
            return cell.x() + "," + cell.y() + "," + cell.z() + "," + placement.type() + ","
                    + placement.facing().map(facing -> facing.name().toLowerCase(Locale.ROOT)).orElse("");
        }).sorted().collect(Collectors.joining("\n", "", "\n"));
        assertEquals("03625a7b6e516df64d4bf064ee14159cf4a212a4c4a162c9162454f8054a8f70",
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                        .digest(cells.getBytes(StandardCharsets.UTF_8))));
    }

    @Test
    void reservedCellsCanBeFilledWithoutChangingTheHullLayout() {
        for (var variant : ResolutionRefit.values()) {
            var blocks = variant.blueprint().blocks();
            for (var cell : ResolutionHull.WARP_CELLS) {
                if (cell.air()) {
                    assertFalse(blocks.containsKey(cell.cell()));
                } else {
                    assertEquals(ScenarioHulls.PLATING, blocks.get(cell.cell()).type());
                }
            }
            for (var cell : ResolutionHull.SENSOR_CELLS) {
                var installed = blocks.get(cell.cell()).type();
                assertTrue(installed.equals(ScenarioHulls.PLATING)
                        || OriginalHulls.catalog().find(installed).isPresent(), cell.toString());
            }
        }
    }

    @Test
    void camerasEngineExhaustsAndWeaponsHaveAnOpenLine() {
        var blocks = ResolutionHull.blueprint().blocks();
        for (var camera : ResolutionHull.CAMERAS) {
            assertTrue(HullCameraFraming.of(camera.cell(), ViewerSector.of(camera.facing()), blocks::containsKey)
                    .clean(), camera.toString());
        }
        for (var entry : blocks.entrySet()) {
            var placement = entry.getValue();
            if (!placement.type().path().matches("(main_engine|lift_engine|thruster|beam_mount|launcher_mount|"
                    + "nullstar|phaser_array|flak|pointdefense|tractor).*")) {
                continue;
            }
            var axis = BlockFacingAxes.shipLocalAxis(placement.facing().orElseThrow());
            var start = entry.getKey();
            for (int offset = 1; offset <= 40; offset++) {
                var cell = start.offset((int) axis.x() * offset, (int) axis.y() * offset, (int) axis.z() * offset);
                assertFalse(blocks.containsKey(cell), () -> start + " is blocked at " + cell);
            }
        }
    }

    @Test
    void crewCanEnterAndReachEveryRoomOnBothDecks() {
        var hull = ResolutionHull.blueprint();
        Set<BlockCell> doors = new HashSet<>();
        hull.blocks().forEach((cell, block) -> {
            if (block.type().equals(AtmosphereTypes.PRESSURE_DOOR)) {
                doors.add(cell);
            }
        });
        Set<BlockCell> accessible = walk(hull.blocks(), doors);
        for (var room : hull.rooms().entrySet()) {
            assertTrue(accessible.contains(room.getKey()), room.getValue());
        }
        assertFalse(walk(hull.blocks(), Set.of()).contains(ResolutionHull.BRIDGE_STANDING));
    }

    private static Set<BlockCell> walk(Map<BlockCell, Blueprint.Placement> blocks, Set<BlockCell> doors) {
        Set<BlockCell> visited = new HashSet<>();
        ArrayDeque<BlockCell> queue = new ArrayDeque<>();
        queue.add(ResolutionHull.OUTSIDE);
        visited.add(ResolutionHull.OUTSIDE);
        while (!queue.isEmpty()) {
            var current = queue.removeFirst();
            boolean onLadder = ladder(current, blocks) || ladder(current.offset(0, -1, 0), blocks);
            for (int[] offset : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                for (int dy = 1; dy >= -1; dy--) {
                    var next = current.offset(offset[0], dy, offset[1]);
                    if (canStand(next, blocks, doors) && (dy != 1 || !solid(current.offset(0, 2, 0), blocks, doors))
                            && (dy != -1 || !solid(next.offset(0, 2, 0), blocks, doors))) {
                        if (visited.add(next)) {
                            queue.add(next);
                        }
                        break;
                    }
                }
            }
            if (onLadder) {
                for (int dy : new int[] {-1, 1}) {
                    var next = current.offset(0, dy, 0);
                    if (canStand(next, blocks, doors) && visited.add(next)) {
                        queue.add(next);
                    }
                }
            }
        }
        return visited;
    }

    private static boolean canStand(BlockCell cell, Map<BlockCell, Blueprint.Placement> blocks, Set<BlockCell> doors) {
        return Math.abs(cell.x()) <= 16 && Math.abs(cell.z()) <= 30 && cell.y() >= 0 && cell.y() <= 12
                && !solid(cell, blocks, doors) && !solid(cell.offset(0, 1, 0), blocks, doors)
                && (solid(cell.offset(0, -1, 0), blocks, doors) || ladder(cell, blocks)
                    || ladder(cell.offset(0, -1, 0), blocks));
    }

    private static boolean solid(BlockCell cell, Map<BlockCell, Blueprint.Placement> blocks, Set<BlockCell> doors) {
        return cell.y() < 0 || blocks.containsKey(cell) && !doors.contains(cell) && !ladder(cell, blocks);
    }

    private static boolean ladder(BlockCell cell, Map<BlockCell, Blueprint.Placement> blocks) {
        var placement = blocks.get(cell);
        return placement != null && placement.type().toString().equals("minecraft:ladder");
    }
}
