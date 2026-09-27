package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.List;

/**
 * The <i>Endeavour</i>: a crewable starship with every console on one bridge, for a player to walk
 * through and fly by hand.
 *
 * <p>Nothing here is a fixture. Every console, reactor, emitter, engine, mount, array, door and
 * life-support unit is an ordinary block, and production discovery authors each component from it
 * and binds each console to this ship exactly as it would for a ship a player built. The power trunk
 * is real conduit, so every consumer is fed only because a conduit reaches it.
 *
 * <p>Coordinates are relative to the assembler plate's centre: {@code y = 0} is the plate layer the
 * ship stands on, {@code +Z} is the bow, {@code +X} starboard, {@code +Y} up. Deck 1's floor is
 * {@code y = 1}, so people stand in {@code y = 2..3}.
 *
 * <ul>
 *   <li><b>Bridge</b> ({@code z = 10..18}, four cells of headroom): a seven-by-three main viewscreen
 *       across the front wall, fed by a hull camera on the nose; Helm and Tactical facing it; the
 *       Captain's console behind them on the centreline; Science and Damage Control to port;
 *       Engineering and an instrument viewport to starboard; windows down both sides.
 *   <li><b>Midships</b> ({@code z = 1..8}): the port airlock — a two-by-two lock between an outer and
 *       an inner pressure door, with its controller in the lock's deck — and two life-support units
 *       on the starboard side.
 *   <li><b>Engineering</b> ({@code z = -14..-1}): a two-core warp core round a conduit column, the
 *       storage bank behind a breaker, and a second Engineering console.
 *   <li><b>Outside</b>: a tapered nose carrying the beam turret, the torpedo launcher and its two
 *       magazines, both sensor arrays and the hull camera; four main engines aft; six maneuvering
 *       thrusters for turning and backing; one shield emitter on each of the six faces; a
 *       point-defense mount on the dorsal spine; and two nacelles on pylons.
 * </ul>
 */
public final class EndeavourHull {

    static final BlockTypeId PLATING = ScenarioHulls.PLATING;
    static final BlockTypeId HULL_PLATE = new BlockTypeId("voidcraft", "hull_plate");
    static final BlockTypeId RIB = ScenarioHulls.STRUCTURAL_RIB;
    static final BlockTypeId LIGHT = ScenarioHulls.LIGHT_STRIP;
    static final BlockTypeId WINDOW = AtmosphereTypes.VIEWPORT_PANEL;
    static final BlockTypeId WALL_PANEL = new BlockTypeId("voidcraft", "wall_panel");
    static final BlockTypeId CONDUIT = PowerTypes.CONDUIT_BLOCK;

    static final BlockTypeId SCIENCE_CONSOLE = new BlockTypeId("voidcraft", "science_console");
    static final BlockTypeId CAPTAIN_CONSOLE = new BlockTypeId("voidcraft", "captain_console");
    static final BlockTypeId VIEWPORT = new BlockTypeId("voidcraft", "viewport");
    static final BlockTypeId VIEWSCREEN = new BlockTypeId("voidcraft", "viewscreen");
    static final BlockTypeId HULL_CAMERA = new BlockTypeId("voidcraft", "hull_camera");

    /** The front wall of the bridge, and the last row of the main hull. */
    static final int FRONT = 19;
    /** The aft wall, behind which the engines stand. */
    static final int STERN = -15;
    /** The bulkhead between midships and the bridge. */
    static final int BRIDGE_BULKHEAD = 9;
    /** The bulkhead between engineering and midships. */
    static final int ENGINEERING_BULKHEAD = 0;

    // ------------------------------------------------------------------ the bridge

    public static final BlockCell HELM = new BlockCell(-2, 2, 16);
    public static final BlockCell TACTICAL = new BlockCell(2, 2, 16);
    public static final BlockCell CAPTAIN = new BlockCell(0, 2, 12);
    public static final BlockCell SCIENCE = new BlockCell(-5, 2, 14);
    public static final BlockCell DAMAGE_CONTROL = new BlockCell(-5, 2, 11);
    public static final BlockCell ENGINEERING = new BlockCell(5, 2, 14);
    public static final BlockCell BRIDGE_VIEWPORT = new BlockCell(5, 2, 11);

    /** The main viewscreen: seven tiles wide and three high, one cell in front of the front wall. */
    public static final int SCREEN_Z = FRONT - 1;
    public static final int SCREEN_HALF_WIDTH = 3;
    public static final int SCREEN_LOW = 3;
    public static final int SCREEN_HIGH = 5;

    public static final BlockCell CAMERA = new BlockCell(0, 6, 21);

    // ------------------------------------------------------------------ midships

    /** The lock's air: two by two, two high. */
    public static final BlockCell LOCK_LOW = new BlockCell(-6, 2, 4);
    public static final BlockCell LOCK_HIGH = new BlockCell(-5, 3, 5);
    public static final List<BlockCell> OUTER_DOOR = List.of(new BlockCell(-7, 2, 4), new BlockCell(-7, 3, 4));
    public static final List<BlockCell> INNER_DOOR = List.of(new BlockCell(-4, 2, 4), new BlockCell(-4, 3, 4));
    public static final BlockCell AIRLOCK_CONTROLLER = new BlockCell(-5, 1, 5);

    public static final List<BlockCell> LIFE_SUPPORT = List.of(new BlockCell(6, 2, 4), new BlockCell(6, 2, 5));

    // ------------------------------------------------------------------ engineering

    /**
     * Four cores round the conduit column: 1800 W at the 450 W cap. Two were not enough — the
     * launcher and the point-defense mount each draw 400 W while they charge, and with 900 W the
     * allocator had nothing left for the emitters, life support or the hull camera, so five shield
     * faces sat empty and the main viewscreen read UNPOWERED.
     */
    public static final List<BlockCell> WARP_CORE = List.of(new BlockCell(-1, 2, -8), new BlockCell(1, 2, -8),
            new BlockCell(0, 2, -9), new BlockCell(0, 2, -7));
    public static final BlockCell ENGINEERING_AFT = new BlockCell(4, 2, -8);
    public static final List<BlockCell> STORAGE = List.of(new BlockCell(-5, 2, -11), new BlockCell(-6, 2, -11));
    public static final BlockCell BREAKER = new BlockCell(-3, 1, -11);

    // ------------------------------------------------------------------ outside

    public static final BlockCell BEAM = new BlockCell(0, 3, 26);
    public static final BlockCell LAUNCHER = new BlockCell(-3, 3, 23);
    public static final List<BlockCell> MAGAZINES = List.of(new BlockCell(-3, 3, 22), new BlockCell(-3, 2, 23));
    public static final BlockCell SURVEY_ARRAY = new BlockCell(-1, 5, 22);
    public static final BlockCell SEARCH_ARRAY = new BlockCell(1, 5, 22);
    public static final BlockCell POINT_DEFENSE = new BlockCell(0, 7, 5);
    public static final List<BlockCell> MAIN_ENGINES = List.of(new BlockCell(-3, 2, STERN - 1),
            new BlockCell(3, 2, STERN - 1), new BlockCell(-3, 4, STERN - 1), new BlockCell(3, 4, STERN - 1));

    public static final BlockCell FORWARD_EMITTER = new BlockCell(2, 3, 24);
    public static final BlockCell AFT_EMITTER = new BlockCell(0, 4, STERN - 1);
    public static final BlockCell PORT_EMITTER = new BlockCell(-8, 3, -4);
    public static final BlockCell STARBOARD_EMITTER = new BlockCell(8, 3, -4);
    public static final BlockCell DORSAL_EMITTER = new BlockCell(0, 7, 6);
    public static final BlockCell VENTRAL_EMITTER = new BlockCell(0, 0, 6);

    /** How many consoles of each role the bridge and engineering carry, by role. */
    public static final int CONSOLES = 7;

    private EndeavourHull() {
    }

    /** The main hull's half-width at a row, or -1 where the main hull does not reach. */
    static int halfWidth(int z) {
        if (z < STERN || z > FRONT) {
            return -1;
        }
        if (z == STERN) {
            return 6;
        }
        if (z <= 15) {
            return 7;
        }
        return z <= 17 ? 6 : 5;
    }

    /** The main hull's roof at a row: one higher over the bridge. */
    static int roof(int z) {
        return z > BRIDGE_BULKHEAD ? 6 : 5;
    }

    private static boolean inHull(int x, int z) {
        int half = halfWidth(z);
        return half >= 0 && Math.abs(x) <= half;
    }

    /**
     * The ship's blocks.
     *
     * @return the blueprint, relative to the plate centre
     */
    public static Blueprint blueprint() {
        Blueprint ship = new Blueprint();
        hull(ship);
        nose(ship);
        bridge(ship);
        midships(ship);
        engineering(ship);
        power(ship);
        outside(ship);
        return ship;
    }

    // ------------------------------------------------------------------ structure

    private static void hull(Blueprint ship) {
        // Skids along the length, level with the plate, so the hull sits level on its pad.
        for (int z = STERN + 1; z <= 16; z++) {
            ship.set(new BlockCell(-5, 0, z), HULL_PLATE);
            ship.set(new BlockCell(5, 0, z), HULL_PLATE);
        }
        for (int z = STERN; z <= FRONT; z++) {
            int half = halfWidth(z);
            int top = roof(z);
            for (int x = -half; x <= half; x++) {
                for (int y = 1; y <= top; y++) {
                    ship.set(new BlockCell(x, y, z), PLATING);
                }
            }
        }
        // Carve the decks: every cell whose eight neighbours are all hull is interior.
        for (int z = STERN; z <= FRONT; z++) {
            int half = halfWidth(z);
            for (int x = -half; x <= half; x++) {
                if (!interior(x, z)) {
                    continue;
                }
                for (int y = 2; y <= roof(z) - 1; y++) {
                    ship.clear(new BlockCell(x, y, z));
                }
            }
        }
        // Bulkheads, each with a three-wide doorway on the centreline.
        for (int x = -6; x <= 6; x++) {
            for (int y = 2; y <= 4; y++) {
                boolean doorway = Math.abs(x) <= 1 && y <= 3;
                if (!doorway) {
                    ship.set(new BlockCell(x, y, BRIDGE_BULKHEAD), WALL_PANEL);
                    ship.set(new BlockCell(x, y, ENGINEERING_BULKHEAD), WALL_PANEL);
                }
            }
        }
        // A band of light strips along each flank at shoulder height, and ribs every four rows.
        for (int z = STERN + 1; z <= 15; z++) {
            if (Math.floorMod(z, 4) == 0) {
                ship.set(new BlockCell(-7, 4, z), RIB);
                ship.set(new BlockCell(7, 4, z), RIB);
                ship.set(new BlockCell(-7, 1, z), RIB);
                ship.set(new BlockCell(7, 1, z), RIB);
            }
        }
        // Dorsal spine and the raised bridge module.
        for (int z = -12; z <= 8; z++) {
            for (int x = -1; x <= 1; x++) {
                ship.set(new BlockCell(x, 6, z), x == 0 ? HULL_PLATE : PLATING);
            }
        }
        for (int z = 11; z <= 16; z++) {
            for (int x = -3; x <= 3; x++) {
                ship.set(new BlockCell(x, 7, z), Math.abs(x) == 3 ? LIGHT : HULL_PLATE);
            }
        }
        // Interior lighting: strips just under the deckhead along both walls.
        for (int z = STERN + 2; z <= FRONT - 2; z += 3) {
            int half = halfWidth(z);
            int y = roof(z) - 1;
            if (half == 7) {
                placeIfAir(ship, new BlockCell(-6, y, z), LIGHT);
                placeIfAir(ship, new BlockCell(6, y, z), LIGHT);
            }
        }
    }

    private static boolean interior(int x, int z) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (!inHull(x + dx, z + dz)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static void placeIfAir(Blueprint ship, BlockCell cell, BlockTypeId type) {
        if (!ship.blocks().containsKey(cell)) {
            ship.set(cell, type);
        }
    }

    private static void nose(Blueprint ship) {
        int[][] rows = {
            // z, half-width, low y, high y
            {20, 4, 1, 5}, {21, 3, 1, 5}, {22, 3, 1, 4}, {23, 2, 2, 4}, {24, 1, 2, 4}, {25, 0, 3, 3},
        };
        for (int[] row : rows) {
            for (int x = -row[1]; x <= row[1]; x++) {
                for (int y = row[2]; y <= row[3]; y++) {
                    ship.set(new BlockCell(x, y, row[0]), PLATING);
                }
            }
        }
        // A light band round the nose's shoulders.
        for (int x = -4; x <= 4; x++) {
            ship.set(new BlockCell(x, 5, 20), Math.abs(x) >= 3 ? LIGHT : HULL_PLATE);
        }
    }

    // ------------------------------------------------------------------ rooms

    private static void bridge(Blueprint ship) {
        ship.set(HELM, ScenarioHulls.HELM_CONSOLE, BlockFacing.NORTH);
        ship.set(TACTICAL, ScenarioHulls.TACTICAL_CONSOLE, BlockFacing.NORTH);
        ship.set(CAPTAIN, CAPTAIN_CONSOLE, BlockFacing.NORTH);
        ship.set(SCIENCE, SCIENCE_CONSOLE, BlockFacing.EAST);
        ship.set(DAMAGE_CONTROL, ScenarioHulls.DAMAGE_CONTROL_CONSOLE, BlockFacing.EAST);
        ship.set(ENGINEERING, ScenarioHulls.ENGINEERING_CONSOLE, BlockFacing.WEST);
        ship.set(BRIDGE_VIEWPORT, VIEWPORT, BlockFacing.WEST);
        for (int x = -SCREEN_HALF_WIDTH; x <= SCREEN_HALF_WIDTH; x++) {
            for (int y = SCREEN_LOW; y <= SCREEN_HIGH; y++) {
                ship.set(new BlockCell(x, y, SCREEN_Z), VIEWSCREEN, BlockFacing.NORTH);
            }
        }
        // Windows down both sides of the bridge and either side of the screen.
        for (int z = 10; z <= 15; z++) {
            if (z == 13) {
                continue;
            }
            for (int y = 3; y <= 4; y++) {
                ship.set(new BlockCell(-7, y, z), WINDOW);
                ship.set(new BlockCell(7, y, z), WINDOW);
            }
        }
        for (int y = 3; y <= 5; y++) {
            ship.set(new BlockCell(-4, y, FRONT), WINDOW);
            ship.set(new BlockCell(4, y, FRONT), WINDOW);
        }
        // Light strips framing the screen.
        for (int x = -SCREEN_HALF_WIDTH; x <= SCREEN_HALF_WIDTH; x++) {
            ship.set(new BlockCell(x, 6, FRONT), LIGHT);
        }
    }

    private static void midships(Blueprint ship) {
        // The lock: walls fore and aft, the inner bulkhead, and its own deckhead.
        for (int x = -6; x <= -5; x++) {
            for (int y = 2; y <= 4; y++) {
                ship.set(new BlockCell(x, y, 3), WALL_PANEL);
                ship.set(new BlockCell(x, y, 6), WALL_PANEL);
            }
            for (int z = 4; z <= 5; z++) {
                ship.set(new BlockCell(x, 4, z), WALL_PANEL);
            }
        }
        for (int z = 3; z <= 6; z++) {
            for (int y = 2; y <= 4; y++) {
                ship.set(new BlockCell(-4, y, z), WALL_PANEL);
            }
        }
        for (BlockCell door : OUTER_DOOR) {
            ship.set(door, AtmosphereTypes.PRESSURE_DOOR);
        }
        for (BlockCell door : INNER_DOOR) {
            ship.set(door, AtmosphereTypes.PRESSURE_DOOR);
        }
        ship.set(AIRLOCK_CONTROLLER, AtmosphereTypes.AIRLOCK_CONTROLLER_BLOCK);
        // Boarding steps up to the outer door's sill.
        ship.set(new BlockCell(-8, 0, 4), HULL_PLATE);
        ship.set(new BlockCell(-8, 1, 4), HULL_PLATE);
        ship.set(new BlockCell(-9, 0, 4), HULL_PLATE);
        ship.set(new BlockCell(-8, 5, 4), LIGHT);
        for (BlockCell unit : LIFE_SUPPORT) {
            ship.set(unit, AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK);
        }
    }

    private static void engineering(Blueprint ship) {
        for (int y = 2; y <= 4; y++) {
            ship.set(new BlockCell(0, y, -8), CONDUIT);
        }
        for (BlockCell core : WARP_CORE) {
            ship.set(core, PowerTypes.REACTOR_CORE_BLOCK);
            ship.set(new BlockCell(core.x(), 3, core.z()), LIGHT);
            ship.set(new BlockCell(core.x(), 4, core.z()), LIGHT);
        }
        // A light collar round the top of the column, so the core glows up to the deckhead.
        for (int x = -1; x <= 1; x++) {
            for (int z = -9; z <= -7; z++) {
                if (x != 0 || z != -8) {
                    ship.set(new BlockCell(x, 4, z), LIGHT);
                }
            }
        }
        for (BlockCell cell : STORAGE) {
            ship.set(cell, PowerTypes.STORAGE_BLOCK);
        }
        ship.set(ENGINEERING_AFT, ScenarioHulls.ENGINEERING_CONSOLE, BlockFacing.WEST);
    }

    // ------------------------------------------------------------------ power

    private static void power(Blueprint ship) {
        // The trunk runs the length of the deck, in the deck itself.
        for (int z = STERN; z <= FRONT; z++) {
            ship.set(new BlockCell(0, 1, z), CONDUIT);
        }
        // The nose spine: up the front wall behind the screen and out to the beam turret.
        for (int y = 2; y <= 3; y++) {
            ship.set(new BlockCell(0, y, FRONT), CONDUIT);
        }
        for (int z = 20; z <= 25; z++) {
            ship.set(new BlockCell(0, 3, z), CONDUIT);
        }
        // Across the deck to each pair of side fittings, and up the wall behind them.
        for (int z : new int[] {13, -4, -12}) {
            branch(ship, z, -7, 7);
            for (int y = 2; y <= 3; y++) {
                ship.set(new BlockCell(-7, y, z), CONDUIT);
                ship.set(new BlockCell(7, y, z), CONDUIT);
            }
        }
        branch(ship, FRONT, -5, 5);
        for (int y = 2; y <= 3; y++) {
            ship.set(new BlockCell(-5, y, FRONT), CONDUIT);
            ship.set(new BlockCell(5, y, FRONT), CONDUIT);
        }
        // Engines: across the stern and up the aft wall behind each pair.
        branch(ship, STERN + 1, -3, 3);
        for (int x : new int[] {-3, 0, 3}) {
            for (int y = 1; y <= 4; y++) {
                ship.set(new BlockCell(x, y, STERN), CONDUIT);
            }
        }
        // The storage bank, behind its breaker.
        for (int x = -6; x <= -1; x++) {
            ship.set(new BlockCell(x, 1, -11), CONDUIT);
        }
        ship.set(BREAKER, PowerTypes.BREAKER_BLOCK);
        // Life support.
        branch(ship, 4, 0, 6);
        ship.set(new BlockCell(6, 1, 5), CONDUIT);
        // The airlock: under the inner door, across the lock's deck, and under the outer door.
        for (int x = -4; x <= -1; x++) {
            ship.set(new BlockCell(x, 1, 5), CONDUIT);
        }
        for (int x = -7; x <= -4; x++) {
            ship.set(new BlockCell(x, 1, 4), CONDUIT);
        }
        ship.set(new BlockCell(-6, 1, 5), PLATING);
        // Up the lock's aft corner, across the deckhead and into the spine, for the dorsal fittings.
        ship.set(new BlockCell(-4, 1, 6), CONDUIT);
        for (int y = 2; y <= 4; y++) {
            ship.set(new BlockCell(-4, y, 6), CONDUIT);
        }
        for (int x = -4; x <= 0; x++) {
            ship.set(new BlockCell(x, 5, 6), CONDUIT);
        }
        ship.set(new BlockCell(0, 6, 6), CONDUIT);
        ship.set(new BlockCell(0, 6, 5), CONDUIT);
        // Nose fittings: the launcher, the arrays and the camera off the spine.
        ship.set(new BlockCell(-2, 3, 23), CONDUIT);
        ship.set(new BlockCell(-1, 3, 23), CONDUIT);
        for (int x = -1; x <= 1; x++) {
            ship.set(new BlockCell(x, 4, 22), CONDUIT);
        }
        ship.set(new BlockCell(0, 4, 21), CONDUIT);
        ship.set(new BlockCell(0, 5, 21), CONDUIT);
        ship.set(new BlockCell(1, 3, 24), CONDUIT);
    }

    private static void branch(Blueprint ship, int z, int fromX, int toX) {
        for (int x = fromX; x <= toX; x++) {
            ship.set(new BlockCell(x, 1, z), CONDUIT);
        }
    }

    // ------------------------------------------------------------------ outside

    private static void outside(Blueprint ship) {
        ship.set(BEAM, WeaponTypes.BEAM_MOUNT_BLOCK, BlockFacing.SOUTH);
        ship.set(LAUNCHER, LauncherTypes.LAUNCHER_MOUNT_BLOCK, BlockFacing.SOUTH);
        for (BlockCell magazine : MAGAZINES) {
            ship.set(magazine, LauncherTypes.MAGAZINE_BLOCK);
        }
        ship.set(SURVEY_ARRAY, SensorTypes.SURVEY_ARRAY_BLOCK, BlockFacing.SOUTH);
        ship.set(SEARCH_ARRAY, SensorTypes.SEARCH_ARRAY_BLOCK, BlockFacing.SOUTH);
        ship.set(CAMERA, HULL_CAMERA, BlockFacing.SOUTH);
        ship.set(POINT_DEFENSE, PointDefenseTypes.MOUNT_BLOCK, BlockFacing.UP);
        for (BlockCell engine : MAIN_ENGINES) {
            ship.set(engine, ThrusterTypes.MAIN_ENGINE_BLOCK, BlockFacing.NORTH);
        }
        // Thrusters exhaust along their facing and push the other way (ADR-0046): the side pairs
        // turn her, the forward pair backs her.
        for (int z : new int[] {13, -12}) {
            ship.set(new BlockCell(-8, 3, z), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.WEST);
            ship.set(new BlockCell(8, 3, z), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.EAST);
        }
        ship.set(new BlockCell(-5, 3, FRONT + 1), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.SOUTH);
        ship.set(new BlockCell(5, 3, FRONT + 1), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.SOUTH);
        for (BlockCell emitter : List.of(FORWARD_EMITTER, AFT_EMITTER, PORT_EMITTER, STARBOARD_EMITTER,
                DORSAL_EMITTER, VENTRAL_EMITTER)) {
            ship.set(emitter, ShieldEmitterTypes.EMITTER_BLOCK);
        }
        nacelles(ship);
    }

    // ------------------------------------------------------------------ the target drone

    /** The drone's shielded face, toward the Endeavour: its {@code -Z} face, its AFT region. */
    public static final BlockCell DRONE_EMITTER = new BlockCell(-3, 7, -4);
    public static final BlockCell DRONE_BEAM = new BlockCell(3, 3, -4);
    public static final BlockCell DRONE_TACTICAL = new BlockCell(0, 2, 4);
    public static final List<BlockCell> DRONE_GENERATORS = List.of(new BlockCell(-2, 2, 3), new BlockCell(2, 2, 3));

    /**
     * A shielded target for the Endeavour's guns: a plated block on stone, its face toward her
     * layered with belt armour, one emitter on that face, two generators behind, and a beam turret
     * pointing back at her that {@code /voidcraftdev fire} can use to give her damage control
     * something to do. Nobody crews it; its Tactical console is there because fire goes through a
     * console's station.
     *
     * <p>One emitter recharges less than a beam fired as fast as its heat allows puts in, so the
     * Endeavour's gunner drains the face in a few volleys and then hits armour.
     *
     * @return the blueprint, relative to the plate centre, facing {@code -Z}
     */
    public static Blueprint targetDrone() {
        Blueprint drone = new Blueprint();
        for (int x : new int[] {-5, 5}) {
            for (int z : new int[] {-3, 3}) {
                drone.set(new BlockCell(x, 0, z), ScenarioHulls.STONE);
            }
        }
        drone.fill(new BlockCell(-5, 1, -3), new BlockCell(5, 9, 3), PLATING);
        drone.fill(new BlockCell(-4, 2, -1), new BlockCell(4, 8, 2), ScenarioHulls.STONE);
        drone.fill(new BlockCell(-4, 2, -2), new BlockCell(4, 8, -2), ScenarioHulls.BELT_ARMOR);
        for (int y = 1; y <= 9; y++) {
            drone.set(new BlockCell(-5, y, -3), LIGHT);
            drone.set(new BlockCell(5, y, -3), LIGHT);
        }
        // The feed: along the back, up each side, and forward through the core to the face.
        for (int x = -3; x <= 3; x++) {
            drone.set(new BlockCell(x, 2, 3), CONDUIT);
        }
        for (BlockCell generator : DRONE_GENERATORS) {
            drone.set(generator, PowerTypes.GENERATOR_BLOCK);
        }
        for (int y = 3; y <= DRONE_EMITTER.y(); y++) {
            drone.set(new BlockCell(DRONE_EMITTER.x(), y, 3), CONDUIT);
        }
        for (int z = -3; z <= 2; z++) {
            drone.set(new BlockCell(DRONE_EMITTER.x(), DRONE_EMITTER.y(), z), CONDUIT);
            drone.set(new BlockCell(DRONE_BEAM.x(), DRONE_BEAM.y(), z), CONDUIT);
        }
        drone.set(new BlockCell(DRONE_BEAM.x(), DRONE_BEAM.y(), 3), CONDUIT);
        drone.set(DRONE_EMITTER, ShieldEmitterTypes.EMITTER_BLOCK);
        drone.set(DRONE_BEAM, WeaponTypes.BEAM_MOUNT_BLOCK, BlockFacing.NORTH);
        drone.set(DRONE_TACTICAL, ScenarioHulls.TACTICAL_CONSOLE, BlockFacing.SOUTH);
        return drone;
    }

    private static void nacelles(Blueprint ship) {
        for (int side : new int[] {-1, 1}) {
            for (int z = STERN; z <= -5; z++) {
                for (int x = 9; x <= 10; x++) {
                    for (int y = 4; y <= 5; y++) {
                        ship.set(new BlockCell(side * x, y, z), y == 5 && x == 9 ? LIGHT : PLATING);
                    }
                }
            }
            // The glowing intakes at the front of each nacelle.
            for (int x = 9; x <= 10; x++) {
                for (int y = 4; y <= 5; y++) {
                    ship.set(new BlockCell(side * x, y, -4), LIGHT);
                }
            }
            for (int z = -11; z <= -9; z++) {
                ship.set(new BlockCell(side * 8, 4, z), RIB);
            }
        }
    }
}
