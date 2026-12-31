package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.viewscreen.HullCameraFraming;
import dev.voidcraft.domain.warp.WarpCoilTypes;
import dev.voidcraft.domain.warp.WarpDriveCoreTypes;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockFacingAxes;
import dev.voidcraft.model.viewscreen.ViewerSector;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ResolutionGeometryTest {
    @Test
    void everyDesignCellMatchesTheHandoffBlueprint() throws Exception {
        var design = ResolutionHull.designBlueprint();
        assertEquals(3_809, design.size());
        // SHA-256 of the handoff CSV data rows, sorted with LF endings and excluding the header. The handoff named
        // the Riptide core by its working name, mix_core_capital (ADR-0185 renames it), so it is hashed as that.
        String cells = design.blocks().entrySet().stream().map(entry -> {
            var cell = entry.getKey();
            var placement = entry.getValue();
            String type = placement.type().equals(ResolutionHull.RIPTIDE_CORE) ? "voidcraft:mix_core_capital"
                    : placement.type().toString();
            return cell.x() + "," + cell.y() + "," + cell.z() + "," + type + ","
                    + placement.facing().map(facing -> facing.name().toLowerCase(Locale.ROOT)).orElse("");
        }).sorted().collect(Collectors.joining("\n", "", "\n"));
        assertEquals("03625a7b6e516df64d4bf064ee14159cf4a212a4c4a162c9162454f8054a8f70",
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                        .digest(cells.getBytes(StandardCharsets.UTF_8))));
    }

    /** A reserved cell holds its planned block, in the version's class, once registered; else its placeholder. */
    @Test
    void reservedCellsCanBeFilledWithoutChangingTheHullLayout() {
        var catalog = OriginalHulls.catalog();
        var design = ResolutionHull.designBlueprint().blocks();
        for (var variant : ResolutionRefit.values()) {
            var blocks = variant.blueprint().blocks();
            for (var reserved : ResolutionHull.reservedCells()) {
                var cell = reserved.cell();
                assertEquals(reserved.planned(), design.get(cell).type(), "the design plans " + reserved);
                if (catalog.find(reserved.planned()).isPresent()) {
                    assertEquals(ResolutionRefitCoverageTest.expected(variant, reserved.planned()),
                            blocks.get(cell).type(), variant + " " + reserved);
                } else if (reserved.air()) {
                    assertFalse(blocks.containsKey(cell), variant + " " + reserved);
                } else {
                    assertEquals(ScenarioHulls.PLATING, blocks.get(cell).type(), variant + " " + reserved);
                }
            }
        }
    }

    /**
     * ADR-0185: both reserved core cells hold the registered cores in every Resolution, in the class of her coils, and
     * with the tie breaker open each core still reaches a warp coil through its own grid's conductors.
     */
    @ParameterizedTest
    @EnumSource(ResolutionRefit.class)
    void everyResolutionCarriesBothDriveCoresInHerCoilsClassOnTheirGrid(ResolutionRefit refit) {
        var hull = refit.blueprint();
        var nodes = ShipPowerHardwareTest.nodes(hull);
        Set<BlockCell> coils = new HashSet<>();
        Set<dev.voidcraft.model.component.ComponentGrade> coilGrades = new HashSet<>();
        hull.blocks().forEach((cell, placement) -> {
            for (var grade : WarpCoilTypes.GRADES) {
                if (GradedBlocks.variant(WarpCoilTypes.COIL_BLOCK, grade).equals(placement.type())) {
                    coils.add(cell);
                    coilGrades.add(grade);
                }
            }
        });
        assertEquals(1, coilGrades.size(), refit + ": her coils are of one class " + coilGrades);
        var grade = coilGrades.iterator().next();
        var expected = Map.of(
                ResolutionHull.TRANSWARP_CELL, GradedBlocks.variant(WarpDriveCoreTypes.TRANSWARP_CORE_BLOCK, grade),
                ResolutionHull.RIPTIDE_CELL, GradedBlocks.variant(WarpDriveCoreTypes.RIPTIDE_CORE_BLOCK, grade));
        expected.forEach((cell, block) -> {
            assertEquals(block, hull.blocks().get(cell).type(), refit + " " + cell);
            var grid = java.util.stream.Stream.of(cell.offset(1, 0, 0), cell.offset(-1, 0, 0), cell.offset(0, 1, 0),
                    cell.offset(0, -1, 0), cell.offset(0, 0, 1), cell.offset(0, 0, -1))
                    .filter(nodes::containsKey)
                    .flatMap(n -> ShipPowerHardwareTest.reachable(nodes, n, ResolutionHull.BREAKER).stream())
                    .collect(Collectors.toSet());
            // A coil is a load, not a node of the graph: it is fed by a node it touches.
            assertTrue(grid.stream().anyMatch(node -> java.util.stream.Stream.of(node.offset(1, 0, 0),
                    node.offset(-1, 0, 0), node.offset(0, 1, 0), node.offset(0, -1, 0), node.offset(0, 0, 1),
                    node.offset(0, 0, -1)).anyMatch(coils::contains)),
                    refit + " " + block + " reaches no warp coil with the tie open");
        });
    }

    @ParameterizedTest
    @EnumSource(ResolutionRefit.class)
    void camerasEngineExhaustsAndWeaponsHaveAnOpenLine(ResolutionRefit refit) {
        var blocks = refit.blueprint().blocks();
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

    @ParameterizedTest
    @EnumSource(ResolutionRefit.class)
    void crewCanEnterAndReachEveryRoomOnBothDecks(ResolutionRefit refit) {
        var hull = refit.blueprint();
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

    /** Air no path joins to the space round her: the box Check.java floods, from its far corner. */
    static Set<BlockCell> outside(Map<BlockCell, Blueprint.Placement> blocks) {
        Set<BlockCell> out = new HashSet<>();
        ArrayDeque<BlockCell> queue = new ArrayDeque<>();
        BlockCell corner = new BlockCell(-18, 18, -31);
        out.add(corner);
        queue.add(corner);
        int[][] faces = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        while (!queue.isEmpty()) {
            BlockCell at = queue.poll();
            for (int[] d : faces) {
                BlockCell next = at.offset(d[0], d[1], d[2]);
                if (Math.abs(next.x()) > 18 || next.y() < -2 || next.y() > 18 || Math.abs(next.z()) > 31
                        || blocks.containsKey(next) || !out.add(next)) {
                    continue;
                }
                queue.add(next);
            }
        }
        return out;
    }

    @Test
    void bothDecksHoldSealedAirAndEveryRoomMarkIsInIt() {
        for (var refit : ResolutionRefit.values()) {
            var hull = refit.blueprint();
            var blocks = hull.blocks();
            var out = outside(blocks);
            int lower = 0;
            int main = 0;
            for (int x = -13; x <= 13; x++) {
                for (int y = 1; y <= 9; y++) {
                    for (int z = -26; z <= 26; z++) {
                        var cell = new BlockCell(x, y, z);
                        if (!blocks.containsKey(cell) && !out.contains(cell)) {
                            if (y <= 4) {
                                lower++;
                            } else {
                                main++;
                            }
                        }
                    }
                }
            }
            System.out.printf("RESOLUTIONAIR %s lower %d main %d%n", refit, lower, main);
            assertTrue(lower > 0 && main > 0, refit + ": both decks are sealed");
            for (var room : hull.rooms().entrySet()) {
                assertFalse(blocks.containsKey(room.getKey()), refit + " room mark in a block: " + room);
                assertFalse(out.contains(room.getKey()), refit + " room mark open to space: " + room);
            }
        }
    }

    @ParameterizedTest
    @EnumSource(ResolutionRefit.class)
    void everyConsoleHasSomewhereToStand(ResolutionRefit refit) {
        var hull = refit.blueprint();
        Set<BlockCell> doors = new HashSet<>();
        hull.blocks().forEach((cell, block) -> {
            if (block.type().equals(AtmosphereTypes.PRESSURE_DOOR)) {
                doors.add(cell);
            }
        });
        Set<BlockCell> reach = walk(hull.blocks(), doors);
        int consoles = 0;
        for (var entry : hull.blocks().entrySet()) {
            var placement = entry.getValue();
            String path = placement.type().path();
            if (!path.matches(".*(console|station|viewport)") || path.equals("viewport_panel")
                    || placement.facing().isEmpty()) {
                continue;
            }
            consoles++;
            var axis = BlockFacingAxes.shipLocalAxis(placement.facing().get());
            var front = entry.getKey().offset((int) axis.x(), 0, (int) axis.z());
            assertTrue(reach.contains(front), () -> "no one can stand at " + path + " " + entry.getKey());
        }
        assertTrue(consoles >= 3, "her consoles are checked");
    }

    /**
     * With the tie open, every fitting the conduits feed touches one grid, never two, and every fitting that needs
     * a conduit has one. Pads, emitters, controllers, magazines, crew posts, stations, consoles, bay leaves and the
     * starboard doors at x 3 are fed or placed another way, as Check.java has them.
     */
    @Test
    void everyFittingIsOnOneGridWithTheTieOpen() {
        var catalog = OriginalHulls.catalog();
        var plannedPaths = ResolutionHull.reservedCells().stream().map(r -> r.planned().path())
                .collect(Collectors.toSet());
        for (var refit : ResolutionRefit.values()) {
            var blocks = refit.blueprint().blocks();
            Map<BlockCell, Integer> grid = new HashMap<>();
            int grids = 0;
            for (BlockCell start : blocks.keySet()) {
                if (!powerNode(blocks, start) || grid.containsKey(start)) {
                    continue;
                }
                grids++;
                ArrayDeque<BlockCell> queue = new ArrayDeque<>(List.of(start));
                grid.put(start, grids);
                while (!queue.isEmpty()) {
                    BlockCell at = queue.poll();
                    for (BlockCell next : faces(at)) {
                        if (powerNode(blocks, next) && grid.putIfAbsent(next, grids) == null) {
                            queue.add(next);
                        }
                    }
                }
            }
            assertEquals(2, grids, refit + ": the open tie leaves two grids");
            List<String> wrong = new ArrayList<>();
            for (var entry : blocks.entrySet()) {
                BlockCell cell = entry.getKey();
                var type = entry.getValue().type();
                if (powerNode(blocks, cell) || type.path().contains("breaker")) {
                    continue;
                }
                boolean planned = plannedPaths.contains(type.path());
                var found = catalog.find(type).flatMap(e -> e.rule().discover(
                        new BlockSample(cell, type, true, entry.getValue().facing())));
                if (found.isEmpty() && !planned) {
                    continue;
                }
                String what = planned ? "planned " + type.path() : found.get().typeId().path();
                Set<Integer> touching = new HashSet<>();
                for (BlockCell next : faces(cell)) {
                    if (conduit(blocks, next)) {
                        touching.add(grid.get(next));
                    }
                }
                boolean fedElsewhere = what.matches(".*(pad|emitter|controller|magazine|crew|station|console).*")
                        || what.contains("bay_leaf") || what.contains("/door") && cell.x() == 3;
                if (touching.isEmpty() && !fedElsewhere) {
                    wrong.add("unfed " + what + " " + cell);
                }
                if (touching.size() > 1) {
                    wrong.add("on two grids " + what + " " + cell);
                }
            }
            assertTrue(wrong.isEmpty(), refit + ": " + wrong);
        }
    }

    /**
     * Each version's design is the one design with its engines moved: the same blocks, only engine cells changed, and
     * from outside only the moved engines' own cells look different. 1 to 3 are the design itself.
     */
    @ParameterizedTest
    @EnumSource(ResolutionRefit.class)
    void eachVersionOnlyMovesItsEngines(ResolutionRefit refit) {
        var design = ResolutionHull.designBlueprint().blocks();
        var moved = refit.design().blocks();
        assertEquals(design.keySet(), moved.keySet(), refit + ": no cell is filled or emptied");
        assertEquals(counts(design), counts(moved), refit + ": the same blocks");
        Set<BlockCell> changed = new HashSet<>();
        design.forEach((cell, placement) -> {
            if (!placement.equals(moved.get(cell))) {
                changed.add(cell);
            }
        });
        if (refit.ordinal() <= ResolutionRefit.THREE.ordinal()) {
            assertTrue(changed.isEmpty(), refit + " is the design: " + changed);
            return;
        }
        Set<BlockCell> engines = new HashSet<>();
        engines.addAll(ResolutionRefit.liftCells(ResolutionHull.LIFT));
        engines.addAll(ResolutionRefit.dorsalCells(ResolutionHull.DORSAL));
        var lift = refit == ResolutionRefit.FOUR ? ResolutionRefit.LIFT_FOUR : ResolutionRefit.LIFT_FIVE;
        var dorsal = refit == ResolutionRefit.FOUR ? ResolutionRefit.DORSAL_FOUR : ResolutionRefit.DORSAL_FIVE;
        engines.addAll(ResolutionRefit.liftCells(lift));
        engines.addAll(ResolutionRefit.dorsalCells(dorsal));
        assertFalse(changed.isEmpty(), refit + " moves its engines");
        assertTrue(engines.containsAll(changed), refit + ": only engine cells change " + changed);
        for (var cell : changed) {
            String before = design.get(cell).type().path();
            String after = moved.get(cell).type().path();
            assertTrue(before.startsWith("lift_engine") || before.startsWith("main_engine")
                    || after.startsWith("lift_engine") || after.startsWith("main_engine"), cell + " " + before);
        }
        // Seen from outside: the moved dorsal engines on her back, and the lift nozzles under her keel.
        var out = outside(design);
        int[][] faces = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (var cell : changed) {
            boolean seen = false;
            for (int[] d : faces) {
                seen |= out.contains(cell.offset(d[0], d[1], d[2]));
            }
            String after = moved.get(cell).type().path();
            System.out.printf("RESOLUTIONMOVE %s %s %s -> %s seen=%s%n", refit, cell, design.get(cell).type().path(),
                    after, seen);
        }
    }

    private static Map<String, Integer> counts(Map<BlockCell, Blueprint.Placement> blocks) {
        Map<String, Integer> counts = new HashMap<>();
        blocks.values().forEach(p -> counts.merge(p.toString(), 1, Integer::sum));
        return counts;
    }

    /** Her lift and her dorsal engines push through her centre of mass, within a quarter block, as she is built. */
    @Test
    void liftAndDorsalThrustAreCentredOnHerMass() throws Exception {
        Map<String, Double> mass = new HashMap<>();
        try (var in = ResolutionGeometryTest.class.getResourceAsStream(
                "/data/valkyrienskies/vs_mass/voidcraft_five_class.json")) {
            var matcher = java.util.regex.Pattern.compile("\"block\":\\s*\"([^\"]+)\",\\s*\"mass\":\\s*([0-9.]+)")
                    .matcher(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            while (matcher.find()) {
                mass.put(matcher.group(1), Double.parseDouble(matcher.group(2)));
            }
        }
        assertFalse(mass.isEmpty());
        List<String> off = new ArrayList<>();
        for (var refit : ResolutionRefit.values()) {
            var blocks = refit.blueprint().blocks();
            double total = 0;
            double z = 0;
            double lift = 0;
            int lifts = 0;
            double dorsal = 0;
            int dorsals = 0;
            for (var entry : blocks.entrySet()) {
                var placement = entry.getValue();
                double w = mass.getOrDefault(placement.type().toString(), 2_499_300.0 / 2368);
                total += w;
                z += w * entry.getKey().z();
                String path = placement.type().path();
                if (path.startsWith("lift_engine")) {
                    lift += entry.getKey().z();
                    lifts++;
                }
                if (path.startsWith("main_engine") && placement.facing().orElse(null) == BlockFacing.UP) {
                    dorsal += entry.getKey().z();
                    dorsals++;
                }
            }
            double centre = z / total;
            System.out.printf("RESOLUTIONMASS %s centre z %.2f lift z %.2f dorsal z %.2f%n", refit, centre,
                    lift / lifts, dorsal / dorsals);
            assertTrue(lifts > 0 && dorsals > 0);
            if (Math.abs(centre - lift / lifts) > 0.25) {
                // What pulls her centre off her lift line: each type's moment about it, largest first.
                double line = lift / lifts;
                Map<String, Double> moment = new HashMap<>();
                blocks.forEach((cell, placement) -> moment.merge(placement.type().path(), mass.getOrDefault(
                        placement.type().toString(), 2_499_300.0 / 2368) * (cell.z() - line), Double::sum));
                moment.entrySet().stream().sorted((p, q) -> Double.compare(Math.abs(q.getValue()),
                        Math.abs(p.getValue()))).limit(6).forEach(e -> System.out.printf(
                        "RESOLUTIONMOMENT %s %s %.0f t m%n", refit, e.getKey(), e.getValue() / 1000));
                off.add(String.format("%s lift %.2f from centre %.2f", refit, lift / lifts, centre));
            }
            if (Math.abs(centre - dorsal / dorsals) > 0.25) {
                off.add(String.format("%s dorsal %.2f from centre %.2f", refit, dorsal / dorsals, centre));
            }
        }
        assertTrue(off.isEmpty(), "off her centre of mass: " + off);
    }

    private static boolean conduit(Map<BlockCell, Blueprint.Placement> blocks, BlockCell cell) {
        var placement = blocks.get(cell);
        return placement != null && placement.type().path().startsWith("power_conduit");
    }

    private static boolean powerNode(Map<BlockCell, Blueprint.Placement> blocks, BlockCell cell) {
        var placement = blocks.get(cell);
        if (placement == null) {
            return false;
        }
        String path = placement.type().path();
        return path.startsWith("power_conduit") || path.startsWith("reactor_core") || path.startsWith("power_storage");
    }

    private static List<BlockCell> faces(BlockCell cell) {
        return List.of(cell.offset(1, 0, 0), cell.offset(-1, 0, 0), cell.offset(0, 1, 0), cell.offset(0, -1, 0),
                cell.offset(0, 0, 1), cell.offset(0, 0, -1));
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
