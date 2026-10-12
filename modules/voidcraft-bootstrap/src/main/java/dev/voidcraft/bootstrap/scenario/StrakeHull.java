package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.viewscreen.HullCameraTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.List;

/**
 * The <i>USS Strake</i>: an original ~10k-block STANDARD-class blade escort.
 *
 * <p>Not a Cosco/Tempest {@code HullProfile} sibling and not an Endeavour saucer/nacelle copy. She is
 * a spear-nosed blade with a raised bridge blister, swept diamond sponsons, a solid dorsal ridge and
 * twin stern engine pods — hand-authored as ordinary blocks. Every console, reactor, emitter, engine,
 * mount, array, door and life-support unit is an ordinary STANDARD block; production discovery authors
 * each component from it.
 *
 * <p>Coordinates are relative to the assembler plate's centre: {@code y = 0} is the plate layer,
 * {@code +Z} is the bow, {@code +X} port, {@code +Y} up (ADR-0062). Deck 1's floor is {@code y = 1};
 * Deck 2's floor is {@code y = 4}.
 *
 * <ul>
 *   <li><b>Bridge blister</b> ({@code z = 26..38}): Helm and Tactical facing the main viewscreen;
 *       Captain, Operations and the viewscreen console behind; Science and Damage Control to
 *       starboard; Engineering and a viewport to port.
 *   <li><b>Midships</b>: starboard airlock through the sponson, life support, gravity, power trunk.
 *   <li><b>Engineering</b> ({@code z = -36..-20}): four STANDARD reactor cores, storage, breaker,
 *       second Engineering console.
 *   <li><b>Outside</b>: STANDARD phaser arrays on each beam, bow beam and launcher, dorsal PD,
 *       STANDARD tractor under the keel, six face shield emitters, main/lift/maneuvering thrusters,
 *       hull cameras on six faces, twin stern engine pods.
 * </ul>
 */
public final class StrakeHull {

    static final BlockTypeId PLATING = ScenarioHulls.PLATING;
    static final BlockTypeId HULL_PLATE = new BlockTypeId("voidcraft", "hull_plate");
    static final BlockTypeId ARMOUR = ScenarioHulls.BELT_ARMOR;
    static final BlockTypeId RIB = ScenarioHulls.STRUCTURAL_RIB;
    static final BlockTypeId LIGHT = ScenarioHulls.LIGHT_STRIP;
    static final BlockTypeId WINDOW = AtmosphereTypes.VIEWPORT_PANEL;
    static final BlockTypeId WALL_PANEL = new BlockTypeId("voidcraft", "wall_panel");
    static final BlockTypeId CATWALK = new BlockTypeId("voidcraft", "catwalk");
    static final BlockTypeId GRATE = new BlockTypeId("voidcraft", "grate");
    static final BlockTypeId CONDUIT = PowerTypes.CONDUIT_BLOCK;
    static final BlockTypeId SCIENCE_CONSOLE = new BlockTypeId("voidcraft", "science_console");
    static final BlockTypeId CAPTAIN_CONSOLE = new BlockTypeId("voidcraft", "captain_console");
    static final BlockTypeId VIEWPORT = new BlockTypeId("voidcraft", "viewport");
    static final BlockTypeId VIEWSCREEN = new BlockTypeId("voidcraft", "viewscreen");
    static final BlockTypeId HULL_CAMERA = new BlockTypeId("voidcraft", "hull_camera");
    static final BlockTypeId VIEWSCREEN_CONSOLE = new BlockTypeId("voidcraft", "viewscreen_console");
    static final BlockTypeId OPERATIONS_CONSOLE = new BlockTypeId("voidcraft", "operations_console");

    /** Bow tip of the spear. */
    public static final int BOW = 44;
    /** Stern face of the primary hull (engine pods hang just aft). */
    public static final int STERN = -44;
    /** Tallest roof (bridge blister). */
    public static final int ROOF = 8;
    /** Half-width of the primary blade at midships. */
    public static final int HALF_WIDTH = 8;
    /** Outer face of the diamond sponsons. */
    public static final int SPONSON = 13;

    public static final BlockCell HELM = new BlockCell(-2, 2, 34);
    public static final BlockCell TACTICAL = new BlockCell(2, 2, 34);
    public static final BlockCell CAPTAIN = new BlockCell(0, 2, 30);
    public static final BlockCell OPERATIONS = new BlockCell(-2, 2, 30);
    public static final BlockCell VIEWER = new BlockCell(2, 2, 30);
    public static final BlockCell SCIENCE = new BlockCell(-5, 2, 32);
    public static final BlockCell DAMAGE_CONTROL = new BlockCell(-5, 2, 28);
    public static final BlockCell ENGINEERING = new BlockCell(5, 2, 32);
    public static final BlockCell BRIDGE_VIEWPORT = new BlockCell(5, 2, 28);
    public static final BlockCell ENGINEERING_AFT = new BlockCell(0, 2, -28);
    public static final BlockCell BRIDGE_STANDING = new BlockCell(0, 2, 32);

    public static final int SCREEN_Z = 40;
    public static final int SCREEN_HALF_WIDTH = 2;
    public static final int SCREEN_LOW = 2;
    public static final int SCREEN_HIGH = 5;

    public static final BlockCell AIRLOCK_CONTROLLER = new BlockCell(-10, 1, 8);
    public static final List<BlockCell> OUTER_DOOR = List.of(new BlockCell(-13, 2, 8), new BlockCell(-13, 3, 8));
    public static final List<BlockCell> INNER_DOOR = List.of(new BlockCell(-9, 2, 8), new BlockCell(-9, 3, 8));
    public static final List<BlockCell> LIFE_SUPPORT =
            List.of(new BlockCell(6, 2, 4), new BlockCell(6, 2, 2), new BlockCell(-6, 5, 0));
    public static final List<BlockCell> GRAVITY_GENERATORS =
            List.of(new BlockCell(3, 1, -8), new BlockCell(-3, 1, 16));

    public static final List<BlockCell> WARP_CORE = List.of(new BlockCell(-2, 2, -30), new BlockCell(2, 2, -30),
            new BlockCell(-2, 4, -30), new BlockCell(2, 4, -30));
    public static final List<BlockCell> STORAGE =
            List.of(new BlockCell(-2, 2, -34), new BlockCell(2, 2, -34), new BlockCell(0, 2, -34));
    public static final BlockCell BREAKER = new BlockCell(0, 2, -32);

    public static final BlockCell BEAM = new BlockCell(0, 3, BOW);
    public static final BlockCell LAUNCHER = new BlockCell(-1, 2, BOW - 1);
    public static final List<BlockCell> MAGAZINES =
            List.of(new BlockCell(-1, 2, BOW - 2), new BlockCell(-1, 1, BOW - 1));
    public static final BlockCell SURVEY_ARRAY = new BlockCell(-1, 8, 34);
    public static final BlockCell SEARCH_ARRAY = new BlockCell(1, 8, 34);
    public static final BlockCell POINT_DEFENSE = new BlockCell(0, ROOF + 1, 4);
    public static final BlockCell PORT_PHASER = new BlockCell(SPONSON, 3, 10);
    public static final BlockCell STARBOARD_PHASER = new BlockCell(-SPONSON, 3, 10);
    public static final BlockCell AFT_PHASER = new BlockCell(0, 4, STERN - 1);
    public static final BlockCell TRACTOR = new BlockCell(0, 0, -6);

    public static final List<BlockCell> MAIN_ENGINES = List.of(
            new BlockCell(-7, 2, STERN - 1), new BlockCell(-7, 4, STERN - 1),
            new BlockCell(7, 2, STERN - 1), new BlockCell(7, 4, STERN - 1),
            new BlockCell(-6, 3, STERN - 1), new BlockCell(6, 3, STERN - 1));
    public static final List<BlockCell> LIFT_ENGINES = liftEngines();
    public static final List<BlockCell> MANEUVERING = maneuvering();

    public static final BlockCell FORWARD_EMITTER = new BlockCell(1, 3, BOW);
    public static final BlockCell AFT_EMITTER = new BlockCell(0, 5, STERN - 1);
    public static final BlockCell PORT_EMITTER = new BlockCell(SPONSON, 2, -4);
    public static final BlockCell STARBOARD_EMITTER = new BlockCell(-SPONSON, 2, -4);
    public static final BlockCell DORSAL_EMITTER = new BlockCell(0, ROOF + 1, 14);
    public static final BlockCell VENTRAL_EMITTER = new BlockCell(0, 0, 12);

    public static final List<CameraMount> CAMERAS = List.of(
            new CameraMount(new BlockCell(0, 4, BOW + 1), BlockFacing.SOUTH),
            new CameraMount(new BlockCell(0, 4, STERN - 2), BlockFacing.NORTH),
            new CameraMount(new BlockCell(SPONSON + 1, 3, 0), BlockFacing.EAST),
            new CameraMount(new BlockCell(-(SPONSON + 1), 3, 0), BlockFacing.WEST),
            new CameraMount(new BlockCell(0, ROOF + 2, 8), BlockFacing.UP),
            new CameraMount(new BlockCell(0, 0, 6), BlockFacing.DOWN));

    /** Console count announced after build (bridge + aft engineering). */
    public static final int CONSOLES = 10;

    private static final int BRIDGE_BULKHEAD = 26;
    private static final int ENGINEERING_BULKHEAD = -20;

    private StrakeHull() {
    }

    /**
     * Half-width of the primary blade at {@code z}, before sponsons.
     *
     * @param z ship-local fore/aft
     * @return cells from centreline to skin
     */
    static int halfWidthAt(int z) {
        if (z >= 43) {
            return 0;
        }
        if (z >= 40) {
            return 1;
        }
        if (z >= 37) {
            return 2;
        }
        if (z >= 34) {
            return 3;
        }
        if (z >= 30) {
            return 5;
        }
        if (z >= 24) {
            return 6;
        }
        if (z <= -42) {
            return 2;
        }
        if (z <= -38) {
            return 4;
        }
        if (z <= -32) {
            return 6;
        }
        return HALF_WIDTH;
    }

    /** Roof height of the primary hull at {@code z}. */
    static int roofAt(int z) {
        if (z >= 26) {
            return ROOF;
        }
        if (z >= 14) {
            return 7;
        }
        if (z <= -34) {
            return 6;
        }
        return 7;
    }

    /**
     * Outer half-width including the diamond sponsons.
     *
     * @param z ship-local fore/aft
     * @return cells from centreline to the outer skin
     */
    static int sponsonHalfAt(int z) {
        int body = halfWidthAt(z);
        if (z < -30 || z > 30) {
            return body;
        }
        if (z >= 6 && z <= 12) {
            return SPONSON;
        }
        if (z > 12) {
            int span = 30 - 12;
            return SPONSON - (z - 12) * (SPONSON - body) / span;
        }
        int span = 6 - (-30);
        return SPONSON - (6 - z) * (SPONSON - body) / span;
    }

    private static List<BlockCell> liftEngines() {
        List<BlockCell> cells = new ArrayList<>();
        for (int z : new int[] {-24, -12, 0, 12, 24}) {
            for (int x : new int[] {-5, -2, 2, 5}) {
                cells.add(new BlockCell(x, 1, z));
            }
        }
        return List.copyOf(cells);
    }

    private static List<BlockCell> maneuvering() {
        List<BlockCell> cells = new ArrayList<>();
        for (int z : new int[] {28, 12, -12, -28}) {
            cells.add(new BlockCell(sponsonHalfAt(z), 3, z));
            cells.add(new BlockCell(-sponsonHalfAt(z), 3, z));
        }
        cells.add(new BlockCell(-2, 3, BOW));
        cells.add(new BlockCell(2, 3, BOW));
        cells.add(new BlockCell(-3, 7, 2));
        cells.add(new BlockCell(3, 7, 2));
        return List.copyOf(cells);
    }

    /**
     * The full Strake blueprint.
     *
     * @return every block of her
     */
    public static Blueprint blueprint() {
        Blueprint ship = new Blueprint();
        hull(ship);
        carve(ship);
        decks(ship);
        bulkheads(ship);
        detailing(ship);
        bridge(ship);
        engineering(ship);
        power(ship);
        midships(ship);
        outside(ship);
        return ship;
    }

    /**
     * Discovery minima for {@link ScenarioBuild#fitted}.
     *
     * @return fitted expectations
     */
    public static ScenarioBuild.Fitted fitted() {
        return ScenarioBuild.fitted(
                List.of(StationRoles.HELM, StationRoles.TACTICAL, StationRoles.ENGINEERING, StationRoles.SCIENCE,
                        StationRoles.CAPTAIN, StationRoles.DAMAGE_CONTROL, StationRoles.VIEWSCREEN,
                        StationRoles.OPERATIONS),
                PowerTypes.GENERATOR, WARP_CORE.size(),
                PowerTypes.STORAGE, STORAGE.size(),
                PowerTypes.BREAKER, 1,
                ShieldEmitterTypes.EMITTER, 6,
                WeaponTypes.BEAM_MOUNT, 1,
                WeaponTypes.PHASER_ARRAY, 3,
                TractorTypes.EMITTER, 1,
                LauncherTypes.LAUNCHER_MOUNT, 1,
                LauncherTypes.MAGAZINE, MAGAZINES.size(),
                SensorTypes.SURVEY_ARRAY, 1,
                SensorTypes.SEARCH_ARRAY, 1,
                PointDefenseTypes.MOUNT, 1,
                ThrusterTypes.MAIN_ENGINE, MAIN_ENGINES.size(),
                ThrusterTypes.MANEUVERING_THRUSTER, MANEUVERING.size(),
                ThrusterTypes.LIFT_ENGINE, LIFT_ENGINES.size(),
                AtmosphereTypes.LIFE_SUPPORT, LIFE_SUPPORT.size(),
                AtmosphereTypes.AIRLOCK_CONTROLLER, 1,
                AtmosphereTypes.DOOR, OUTER_DOOR.size() + INNER_DOOR.size(),
                HullCameraTypes.HULL_CAMERA, CAMERAS.size(),
                GravityGeneratorTypes.GENERATOR, GRAVITY_GENERATORS.size());
    }

    private static boolean inPrimary(int x, int z) {
        return Math.abs(x) <= halfWidthAt(z) && z >= STERN && z <= BOW;
    }

    private static boolean inSponsonShell(int x, int z) {
        int body = halfWidthAt(z);
        int outer = sponsonHalfAt(z);
        int ax = Math.abs(x);
        return ax > body && ax <= outer && z >= -30 && z <= 30;
    }

    private static void hull(Blueprint ship) {
        // Ventral armour skirt + short landing skids — she reads as a hull, not a floating slab.
        for (int z = STERN; z <= BOW; z++) {
            int half = Math.max(sponsonHalfAt(z), halfWidthAt(z));
            for (int x = -half; x <= half; x++) {
                if (Math.abs(x) <= halfWidthAt(z) || inSponsonShell(x, z)) {
                    ship.set(new BlockCell(x, 0, z), Math.abs(x) == half ? ARMOUR : HULL_PLATE);
                }
            }
        }
        for (int z : new int[] {-20, -8, 4, 16}) {
            ship.set(new BlockCell(-5, 0, z), HULL_PLATE);
            ship.set(new BlockCell(5, 0, z), HULL_PLATE);
            ship.set(new BlockCell(-5, 0, z - 1), HULL_PLATE);
            ship.set(new BlockCell(5, 0, z - 1), HULL_PLATE);
        }
        // Primary blade: solid fill, then carved.
        for (int z = STERN; z <= BOW; z++) {
            int half = halfWidthAt(z);
            int top = roofAt(z);
            for (int x = -half; x <= half; x++) {
                for (int y = 1; y <= top; y++) {
                    ship.set(new BlockCell(x, y, z), skin(x, y, z, half, top));
                }
            }
        }
        // Diamond sponsons: solid lower wing mass (corridor carved later for the airlock).
        for (int z = -30; z <= 30; z++) {
            int body = halfWidthAt(z);
            int outer = sponsonHalfAt(z);
            for (int x = body + 1; x <= outer; x++) {
                for (int side : new int[] {-1, 1}) {
                    int sx = side * x;
                    int wingTop = x >= outer - 1 ? 4 : 3;
                    for (int y = 0; y <= wingTop; y++) {
                        BlockTypeId type;
                        if (y == 0) {
                            type = ARMOUR;
                        } else if (y == 2 || x == outer) {
                            type = y == 2 ? ARMOUR : HULL_PLATE;
                        } else if (y == wingTop) {
                            type = PLATING;
                        } else {
                            type = PLATING;
                        }
                        ship.set(new BlockCell(sx, y, z), type);
                    }
                }
            }
        }
        // Twin stern engine pods, longer and heavier.
        for (int side : new int[] {-1, 1}) {
            for (int z = STERN - 1; z <= STERN + 10; z++) {
                for (int dx = 5; dx <= 8; dx++) {
                    int x = side * dx;
                    for (int y = 1; y <= 5; y++) {
                        boolean shell = dx == 5 || dx == 8 || z == STERN - 1 || z == STERN + 10
                                || y == 1 || y == 5;
                        ship.set(new BlockCell(x, y, z), shell
                                ? (y == 3 ? ARMOUR : HULL_PLATE)
                                : PLATING);
                    }
                }
                for (int y = 2; y <= 4; y++) {
                    ship.set(new BlockCell(side * 4, y, z), HULL_PLATE);
                }
            }
        }
    }

    private static BlockTypeId skin(int x, int y, int z, int half, int top) {
        int ax = Math.abs(x);
        if (y == top) {
            return ax <= 1 ? HULL_PLATE : PLATING;
        }
        if (y == 1) {
            return ax == half ? ARMOUR : PLATING;
        }
        if (ax == half) {
            if (y == 2) {
                return ARMOUR;
            }
            if (Math.floorMod(z, 4) == 0) {
                return RIB;
            }
            return PLATING;
        }
        if (z == STERN || z == BOW) {
            return ax == 0 && y == 3 ? HULL_PLATE : PLATING;
        }
        return PLATING;
    }

    private static void carve(Blueprint ship) {
        for (int z = STERN + 1; z <= BOW - 1; z++) {
            int half = halfWidthAt(z);
            for (int x = -half; x <= half; x++) {
                if (!interiorPrimary(x, z)) {
                    continue;
                }
                // Keep a structural lattice so she stays dense and reads as a warship, not a tube.
                boolean pillar = Math.floorMod(x, 3) == 0 && Math.floorMod(z, 4) == 0;
                if (pillar) {
                    continue;
                }
                int top = roofAt(z);
                for (int y = 2; y <= top - 1; y++) {
                    // Keep the deck-2 floor layer; clear living volume around it.
                    if (y == 4) {
                        continue;
                    }
                    // Narrower clear on deck 2 — leave side casemates filled.
                    if (y >= 5 && Math.abs(x) >= half - 2) {
                        continue;
                    }
                    ship.clear(new BlockCell(x, y, z));
                }
            }
        }
        // Hollow the airlock corridor through the starboard sponson.
        for (int x = -12; x <= -10; x++) {
            for (int y = 2; y <= 3; y++) {
                for (int z = 7; z <= 9; z++) {
                    ship.clear(new BlockCell(x, y, z));
                }
            }
        }
        // Hollow engine-pod interiors so the main engines sit in open cowls.
        for (int side : new int[] {-1, 1}) {
            for (int z = STERN; z <= STERN + 9; z++) {
                for (int dx = 6; dx <= 7; dx++) {
                    for (int y = 2; y <= 4; y++) {
                        ship.clear(new BlockCell(side * dx, y, z));
                    }
                }
            }
        }
    }

    private static boolean interiorPrimary(int x, int z) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (!inPrimary(x + dx, z + dz)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static void decks(Blueprint ship) {
        for (int z = STERN + 1; z <= BOW - 1; z++) {
            int half = Math.max(0, halfWidthAt(z) - 1);
            for (int x = -half; x <= half; x++) {
                if (!interiorPrimary(x, z) && Math.abs(x) > 0) {
                    continue;
                }
                // Deck 2 floor: catwalk in engineering, plating forward.
                if (z <= ENGINEERING_BULKHEAD) {
                    ship.set(new BlockCell(x, 4, z), Math.abs(x) <= 1 ? GRATE : CATWALK);
                } else if (z < BRIDGE_BULKHEAD) {
                    ship.set(new BlockCell(x, 4, z), Math.abs(x) == 0 ? CATWALK : PLATING);
                } else {
                    // Bridge blister: open volume — only a narrow catwalk spine.
                    if (Math.abs(x) <= 1) {
                        ship.set(new BlockCell(x, 4, z), CATWALK);
                    }
                }
            }
        }
    }

    private static void bulkheads(Blueprint ship) {
        for (int bulk : new int[] {BRIDGE_BULKHEAD, ENGINEERING_BULKHEAD}) {
            int half = halfWidthAt(bulk) - 1;
            for (int x = -half; x <= half; x++) {
                for (int y = 2; y <= roofAt(bulk) - 1; y++) {
                    boolean doorway = Math.abs(x) <= 1 && y <= 3;
                    if (!doorway) {
                        ship.set(new BlockCell(x, y, bulk), WALL_PANEL);
                    }
                }
            }
        }
    }

    private static void detailing(Blueprint ship) {
        // Solid dorsal ridge — a blade spine, not a fence row.
        for (int z = -24; z <= 38; z++) {
            int top = roofAt(z);
            ship.set(new BlockCell(0, top + 1, z), HULL_PLATE);
            ship.set(new BlockCell(-1, top + 1, z), PLATING);
            ship.set(new BlockCell(1, top + 1, z), PLATING);
            if (z >= 20 && z <= 36) {
                ship.set(new BlockCell(-1, top + 2, z), PLATING);
                ship.set(new BlockCell(0, top + 2, z), HULL_PLATE);
                ship.set(new BlockCell(1, top + 2, z), PLATING);
            }
            if (Math.floorMod(z, 4) == 0) {
                ship.set(new BlockCell(0, top + 2, z), RIB);
            }
        }
        // Casemate shoulders: a second armour step over the midships flanks.
        for (int z = -18; z <= 22; z++) {
            int half = halfWidthAt(z);
            for (int side : new int[] {-1, 1}) {
                for (int dx = 0; dx <= 1; dx++) {
                    int x = side * (half - dx);
                    ship.set(new BlockCell(x, 5, z), dx == 0 ? ARMOUR : HULL_PLATE);
                    ship.set(new BlockCell(x, 6, z), PLATING);
                }
                // Phaser blister housings near the beam mounts.
                if (z >= 8 && z <= 12) {
                    int x = side * SPONSON;
                    for (int y = 2; y <= 4; y++) {
                        ship.set(new BlockCell(x, y, z), ARMOUR);
                        ship.set(new BlockCell(side * (SPONSON - 1), y, z), HULL_PLATE);
                    }
                }
            }
        }
        // Flank light strips and window bands amidships.
        for (int z = -24; z <= 22; z++) {
            int half = halfWidthAt(z);
            if (half < 5) {
                continue;
            }
            if (Math.floorMod(z, 3) == 0) {
                ship.set(new BlockCell(-half, 3, z), LIGHT);
                ship.set(new BlockCell(half, 3, z), LIGHT);
            }
            if (z >= -8 && z <= 16 && Math.floorMod(z, 2) == 0) {
                ship.set(new BlockCell(-half, 4, z), WINDOW);
                ship.set(new BlockCell(half, 4, z), WINDOW);
            }
        }
        // Interior lighting under the deckhead.
        for (int z = STERN + 3; z <= BOW - 3; z += 3) {
            int half = halfWidthAt(z);
            int y = roofAt(z) - 1;
            if (half >= 5) {
                placeIfAir(ship, new BlockCell(-(half - 1), y, z), LIGHT);
                placeIfAir(ship, new BlockCell(half - 1, y, z), LIGHT);
            }
        }
        // Frame ribs every four frames along the interior.
        for (int z = STERN + 4; z <= BOW - 4; z += 4) {
            int half = halfWidthAt(z) - 1;
            for (int y = 2; y <= roofAt(z) - 1; y++) {
                if (y == 4) {
                    continue;
                }
                placeIfAir(ship, new BlockCell(-half, y, z), RIB);
                placeIfAir(ship, new BlockCell(half, y, z), RIB);
            }
        }
        // Bow spear tip accent.
        for (int z = 40; z <= BOW; z++) {
            ship.set(new BlockCell(0, 3, z), HULL_PLATE);
            ship.set(new BlockCell(0, 2, z), ARMOUR);
        }
        // Stern cowling ribs on the pods.
        for (int side : new int[] {-1, 1}) {
            for (int z = STERN - 1; z <= STERN + 10; z += 2) {
                ship.set(new BlockCell(side * 8, 3, z), RIB);
            }
        }
    }

    private static void placeIfAir(Blueprint ship, BlockCell cell, BlockTypeId type) {
        if (!ship.blocks().containsKey(cell)) {
            ship.set(cell, type);
        }
    }

    private static void bridge(Blueprint ship) {
        ship.set(HELM, ScenarioHulls.HELM_CONSOLE, BlockFacing.NORTH);
        ship.set(TACTICAL, ScenarioHulls.TACTICAL_CONSOLE, BlockFacing.NORTH);
        ship.set(CAPTAIN, CAPTAIN_CONSOLE, BlockFacing.NORTH);
        ship.set(OPERATIONS, OPERATIONS_CONSOLE, BlockFacing.NORTH);
        ship.set(VIEWER, VIEWSCREEN_CONSOLE, BlockFacing.NORTH);
        ship.set(SCIENCE, SCIENCE_CONSOLE, BlockFacing.EAST);
        ship.set(DAMAGE_CONTROL, ScenarioHulls.DAMAGE_CONTROL_CONSOLE, BlockFacing.EAST);
        ship.set(ENGINEERING, ScenarioHulls.ENGINEERING_CONSOLE, BlockFacing.WEST);
        ship.set(BRIDGE_VIEWPORT, VIEWPORT, BlockFacing.WEST);
        for (int x = -SCREEN_HALF_WIDTH; x <= SCREEN_HALF_WIDTH; x++) {
            for (int y = SCREEN_LOW; y <= SCREEN_HIGH; y++) {
                ship.set(new BlockCell(x, y, SCREEN_Z), VIEWSCREEN, BlockFacing.NORTH);
            }
        }
        // Bridge side windows into the blister.
        for (int z = 28; z <= 36; z++) {
            int half = halfWidthAt(z);
            for (int y = 3; y <= 5; y++) {
                ship.set(new BlockCell(-half, y, z), WINDOW);
                ship.set(new BlockCell(half, y, z), WINDOW);
            }
        }
        // Light frame over the viewscreen.
        for (int x = -SCREEN_HALF_WIDTH; x <= SCREEN_HALF_WIDTH; x++) {
            ship.set(new BlockCell(x, SCREEN_HIGH + 1, SCREEN_Z), LIGHT);
        }
    }

    private static void midships(Blueprint ship) {
        for (BlockCell door : OUTER_DOOR) {
            ship.set(door, AtmosphereTypes.PRESSURE_DOOR);
        }
        for (BlockCell door : INNER_DOOR) {
            ship.set(door, AtmosphereTypes.PRESSURE_DOOR);
        }
        ship.set(new BlockCell(-10, 1, 7), CONDUIT);
        ship.set(new BlockCell(-10, 1, 9), CONDUIT);
        // Airlock walls / deckhead so the lock reads as a room.
        for (int x = -12; x <= -10; x++) {
            BlockCell floor = new BlockCell(x, 1, 8);
            if (!floor.equals(AIRLOCK_CONTROLLER)) {
                ship.set(floor, PLATING);
            }
            ship.set(new BlockCell(x, 4, 8), WALL_PANEL);
            ship.set(new BlockCell(x, 2, 7), WALL_PANEL);
            ship.set(new BlockCell(x, 3, 7), WALL_PANEL);
            ship.set(new BlockCell(x, 2, 9), WALL_PANEL);
            ship.set(new BlockCell(x, 3, 9), WALL_PANEL);
        }
        // Deckhead conduit so both door leaves feed (same lesson as the Endeavour).
        for (BlockCell cell : List.of(new BlockCell(-13, 4, 8), new BlockCell(-12, 4, 8), new BlockCell(-11, 4, 8),
                new BlockCell(-10, 4, 8), new BlockCell(-9, 4, 8))) {
            ship.set(cell, CONDUIT);
        }
        // Controller last so no floor/wall pass can replace it.
        ship.set(AIRLOCK_CONTROLLER, AtmosphereTypes.AIRLOCK_CONTROLLER_BLOCK);
        for (BlockCell unit : LIFE_SUPPORT) {
            ship.set(unit, AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK);
        }
        for (BlockCell generator : GRAVITY_GENERATORS) {
            ship.set(generator, GravityGeneratorTypes.GENERATOR_BLOCK);
        }
    }

    private static void engineering(Blueprint ship) {
        ship.set(ENGINEERING_AFT, ScenarioHulls.ENGINEERING_CONSOLE, BlockFacing.SOUTH);
        for (BlockCell core : WARP_CORE) {
            ship.set(core, PowerTypes.REACTOR_CORE_BLOCK);
        }
        for (BlockCell cell : STORAGE) {
            ship.set(cell, PowerTypes.STORAGE_BLOCK);
        }
        ship.set(BREAKER, PowerTypes.BREAKER_BLOCK);
    }

    private static void power(Blueprint ship) {
        // Keel spine the full length, including under the stern pods.
        for (int z = STERN - 1; z <= BOW - 1; z++) {
            ship.set(new BlockCell(0, 1, z), CONDUIT);
            if (z <= ENGINEERING_BULKHEAD || z >= BRIDGE_BULKHEAD) {
                ship.set(new BlockCell(0, 5, z), CONDUIT);
            }
        }
        // Cross-branches: reactors, gravity, airlock, phasers, bridge, and lift rows.
        for (int z : new int[] {-34, -30, -24, -12, -6, 0, 8, 10, 12, 16, 24, 30, 34}) {
            int outer = Math.max(sponsonHalfAt(z), halfWidthAt(z));
            for (int x = -outer; x <= outer; x++) {
                BlockCell cell = new BlockCell(x, 1, z);
                if (cell.equals(AIRLOCK_CONTROLLER) || GRAVITY_GENERATORS.contains(cell)) {
                    continue;
                }
                ship.set(cell, CONDUIT);
            }
        }
        // Vertical feeds onto the reactor stack and breaker.
        for (int x : new int[] {-2, 0, 2}) {
            ship.set(new BlockCell(x, 1, -30), CONDUIT);
            ship.set(new BlockCell(x, 3, -30), CONDUIT);
            ship.set(new BlockCell(x, 1, -34), CONDUIT);
        }
        ship.set(new BlockCell(0, 1, -32), CONDUIT);
        ship.set(new BlockCell(0, 3, -32), CONDUIT);
        // Twin engine pods: floor run out the pylons, then up beside each main engine.
        for (int side : new int[] {-1, 1}) {
            for (int z = STERN - 1; z <= STERN + 10; z++) {
                for (int dx = 0; dx <= 8; dx++) {
                    ship.set(new BlockCell(side * dx, 1, z), CONDUIT);
                }
                ship.set(new BlockCell(side * 6, 2, z), CONDUIT);
                ship.set(new BlockCell(side * 6, 3, z), CONDUIT);
                ship.set(new BlockCell(side * 6, 4, z), CONDUIT);
                ship.set(new BlockCell(side * 7, 3, z), CONDUIT);
            }
        }
        ship.set(new BlockCell(1, 1, -8), CONDUIT);
        ship.set(new BlockCell(2, 1, -8), CONDUIT);
        ship.set(new BlockCell(-1, 1, 16), CONDUIT);
        ship.set(new BlockCell(-2, 1, 16), CONDUIT);
        for (int x = -5; x <= 5; x++) {
            ship.set(new BlockCell(x, 1, 30), CONDUIT);
            ship.set(new BlockCell(x, 1, 34), CONDUIT);
        }
        // Bow weapons sit on the spear tip — feed them from the spine.
        for (int z = 38; z <= BOW; z++) {
            ship.set(new BlockCell(0, 1, z), CONDUIT);
            ship.set(new BlockCell(0, 2, z), CONDUIT);
            ship.set(new BlockCell(-1, 1, z), CONDUIT);
        }
    }

    private static void outside(Blueprint ship) {
        ship.set(BEAM, WeaponTypes.BEAM_MOUNT_BLOCK, BlockFacing.SOUTH);
        ship.set(LAUNCHER, LauncherTypes.LAUNCHER_MOUNT_BLOCK, BlockFacing.SOUTH);
        for (BlockCell magazine : MAGAZINES) {
            ship.set(magazine, LauncherTypes.MAGAZINE_BLOCK);
        }
        ship.set(SURVEY_ARRAY, SensorTypes.SURVEY_ARRAY_BLOCK, BlockFacing.SOUTH);
        ship.set(SEARCH_ARRAY, SensorTypes.SEARCH_ARRAY_BLOCK, BlockFacing.SOUTH);
        ship.set(POINT_DEFENSE, PointDefenseTypes.MOUNT_BLOCK, BlockFacing.UP);
        ship.set(PORT_PHASER, WeaponTypes.PHASER_ARRAY_BLOCK, BlockFacing.EAST);
        ship.set(STARBOARD_PHASER, WeaponTypes.PHASER_ARRAY_BLOCK, BlockFacing.WEST);
        ship.set(AFT_PHASER, WeaponTypes.PHASER_ARRAY_BLOCK, BlockFacing.NORTH);
        ship.set(TRACTOR, TractorTypes.EMITTER_BLOCK, BlockFacing.DOWN);
        for (CameraMount camera : CAMERAS) {
            ship.set(camera.cell(), HULL_CAMERA, camera.facing());
        }
        for (BlockCell engine : MAIN_ENGINES) {
            ship.set(engine, ThrusterTypes.MAIN_ENGINE_BLOCK, BlockFacing.NORTH);
        }
        for (BlockCell engine : LIFT_ENGINES) {
            ship.set(engine, ThrusterTypes.LIFT_ENGINE_BLOCK, BlockFacing.DOWN);
        }
        for (BlockCell cell : MANEUVERING) {
            if (cell.z() >= BOW - 1) {
                ship.set(cell, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.SOUTH);
            } else if (cell.y() >= 6) {
                ship.set(cell, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.UP);
            } else if (cell.x() > 0) {
                ship.set(cell, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.EAST);
            } else {
                ship.set(cell, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.WEST);
            }
        }
        for (BlockCell emitter : List.of(FORWARD_EMITTER, AFT_EMITTER, PORT_EMITTER, STARBOARD_EMITTER,
                DORSAL_EMITTER, VENTRAL_EMITTER)) {
            ship.set(emitter, ShieldEmitterTypes.EMITTER_BLOCK);
        }
    }

    /** A hull camera site. */
    public record CameraMount(BlockCell cell, BlockFacing facing) {
    }
}
