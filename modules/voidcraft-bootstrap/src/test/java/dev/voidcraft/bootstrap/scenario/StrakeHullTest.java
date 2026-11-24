package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Pins the USS Strake's size, STANDARD-class fit, viewscreen sightline, sealed interior and, above
 * all, that every attached load in the final blueprint has a face-adjacent power node on the
 * generating network (ADR-0016) and that nothing a later pass wrote has overwritten equipment.
 */
class StrakeHullTest {

    /**
     * Committed block count of {@link StrakeHull#blueprint()}. Updated when the hull changes: 10,782 until the Lumen
     * computer fit-out added her computer core and Computer Station (ADR-0136).
     */
    static final int BLOCKS = 10_729;

    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    private static final Set<BlockTypeId> POWER_NODES = Set.of(
            PowerTypes.CONDUIT_BLOCK,
            PowerTypes.REACTOR_CORE_BLOCK,
            PowerTypes.GENERATOR_BLOCK,
            PowerTypes.STORAGE_BLOCK,
            PowerTypes.BREAKER_BLOCK,
            PowerTypes.CONSUMER_BLOCK);

    private static final Blueprint HULL = StrakeHull.blueprint();

    /** Every attached load, by name. */
    private static Map<String, BlockCell> loads() {
        Map<String, BlockCell> loads = new LinkedHashMap<>();
        loads.put("beam", StrakeHull.BEAM);
        loads.put("launcher", StrakeHull.LAUNCHER);
        for (int i = 0; i < StrakeHull.MAGAZINES.size(); i++) {
            loads.put("magazine_" + i, StrakeHull.MAGAZINES.get(i));
        }
        loads.put("port_phaser", StrakeHull.PORT_PHASER);
        loads.put("starboard_phaser", StrakeHull.STARBOARD_PHASER);
        loads.put("aft_phaser", StrakeHull.AFT_PHASER);
        loads.put("point_defense", StrakeHull.POINT_DEFENSE);
        loads.put("tractor", StrakeHull.TRACTOR);
        loads.put("survey", StrakeHull.SURVEY_ARRAY);
        loads.put("search", StrakeHull.SEARCH_ARRAY);
        loads.put("forward_emitter", StrakeHull.FORWARD_EMITTER);
        loads.put("aft_emitter", StrakeHull.AFT_EMITTER);
        loads.put("port_emitter", StrakeHull.PORT_EMITTER);
        loads.put("starboard_emitter", StrakeHull.STARBOARD_EMITTER);
        loads.put("dorsal_emitter", StrakeHull.DORSAL_EMITTER);
        loads.put("ventral_emitter", StrakeHull.VENTRAL_EMITTER);
        loads.put("airlock", StrakeHull.AIRLOCK_CONTROLLER);
        indexed(loads, "outer_door", StrakeHull.OUTER_DOOR);
        indexed(loads, "inner_door", StrakeHull.INNER_DOOR);
        indexed(loads, "life_support", StrakeHull.LIFE_SUPPORT);
        indexed(loads, "gravity", StrakeHull.GRAVITY_GENERATORS);
        loads.put("computer_core", StrakeHull.COMPUTER_CORE);
        indexed(loads, "main", StrakeHull.MAIN_ENGINES);
        indexed(loads, "retro", StrakeHull.RETRO_ENGINES);
        indexed(loads, "dorsal", StrakeHull.DORSAL_ENGINES);
        indexed(loads, "lift", StrakeHull.LIFT_ENGINES);
        indexed(loads, "maneuver", StrakeHull.MANEUVERING);
        for (int i = 0; i < StrakeHull.CAMERAS.size(); i++) {
            loads.put("camera_" + i, StrakeHull.CAMERAS.get(i).cell());
        }
        indexed(loads, "reactor", StrakeHull.WARP_CORE);
        indexed(loads, "storage", StrakeHull.STORAGE);
        loads.put("breaker", StrakeHull.BREAKER);
        return loads;
    }

    private static void indexed(Map<String, BlockCell> into, String name, List<BlockCell> cells) {
        for (int i = 0; i < cells.size(); i++) {
            into.put(name + "_" + i, cells.get(i));
        }
    }

    @Test
    void sheIsAboutTenThousandBlocksWithStandardPhasersAndTractor() {
        assertEquals(BLOCKS, HULL.size(), "Strake block count drifted; update docs/uss-strake.md with it");
        assertTrue(BLOCKS >= 9_000 && BLOCKS <= 11_000);

        Map<BlockCell, Blueprint.Placement> blocks = HULL.blocks();
        assertEquals(WeaponTypes.PHASER_ARRAY_BLOCK, blocks.get(StrakeHull.PORT_PHASER).type());
        assertEquals(WeaponTypes.PHASER_ARRAY_BLOCK, blocks.get(StrakeHull.STARBOARD_PHASER).type());
        assertEquals(WeaponTypes.PHASER_ARRAY_BLOCK, blocks.get(StrakeHull.AFT_PHASER).type());
        assertEquals(TractorTypes.EMITTER_BLOCK, blocks.get(StrakeHull.TRACTOR).type());
        assertEquals(AtmosphereTypes.AIRLOCK_CONTROLLER_BLOCK, blocks.get(StrakeHull.AIRLOCK_CONTROLLER).type());
        assertFalse(blocks.values().stream().anyMatch(p -> p.type().path().endsWith("_capital")
                        || p.type().path().startsWith("capital_")),
                "Strake must not carry capital-class blocks");
        assertFalse(blocks.values().stream()
                        .anyMatch(p -> p.type().path().endsWith("_light") && !p.type().path().equals("light_strip")
                                && !p.type().path().equals("hull_marking_light")),
                "Strake combat fit is STANDARD, not light");
    }

    @Test
    void hullIsNotABoxAndFitsHerArena() {
        int minX = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxY = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (BlockCell cell : HULL.blocks().keySet()) {
            minX = Math.min(minX, cell.x());
            maxX = Math.max(maxX, cell.x());
            minY = Math.min(minY, cell.y());
            maxY = Math.max(maxY, cell.y());
            minZ = Math.min(minZ, cell.z());
            maxZ = Math.max(maxZ, cell.z());
        }
        // The spawn arena is x +-24, z -56..56, 28 high (ShipSpawnService), the pad x +-24, z -52..56.
        assertTrue(minX >= -24 && maxX <= 24, "beam " + minX + ".." + maxX);
        assertTrue(minZ >= -52 && maxZ <= 56, "length " + minZ + ".." + maxZ);
        assertTrue(minY >= 0 && maxY <= 24, "height " + minY + ".." + maxY);
        long solid = HULL.blocks().size();
        long box = (long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
        assertTrue(solid * 100 / box < 25,
                "she must be a shaped hull, not a filled box: " + solid + " of " + box + " cells");
        // The bow is a needle: the last four rows of her are never wider than seven cells.
        for (int z = StrakeHull.BOW - 3; z <= StrakeHull.BOW; z++) {
            for (BlockCell cell : HULL.blocks().keySet()) {
                if (cell.z() == z) {
                    assertTrue(Math.abs(cell.x()) <= 3, "bow is not a spear at " + cell);
                }
            }
        }
    }

    @Test
    void everyExteriorMountLooksOutIntoOpenSpace() {
        Map<BlockCell, Blueprint.Placement> blocks = HULL.blocks();
        Set<String> outward = Set.of("main_engine", "lift_engine", "thruster", "phaser_array", "beam_mount",
                "launcher_mount", "tractor_emitter", "hull_camera", "pointdefense_mount", "search_array",
                "survey_array");
        List<String> buried = new ArrayList<>();
        for (Map.Entry<BlockCell, Blueprint.Placement> entry : blocks.entrySet()) {
            Blueprint.Placement placed = entry.getValue();
            if (!outward.contains(placed.type().path()) || placed.facing().isEmpty()) {
                continue;
            }
            dev.voidcraft.model.space.BlockFacing facing = placed.facing().get();
            BlockCell cell = entry.getKey();
            // A nozzle faces out of the hull: a thruster's facing is its nozzle, a weapon's its muzzle.
            BlockCell ahead = new BlockCell(
                    cell.x() + facing.stepX(), cell.y() + facing.stepY(), cell.z() + facing.stepZ());
            if (blocks.containsKey(ahead)) {
                buried.add(placed.type().path() + "@" + cell + " facing " + facing
                        + " into " + blocks.get(ahead).type());
            }
            if (Set.of("phaser_array", "beam_mount", "launcher_mount").contains(placed.type().path())) {
                for (int metres = 2; metres <= 128; metres++) {
                    BlockCell ray = new BlockCell(cell.x() + facing.stepX() * metres,
                            cell.y() + facing.stepY() * metres, cell.z() + facing.stepZ() * metres);
                    if (blocks.containsKey(ray)) {
                        buried.add(placed.type().path() + "@" + cell + " hits own hull at " + ray);
                        break;
                    }
                }
            }
        }
        assertTrue(buried.isEmpty(),
                "mounts whose nozzle, muzzle or lens is a wall:\n  " + String.join("\n  ", buried));
    }

    @Test
    void mainViewscreenSurvivesEveryPlacementPassAndSitsOnTheCommandSightline() {
        Map<BlockCell, Blueprint.Placement> blocks = HULL.blocks();
        int screenCells = 0;
        for (int x = -StrakeHull.SCREEN_HALF_WIDTH; x <= StrakeHull.SCREEN_HALF_WIDTH; x++) {
            for (int y = StrakeHull.SCREEN_LOW; y <= StrakeHull.SCREEN_HIGH; y++) {
                BlockCell cell = new BlockCell(x, y, StrakeHull.SCREEN_Z);
                assertEquals(StrakeHull.VIEWSCREEN, blocks.get(cell).type(), "viewscreen punched through at " + cell);
                screenCells++;
            }
        }
        assertEquals(28, screenCells, "a seven-by-four main viewscreen");
        Set<BlockCell> stations = Set.of(
                StrakeHull.HELM, StrakeHull.TACTICAL, StrakeHull.CAPTAIN,
                StrakeHull.OPERATIONS, StrakeHull.VIEWER, StrakeHull.SCIENCE,
                StrakeHull.DAMAGE_CONTROL, StrakeHull.ENGINEERING, StrakeHull.BRIDGE_VIEWPORT);
        // Open air from the bridge to the screen: only consoles may stand in the corridor, and only at
        // deck height; nothing at eye height (y = 3 and above) is allowed.
        for (int z = StrakeHull.BRIDGE_BULKHEAD + 1; z < StrakeHull.SCREEN_Z; z++) {
            for (int x = -StrakeHull.SCREEN_HALF_WIDTH; x <= StrakeHull.SCREEN_HALF_WIDTH; x++) {
                for (int y = 3; y <= StrakeHull.SCREEN_HIGH; y++) {
                    BlockCell eye = new BlockCell(x, y, z);
                    assertFalse(blocks.containsKey(eye), "command sightline blocked at " + eye);
                }
                BlockCell deck = new BlockCell(x, 2, z);
                if (blocks.containsKey(deck)) {
                    assertTrue(stations.contains(deck), "unexpected block on the command deck at " + deck);
                }
            }
        }
    }

    @Test
    void everyEquipmentCellHoldsItsBlockInTheFinalBlueprint() {
        Map<BlockCell, Blueprint.Placement> blocks = HULL.blocks();
        Map<String, BlockCell> cells = loads();
        cells.put("helm", StrakeHull.HELM);
        cells.put("tactical", StrakeHull.TACTICAL);
        cells.put("engineering_aft", StrakeHull.ENGINEERING_AFT);
        List<String> missing = new ArrayList<>();
        for (Map.Entry<String, BlockCell> entry : cells.entrySet()) {
            if (!blocks.containsKey(entry.getValue())) {
                missing.add(entry.getKey() + "@" + entry.getValue());
            }
        }
        assertTrue(missing.isEmpty(), "equipment cells that are air:\n  " + String.join("\n  ", missing));
        assertEquals(WeaponTypes.BEAM_MOUNT_BLOCK, blocks.get(StrakeHull.BEAM).type());
        assertEquals(LauncherTypes.LAUNCHER_MOUNT_BLOCK, blocks.get(StrakeHull.LAUNCHER).type());
        assertEquals(PointDefenseTypes.MOUNT_BLOCK, blocks.get(StrakeHull.POINT_DEFENSE).type());
        assertEquals(SensorTypes.SURVEY_ARRAY_BLOCK, blocks.get(StrakeHull.SURVEY_ARRAY).type());
        assertEquals(SensorTypes.SEARCH_ARRAY_BLOCK, blocks.get(StrakeHull.SEARCH_ARRAY).type());
        assertEquals(ShieldEmitterTypes.EMITTER_BLOCK, blocks.get(StrakeHull.FORWARD_EMITTER).type());
        assertEquals(ShieldEmitterTypes.EMITTER_BLOCK, blocks.get(StrakeHull.PORT_EMITTER).type());
        assertEquals(StrakeHull.HULL_CAMERA, blocks.get(StrakeHull.CAMERAS.get(0).cell()).type());
        assertEquals(ThrusterTypes.MAIN_ENGINE_BLOCK, blocks.get(StrakeHull.MAIN_ENGINES.get(0)).type());
        assertEquals(ThrusterTypes.LIFT_ENGINE_BLOCK, blocks.get(StrakeHull.LIFT_ENGINES.get(0)).type());
        assertEquals(GravityGeneratorTypes.GENERATOR_BLOCK, blocks.get(StrakeHull.GRAVITY_GENERATORS.get(0)).type());
        assertEquals(ScenarioHulls.HELM_CONSOLE, blocks.get(StrakeHull.HELM).type());
        assertEquals(ScenarioHulls.TACTICAL_CONSOLE, blocks.get(StrakeHull.TACTICAL).type());
        for (BlockCell core : StrakeHull.WARP_CORE) {
            assertEquals(PowerTypes.REACTOR_CORE_BLOCK, blocks.get(core).type());
        }
        assertEquals(PowerTypes.BREAKER_BLOCK, blocks.get(StrakeHull.BREAKER).type());
    }

    @Test
    void everyLoadHasAFaceAdjacentPowerNodeAndThatNodeReachesAReactor() {
        Map<BlockCell, Blueprint.Placement> blocks = HULL.blocks();
        Set<BlockCell> powered = flood(blocks, StrakeHull.WARP_CORE, null);
        List<String> dark = new ArrayList<>();
        for (Map.Entry<String, BlockCell> entry : loads().entrySet()) {
            if (!touches(powered, entry.getValue())) {
                dark.add(entry.getKey() + "@" + entry.getValue());
            }
        }
        assertTrue(dark.isEmpty(), "loads with no face-adjacent node on the generating network:\n  "
                + String.join("\n  ", dark));
    }

    @Test
    void everyConduitHasAFacePathToAReactor() {
        Map<BlockCell, Blueprint.Placement> blocks = HULL.blocks();
        Set<BlockCell> powered = flood(blocks, StrakeHull.WARP_CORE, null);
        List<String> islands = new ArrayList<>();
        for (Map.Entry<BlockCell, Blueprint.Placement> entry : blocks.entrySet()) {
            if (entry.getValue().type().equals(PowerTypes.CONDUIT_BLOCK) && !powered.contains(entry.getKey())) {
                islands.add(entry.getKey().toString());
            }
        }
        assertTrue(islands.isEmpty(), "conduit islands with no path to a reactor:\n  " + String.join("\n  ", islands));
    }

    @Test
    void theBreakerIsInSeriesOnTheMainBus() {
        // Without the breaker the plant must be cut off from the forward half of the ship: opening it
        // is a real isolation, not a stub hung beside a conduit.
        Set<BlockCell> withoutBreaker = flood(HULL.blocks(), StrakeHull.WARP_CORE, StrakeHull.BREAKER);
        assertFalse(touches(withoutBreaker, StrakeHull.BEAM), "bow beam still powered with the breaker open");
        List<String> bypassed = new ArrayList<>();
        for (Map.Entry<String, BlockCell> entry : loads().entrySet()) {
            // The dorsal engines are drive, fed from the plant through the spine as her main engines are.
            if (entry.getKey().startsWith("dorsal_")) {
                continue;
            }
            if (entry.getValue().z() > StrakeHull.BREAKER.z() && touches(withoutBreaker, entry.getValue())) {
                bypassed.add(entry.getKey() + "@" + entry.getValue());
            }
        }
        assertTrue(bypassed.isEmpty(), "forward loads still powered with the breaker open:\n  "
                + String.join("\n  ", bypassed));
        assertTrue(touches(withoutBreaker, StrakeHull.MAIN_ENGINES.get(0)), "the plant must keep its own engines");
        for (BlockCell dorsal : StrakeHull.DORSAL_ENGINES) {
            assertTrue(touches(withoutBreaker, dorsal), "the plant keeps her dorsal engine " + dorsal + " too");
        }
    }

    @Test
    void everyReactorCoreTouchesItsTowerConduit() {
        // Six cores in two towers: every core touches its tower's conduit column.
        for (BlockCell core : StrakeHull.WARP_CORE) {
            boolean column = false;
            for (int[] face : FACES) {
                BlockCell next = new BlockCell(core.x() + face[0], core.y() + face[1], core.z() + face[2]);
                Blueprint.Placement placed = HULL.blocks().get(next);
                column |= placed != null && placed.type().equals(PowerTypes.CONDUIT_BLOCK);
            }
            assertTrue(column, "reactor " + core + " touches no conduit");
        }
    }

    @Test
    void crewSpacesRetainLifeSupportAndAnOpenDroneHatchVentsOnlyItsOwnWing() {
        Map<BlockCell, Blueprint.Placement> blocks = HULL.blocks();
        Set<BlockCell> closed = new HashSet<>(blocks.keySet());
        List<Set<BlockCell>> rooms = rooms(blocks, closed);
        assertEquals(4, rooms.size(), "crew hull, crew airlock and two isolated drone chambers");
        BlockCell hall = new BlockCell(6, 3, -27);
        Set<BlockCell> crew = roomAt(rooms, hall);
        Set<BlockCell> lock = roomAt(rooms, StrakeHull.LOCK_AIR.get(0));
        assertEquals(new HashSet<>(StrakeHull.LOCK_AIR), lock);
        assertTrue(hasLifeSupport(crew));
        assertTrue(hasLifeSupport(lock));

        for (int side : List.of(-1, 1)) {
            BlockCell cradle = new BlockCell(side * 11, 3, -27);
            BlockCell other = new BlockCell(-side * 11, 3, -27);
            assertEquals(31, roomAt(rooms, cradle).size(), "27 bay cells plus the four-cell crew passage");
            Set<BlockCell> crewOpen = new HashSet<>(closed);
            crewOpen.remove(new BlockCell(side * 7, 3, -27));
            crewOpen.remove(new BlockCell(side * 7, 4, -27));
            assertTrue(roomAt(rooms(blocks, crewOpen), hall).contains(cradle),
                    "opening the inner door connects to supplied crew space");
            Set<BlockCell> roofOpen = new HashSet<>(closed);
            for (int x = 10; x <= 12; x++) {
                for (int z = -28; z <= -26; z++) roofOpen.remove(new BlockCell(side * x, 6, z));
            }
            List<Set<BlockCell>> vented = rooms(blocks, roofOpen);
            assertTrue(vented.stream().noneMatch(room -> room.contains(cradle)), "opened wing reaches exterior");
            assertEquals(crew, roomAt(vented, hall));
            assertTrue(vented.contains(lock));
            assertEquals(roomAt(rooms, other), roomAt(vented, other));
        }
    }

    private static Set<BlockCell> roomAt(List<Set<BlockCell>> rooms, BlockCell at) {
        return rooms.stream().filter(room -> room.contains(at)).findFirst().orElseThrow();
    }

    private static boolean hasLifeSupport(Set<BlockCell> room) {
        return StrakeHull.LIFE_SUPPORT.stream().anyMatch(unit -> {
            for (int[] face : FACES) {
                if (room.contains(unit.offset(face[0], face[1], face[2]))) return true;
            }
            return false;
        });
    }

    @Test
    void everyStationAndTheAirlockCanBeWalkedTo() {
        Map<BlockCell, Blueprint.Placement> blocks = HULL.blocks();
        // The interior with the lock's doors open (a crew member walking through them).
        Set<BlockCell> closed = new HashSet<>(blocks.keySet());
        StrakeHull.OUTER_DOOR.forEach(closed::remove);
        StrakeHull.INNER_DOOR.forEach(closed::remove);
        Set<BlockCell> walkable = walkable(blocks, closed, new BlockCell(0, 2, StrakeHull.BRIDGE_BULKHEAD + 2));
        List<String> stranded = new ArrayList<>();
        Map<String, BlockCell> stations = new LinkedHashMap<>();
        stations.put("helm", StrakeHull.HELM);
        stations.put("tactical", StrakeHull.TACTICAL);
        stations.put("captain", StrakeHull.CAPTAIN);
        stations.put("operations", StrakeHull.OPERATIONS);
        stations.put("viewer", StrakeHull.VIEWER);
        stations.put("science", StrakeHull.SCIENCE);
        stations.put("damage_control", StrakeHull.DAMAGE_CONTROL);
        stations.put("engineering", StrakeHull.ENGINEERING);
        stations.put("engineering_aft", StrakeHull.ENGINEERING_AFT);
        for (Map.Entry<String, BlockCell> entry : stations.entrySet()) {
            BlockCell console = entry.getValue();
            boolean reachable = false;
            for (int[] face : new int[][] {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}}) {
                reachable |= walkable.contains(
                        new BlockCell(console.x() + face[0], console.y(), console.z() + face[2]));
            }
            if (!reachable) {
                stranded.add(entry.getKey() + "@" + console);
            }
        }
        BlockCell outside = new BlockCell(StrakeHull.OUTER_DOOR.get(0).x() - 1, 2, StrakeHull.AIRLOCK_Z);
        if (!walkable.contains(outside) && !walkable.contains(StrakeHull.OUTER_DOOR.get(0))) {
            stranded.add("airlock outer door");
        }
        assertTrue(stranded.isEmpty(), "unreachable on foot: " + stranded);
    }

    /** Floods the power graph from the reactors, optionally treating one cell as open. */
    private static Set<BlockCell> flood(Map<BlockCell, Blueprint.Placement> blocks, List<BlockCell> cores,
            BlockCell open) {
        Set<BlockCell> reached = new HashSet<>();
        ArrayDeque<BlockCell> queue = new ArrayDeque<>();
        for (BlockCell core : cores) {
            assertTrue(isNode(blocks, core), "reactor missing at " + core);
            reached.add(core);
            queue.add(core);
        }
        while (!queue.isEmpty()) {
            BlockCell cell = queue.removeFirst();
            for (int[] face : FACES) {
                BlockCell next = new BlockCell(cell.x() + face[0], cell.y() + face[1], cell.z() + face[2]);
                if (!next.equals(open) && isNode(blocks, next) && reached.add(next)) {
                    queue.add(next);
                }
            }
        }
        return reached;
    }

    private static boolean touches(Set<BlockCell> powered, BlockCell load) {
        if (powered.contains(load)) {
            return true;
        }
        for (int[] face : FACES) {
            if (powered.contains(new BlockCell(load.x() + face[0], load.y() + face[1], load.z() + face[2]))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isNode(Map<BlockCell, Blueprint.Placement> blocks, BlockCell cell) {
        Blueprint.Placement placement = blocks.get(cell);
        return placement != null && POWER_NODES.contains(placement.type());
    }

    /** Connected components of air inside her bounds that never reach the open sky around her. */
    private static List<Set<BlockCell>> rooms(Map<BlockCell, Blueprint.Placement> blocks, Set<BlockCell> closed) {
        int[] lo = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        int[] hi = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (BlockCell cell : blocks.keySet()) {
            lo[0] = Math.min(lo[0], cell.x());
            lo[1] = Math.min(lo[1], cell.y());
            lo[2] = Math.min(lo[2], cell.z());
            hi[0] = Math.max(hi[0], cell.x());
            hi[1] = Math.max(hi[1], cell.y());
            hi[2] = Math.max(hi[2], cell.z());
        }
        Set<BlockCell> seen = new HashSet<>();
        List<Set<BlockCell>> rooms = new ArrayList<>();
        for (int x = lo[0]; x <= hi[0]; x++) {
            for (int y = lo[1]; y <= hi[1]; y++) {
                for (int z = lo[2]; z <= hi[2]; z++) {
                    BlockCell start = new BlockCell(x, y, z);
                    if (closed.contains(start) || seen.contains(start)) {
                        continue;
                    }
                    Set<BlockCell> component = new HashSet<>();
                    boolean escapes = false;
                    ArrayDeque<BlockCell> queue = new ArrayDeque<>();
                    queue.add(start);
                    seen.add(start);
                    while (!queue.isEmpty()) {
                        BlockCell cell = queue.removeFirst();
                        component.add(cell);
                        for (int[] face : FACES) {
                            BlockCell next = new BlockCell(cell.x() + face[0], cell.y() + face[1], cell.z() + face[2]);
                            if (next.x() < lo[0] || next.x() > hi[0] || next.y() < lo[1] || next.y() > hi[1]
                                    || next.z() < lo[2] || next.z() > hi[2]) {
                                escapes = true;
                            } else if (!closed.contains(next) && seen.add(next)) {
                                queue.add(next);
                            }
                        }
                    }
                    if (!escapes) {
                        rooms.add(component);
                    }
                }
            }
        }
        return rooms;
    }

    /** Standing cells: two cells of air over a solid floor, joined by walking and by one-block steps. */
    private static Set<BlockCell> walkable(Map<BlockCell, Blueprint.Placement> blocks, Set<BlockCell> closed,
            BlockCell start) {
        Set<BlockCell> reached = new HashSet<>();
        ArrayDeque<BlockCell> queue = new ArrayDeque<>();
        assertTrue(!closed.contains(start), "walk starts in a wall at " + start);
        reached.add(start);
        queue.add(start);
        while (!queue.isEmpty()) {
            BlockCell cell = queue.removeFirst();
            for (int[] face : new int[][] {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}}) {
                for (int dy : new int[] {0, 1, -1}) {
                    BlockCell next = new BlockCell(cell.x() + face[0], cell.y() + dy, cell.z() + face[2]);
                    boolean stands = !closed.contains(next)
                            && !closed.contains(new BlockCell(next.x(), next.y() + 1, next.z()))
                            && closed.contains(new BlockCell(next.x(), next.y() - 1, next.z()))
                            && Math.abs(next.x()) <= 24 && next.y() >= 0 && next.y() <= 20
                            && next.z() >= -52 && next.z() <= 56;
                    if (stands && reached.add(next)) {
                        queue.add(next);
                    }
                }
            }
        }
        return reached;
    }
}
