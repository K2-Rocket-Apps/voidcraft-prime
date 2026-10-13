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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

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
 *   <li><b>Engineering</b> ({@code z = -36..-20}): six STANDARD reactor cores, storage, breaker,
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

    /**
     * Main viewscreen plane: set into the forward bridge bulkhead so Helm, Tactical and the Captain
     * look straight into a continuous five-by-four face (ADR-0083 pattern on a STANDARD hull).
     */
    public static final int SCREEN_Z = 38;
    public static final int SCREEN_HALF_WIDTH = 2;
    public static final int SCREEN_LOW = 2;
    public static final int SCREEN_HIGH = 5;

    public static final BlockCell AIRLOCK_CONTROLLER = new BlockCell(-10, 1, 8);
    public static final List<BlockCell> OUTER_DOOR = List.of(new BlockCell(-13, 2, 8), new BlockCell(-13, 3, 8));
    public static final List<BlockCell> INNER_DOOR = List.of(new BlockCell(-9, 2, 8), new BlockCell(-9, 3, 8));
    /**
     * Deckhead feed for both door leaves (Endeavour pattern): over the outer door, across the lock,
     * over the inner door, then down the aft-forward corner into the y=1 trunk so the run is not an
     * island (ADR-0016).
     */
    public static final List<BlockCell> AIRLOCK_DECKHEAD_RUN = List.of(
            new BlockCell(-13, 4, 8), new BlockCell(-12, 4, 8), new BlockCell(-11, 4, 8),
            new BlockCell(-10, 4, 8), new BlockCell(-9, 4, 8), new BlockCell(-9, 4, 7));
    public static final List<BlockCell> LIFE_SUPPORT =
            List.of(new BlockCell(6, 2, 4), new BlockCell(6, 2, 2), new BlockCell(-6, 2, 6));
    public static final List<BlockCell> GRAVITY_GENERATORS =
            List.of(new BlockCell(3, 1, -8), new BlockCell(-3, 1, 16));

    /**
     * Six STANDARD reactor cores: four on the column at {@code z = -30} and a second pair at
     * {@code z = -28}. Four at the 450 W sandbox/spawn cap could not serve every attached load once
     * the face feeds brought phasers, sensors, emitters and thrusters onto the plant (PRIORITY shed
     * left shields and sensors at 0 W). Six at 450 W is 2.7 kW — still STANDARD cores, no class change.
     */
    public static final List<BlockCell> WARP_CORE = List.of(
            new BlockCell(-2, 2, -30), new BlockCell(2, 2, -30),
            new BlockCell(-2, 4, -30), new BlockCell(2, 4, -30),
            new BlockCell(-2, 2, -28), new BlockCell(2, 2, -28));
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

    public static final int BRIDGE_BULKHEAD = 26;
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
        if (z >= 41) {
            return 1;
        }
        // Keep the viewscreen plane inside the spear skin (SCREEN_HALF_WIDTH = 2).
        if (z >= 37) {
            return 3;
        }
        if (z >= 34) {
            return 4;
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
        if (z >= 20) {
            return 7;
        }
        if (z <= -34) {
            return 5;
        }
        // Slim midships blade under a raised bridge blister.
        return 6;
    }

    /**
     * Outer half-width including the diamond sponsons.
     *
     * @param z ship-local fore/aft
     * @return cells from centreline to the outer skin
     */
    static int sponsonHalfAt(int z) {
        int body = halfWidthAt(z);
        if (z < -32 || z > 32) {
            return body;
        }
        if (z >= 6 && z <= 12) {
            return SPONSON;
        }
        if (z > 12) {
            int span = 32 - 12;
            return SPONSON - (z - 12) * (SPONSON - body) / span;
        }
        int span = 6 - (-32);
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
        cells.add(new BlockCell(-3, 6, 22));
        cells.add(new BlockCell(3, 6, 22));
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
        // Midships floor plating and outside skins punch the trunk; restore it before feeds.
        power(ship);
        engineering(ship);
        // Hardpoint feeds run last so midships/outside cannot orphan weapons, sensors or emitters
        // (ADR-0016: attached loads need a face-adjacent power node).
        feeds(ship);
        clearCommandSightline(ship);
        pruneOrphanConduits(ship);
        return ship;
    }

    /** Removes any conduit that landed in the Helm→viewscreen air volume after feed stitches. */
    private static void clearCommandSightline(Blueprint ship) {
        for (int z = BRIDGE_BULKHEAD + 1; z < SCREEN_Z; z++) {
            for (int x = -SCREEN_HALF_WIDTH; x <= SCREEN_HALF_WIDTH; x++) {
                for (int y = 2; y <= SCREEN_HIGH; y++) {
                    BlockCell cell = new BlockCell(x, y, z);
                    Blueprint.Placement placement = ship.blocks().get(cell);
                    if (placement != null && placement.type().equals(CONDUIT)) {
                        ship.clear(cell);
                    }
                }
            }
        }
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
        return ax > body && ax <= outer && z >= -32 && z <= 32;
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
        for (int z = -32; z <= 32; z++) {
            int body = halfWidthAt(z);
            int outer = sponsonHalfAt(z);
            for (int x = body + 1; x <= outer; x++) {
                for (int side : new int[] {-1, 1}) {
                    int sx = side * x;
                    int wingTop = x >= outer - 1 ? 4 : 4;
                    for (int y = 0; y <= wingTop; y++) {
                        BlockTypeId type;
                        if (y == 0 || y == 2) {
                            type = ARMOUR;
                        } else if (x == outer) {
                            type = HULL_PLATE;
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
                // Never leave pillars on the bridge sightline to the main viewscreen.
                boolean onBridgeSight = z >= BRIDGE_BULKHEAD && z < SCREEN_Z && Math.abs(x) <= SCREEN_HALF_WIDTH;
                boolean pillar = !onBridgeSight && Math.floorMod(x, 3) == 0 && Math.floorMod(z, 4) == 0;
                if (pillar) {
                    continue;
                }
                int top = roofAt(z);
                for (int y = 2; y <= top - 1; y++) {
                    // Bridge blister: clear the deck-2 slab so standing crew have headroom and a
                    // clear view of the screen. Elsewhere keep y=4 as a structural deck.
                    if (y == 4 && z < BRIDGE_BULKHEAD) {
                        continue;
                    }
                    // Narrower clear on deck 2 — leave side casemates filled.
                    if (y >= 5 && Math.abs(x) >= half - 2 && z < BRIDGE_BULKHEAD) {
                        continue;
                    }
                    ship.clear(new BlockCell(x, y, z));
                }
            }
        }
        // Force a command corridor through the spear taper: interiorPrimary fails near the tip, so
        // carve the Helm/Tactical/Captain eye-line to the screen by hand.
        for (int z = BRIDGE_BULKHEAD + 1; z < SCREEN_Z; z++) {
            for (int x = -SCREEN_HALF_WIDTH; x <= SCREEN_HALF_WIDTH; x++) {
                for (int y = 2; y <= SCREEN_HIGH; y++) {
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
                }
                // Bridge blister: no deck-2 slab — the carve already opened y=2..5 for standing crew.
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
        // Solid dorsal ridge — a continuous blade with armour shoulders for silhouette depth.
        for (int z = -30; z <= 40; z++) {
            int top = roofAt(z);
            ship.set(new BlockCell(0, top + 1, z), HULL_PLATE);
            if (z >= -20 && z <= 36) {
                ship.set(new BlockCell(-1, top + 1, z), PLATING);
                ship.set(new BlockCell(1, top + 1, z), PLATING);
            }
            if (z >= 8 && z <= 28) {
                ship.set(new BlockCell(-1, top, z), ARMOUR);
                ship.set(new BlockCell(1, top, z), ARMOUR);
            }
        }
        // Armour belt along the midships waterline — depth on the long flat flanks. Never replace
        // a conduit cell: the y=1 cross-branches are the only path out to the sponsons.
        for (int z = -28; z <= 28; z++) {
            int half = halfWidthAt(z);
            if (half < 5) {
                continue;
            }
            for (int side : new int[] {-1, 1}) {
                BlockCell skin = new BlockCell(side * half, 2, z);
                if (!ship.blocks().containsKey(skin) || !ship.blocks().get(skin).type().equals(CONDUIT)) {
                    ship.set(skin, ARMOUR);
                }
                BlockCell shoulder = new BlockCell(side * half, 3, z);
                if (!ship.blocks().containsKey(shoulder) || !ship.blocks().get(shoulder).type().equals(CONDUIT)) {
                    ship.set(shoulder, HULL_PLATE);
                }
            }
        }
        // Neck fairing where the blister steps down into the blade.
        for (int z = 20; z <= 26; z++) {
            for (int x = -5; x <= 5; x++) {
                placeIfAir(ship, new BlockCell(x, 6, z), Math.abs(x) <= 1 ? HULL_PLATE : PLATING);
            }
        }
        // Casemate shoulders only where the bridge steps down into the blade.
        for (int z = 18; z <= 24; z++) {
            int half = halfWidthAt(z);
            for (int side : new int[] {-1, 1}) {
                int x = side * half;
                ship.set(new BlockCell(x, 5, z), ARMOUR);
                ship.set(new BlockCell(x, 6, z), HULL_PLATE);
            }
        }
        // Phaser blister housings near the beam mounts.
        for (int z = 8; z <= 12; z++) {
            for (int side : new int[] {-1, 1}) {
                int x = side * SPONSON;
                for (int y = 2; y <= 4; y++) {
                    ship.set(new BlockCell(x, y, z), ARMOUR);
                    ship.set(new BlockCell(side * (SPONSON - 1), y, z), HULL_PLATE);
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
        // Command deck floor: dark plate under the stations. Leave the keel conduit spine and the
        // cross-branches at y=1 alone — they are the only feed into the blister.
        for (int z = BRIDGE_BULKHEAD + 1; z < SCREEN_Z; z++) {
            for (int x = -halfWidthAt(z) + 1; x <= halfWidthAt(z) - 1; x++) {
                if (x == 0) {
                    continue;
                }
                BlockCell cell = new BlockCell(x, 1, z);
                if (ship.blocks().containsKey(cell) && ship.blocks().get(cell).type().equals(CONDUIT)) {
                    continue;
                }
                ship.set(cell, HULL_PLATE);
            }
        }
        for (int x = -SCREEN_HALF_WIDTH; x <= SCREEN_HALF_WIDTH; x++) {
            for (int y = SCREEN_LOW; y <= SCREEN_HIGH; y++) {
                ship.set(new BlockCell(x, y, SCREEN_Z), VIEWSCREEN, BlockFacing.NORTH);
            }
        }
        // Screen bezel: hull plate either side, light lintel, so the face reads as a viewscreen
        // rather than a hole in the spear.
        for (int y = SCREEN_LOW; y <= SCREEN_HIGH; y++) {
            ship.set(new BlockCell(-(SCREEN_HALF_WIDTH + 1), y, SCREEN_Z), HULL_PLATE);
            ship.set(new BlockCell(SCREEN_HALF_WIDTH + 1, y, SCREEN_Z), HULL_PLATE);
        }
        for (int x = -SCREEN_HALF_WIDTH; x <= SCREEN_HALF_WIDTH; x++) {
            ship.set(new BlockCell(x, SCREEN_HIGH + 1, SCREEN_Z), LIGHT);
            if (x != 0 && x != -1) {
                ship.set(new BlockCell(x, SCREEN_LOW - 1, SCREEN_Z), HULL_PLATE);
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
        // Deckhead lights over Helm, Tactical and the Captain.
        for (int z : new int[] {34, 32, 30}) {
            placeIfAir(ship, new BlockCell(-3, 6, z), LIGHT);
            placeIfAir(ship, new BlockCell(3, 6, z), LIGHT);
            placeIfAir(ship, new BlockCell(0, 7, z), LIGHT);
        }
    }

    private static void midships(Blueprint ship) {
        for (BlockCell door : OUTER_DOOR) {
            ship.set(door, AtmosphereTypes.PRESSURE_DOOR);
        }
        for (BlockCell door : INNER_DOOR) {
            ship.set(door, AtmosphereTypes.PRESSURE_DOOR);
        }
        // Airlock walls so the lock reads as a room. Never replace the y=1 cross-branch with
        // plating — that was severing the sponson trunk into gen=0 islands.
        for (int x = -12; x <= -10; x++) {
            BlockCell floor = new BlockCell(x, 1, 8);
            if (!floor.equals(AIRLOCK_CONTROLLER) && !isPowerNode(ship, floor)) {
                ship.set(floor, PLATING);
            }
            ship.set(new BlockCell(x, 2, 7), WALL_PANEL);
            ship.set(new BlockCell(x, 3, 7), WALL_PANEL);
            ship.set(new BlockCell(x, 2, 9), WALL_PANEL);
            ship.set(new BlockCell(x, 3, 9), WALL_PANEL);
        }
        // Deckhead + corner riser into the y=1 trunk (both door leaves need their own face feed).
        for (BlockCell cell : AIRLOCK_DECKHEAD_RUN) {
            ship.set(cell, CONDUIT);
        }
        for (int y = 1; y <= 4; y++) {
            ship.set(new BlockCell(-9, y, 7), CONDUIT);
        }
        for (int x = -13; x <= -9; x++) {
            ship.set(new BlockCell(x, 1, 8), CONDUIT);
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
        // Vertical feeds onto the reactor stacks and breaker.
        for (int z : new int[] {-30, -28}) {
            for (int x : new int[] {-2, 0, 2}) {
                ship.set(new BlockCell(x, 1, z), CONDUIT);
                ship.set(new BlockCell(x, 3, z), CONDUIT);
            }
        }
        for (int x : new int[] {-2, 0, 2}) {
            ship.set(new BlockCell(x, 1, -34), CONDUIT);
        }
        ship.set(new BlockCell(0, 1, -32), CONDUIT);
        ship.set(new BlockCell(0, 3, -32), CONDUIT);
        // Cross-branch through the second reactor pair.
        for (int x = -2; x <= 2; x++) {
            ship.set(new BlockCell(x, 1, -28), CONDUIT);
        }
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
        // Bow weapons sit on the spear tip — feed them from the spine. Never write y=2 on the
        // viewscreen plane: that punch-through made the main screen unreadable from the bridge.
        for (int z = SCREEN_Z + 1; z <= BOW; z++) {
            ship.set(new BlockCell(0, 1, z), CONDUIT);
            ship.set(new BlockCell(0, 2, z), CONDUIT);
            ship.set(new BlockCell(-1, 1, z), CONDUIT);
        }
        ship.set(new BlockCell(0, 1, SCREEN_Z), CONDUIT);
        ship.set(new BlockCell(-1, 1, SCREEN_Z), CONDUIT);
    }

    /**
     * Face feeds for every attached load placed by {@link #outside()} / {@link #midships()}.
     * Runs last so later placement passes cannot leave a hardpoint two cells from the trunk.
     *
     * <p>Every riser is continuous from the keel spine at {@code y = 1}: a conduit at {@code y = 5}
     * with a gap at {@code y = 2..4} is an island and looks face-adjacent in a static scan but
     * carries no generation (ADR-0016).
     */
    private static void feeds(Blueprint ship) {
        // Port / starboard phaser banks: climb the sponson wall onto the array face (y=3).
        for (int side : new int[] {-1, 1}) {
            int outer = side * SPONSON;
            int inner = side * (SPONSON - 1);
            for (int y = 1; y <= 3; y++) {
                ship.set(new BlockCell(inner, y, 10), CONDUIT);
            }
            ship.set(new BlockCell(outer, 2, 10), CONDUIT);
        }
        // Aft phaser + aft emitter: unbroken climb from the keel, then a stair of conduits on the
        // next stern row so the emitter cell (which replaces the climb at y=5) stays on the plant.
        for (int y = 1; y <= 3; y++) {
            ship.set(new BlockCell(0, y, STERN - 1), CONDUIT);
        }
        for (int y = 1; y <= 5; y++) {
            ship.set(new BlockCell(0, y, STERN), CONDUIT);
        }
        ship.set(new BlockCell(0, 6, STERN - 1), CONDUIT);
        // Sensors on the blister roof: climb at x=3 (inboard of the blister windows at ±half),
        // then across the roof. Never the command centerline — that blocked the viewscreen live.
        for (int x = 0; x <= 3; x++) {
            placeFeed(ship, new BlockCell(x, 1, 34));
        }
        for (int y = 1; y <= 8; y++) {
            placeFeed(ship, new BlockCell(3, y, 34));
        }
        for (int x = 3; x >= -1; x--) {
            placeFeed(ship, new BlockCell(x, 7, 34));
            placeFeed(ship, new BlockCell(x, 8, 34));
        }
        // Re-assert after bridge() lights / windows cannot leave the arrays dark.
        placeFeed(ship, new BlockCell(-1, 7, 34));
        placeFeed(ship, new BlockCell(1, 7, 34));
        placeFeed(ship, new BlockCell(0, 7, 34));
        placeFeed(ship, new BlockCell(0, 8, 34));
        // Point defense and dorsal emitter / camera on the ridge.
        for (int z : new int[] {4, 8, 14}) {
            for (int y = 1; y <= 8; y++) {
                ship.set(new BlockCell(0, y, z), CONDUIT);
            }
        }
        ship.set(new BlockCell(0, 9, 8), CONDUIT);
        // Side shield emitters: spur from the keel at z=-4 (power() has no cross-branch there).
        for (int side : new int[] {-1, 1}) {
            for (int x = 0; x <= SPONSON; x++) {
                ship.set(new BlockCell(side * x, 1, -4), CONDUIT);
            }
            ship.set(new BlockCell(side * (SPONSON - 1), 2, -4), CONDUIT);
            ship.set(new BlockCell(side * SPONSON, 2, -4), CONDUIT);
        }
        // Forward emitter beside the bow beam.
        for (int y = 1; y <= 3; y++) {
            ship.set(new BlockCell(1, y, BOW), CONDUIT);
        }
        ship.set(new BlockCell(1, 3, BOW - 1), CONDUIT);
        // Every hardpoint gets an unbroken keel path. Specialized climbs above are not enough when
        // a spur sits on a z-row with no cross-branch (life support at z=2/4) or a y=5 island
        // between the bulkheads (dorsal thrusters) — those look adjacent and still carry no gen.
        for (BlockCell cell : LIFE_SUPPORT) {
            stitchToKeel(ship, cell);
        }
        for (BlockCell cell : GRAVITY_GENERATORS) {
            stitchToKeel(ship, cell);
        }
        for (BlockCell cell : LIFT_ENGINES) {
            stitchToKeel(ship, cell);
        }
        for (BlockCell cell : MANEUVERING) {
            stitchToKeel(ship, cell);
        }
        for (BlockCell cell : MAIN_ENGINES) {
            stitchToKeel(ship, cell);
        }
        for (CameraMount camera : CAMERAS) {
            stitchToKeel(ship, camera.cell());
        }
        stitchToKeel(ship, TRACTOR);
        stitchToKeel(ship, BEAM);
        stitchToKeel(ship, LAUNCHER);
        stitchToKeel(ship, POINT_DEFENSE);
        stitchToKeel(ship, PORT_PHASER);
        stitchToKeel(ship, STARBOARD_PHASER);
        stitchToKeel(ship, AFT_PHASER);
        stitchToKeel(ship, SURVEY_ARRAY);
        stitchToKeel(ship, SEARCH_ARRAY);
        for (BlockCell emitter : List.of(FORWARD_EMITTER, AFT_EMITTER, PORT_EMITTER, STARBOARD_EMITTER,
                DORSAL_EMITTER, VENTRAL_EMITTER)) {
            stitchToKeel(ship, emitter);
        }
        // Re-assert the viewscreen after every feed pass — nothing may punch through it.
        for (int x = -SCREEN_HALF_WIDTH; x <= SCREEN_HALF_WIDTH; x++) {
            for (int y = SCREEN_LOW; y <= SCREEN_HIGH; y++) {
                ship.set(new BlockCell(x, y, SCREEN_Z), VIEWSCREEN, BlockFacing.NORTH);
            }
        }
        // Re-assert hardpoints that feeds must touch but never replace.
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
        for (BlockCell unit : LIFE_SUPPORT) {
            ship.set(unit, AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK);
        }
        for (BlockCell generator : GRAVITY_GENERATORS) {
            ship.set(generator, GravityGeneratorTypes.GENERATOR_BLOCK);
        }
        for (BlockCell door : OUTER_DOOR) {
            ship.set(door, AtmosphereTypes.PRESSURE_DOOR);
        }
        for (BlockCell door : INNER_DOOR) {
            ship.set(door, AtmosphereTypes.PRESSURE_DOOR);
        }
        for (BlockCell cell : AIRLOCK_DECKHEAD_RUN) {
            ship.set(cell, CONDUIT);
        }
        for (int y = 1; y <= 4; y++) {
            ship.set(new BlockCell(-9, y, 7), CONDUIT);
        }
        for (int x = -13; x <= -9; x++) {
            if (!new BlockCell(x, 1, 8).equals(AIRLOCK_CONTROLLER)) {
                ship.set(new BlockCell(x, 1, 8), CONDUIT);
            }
        }
        ship.set(AIRLOCK_CONTROLLER, AtmosphereTypes.AIRLOCK_CONTROLLER_BLOCK);
        // Bridge consoles and the screen frame lights again — feeds must not bury the command deck.
        bridge(ship);
        // bridge() windows/lights can overwrite the sensor wall climb; put the roof feed back.
        for (int y = 1; y <= 8; y++) {
            placeFeed(ship, new BlockCell(3, y, 34));
        }
        for (int x = 3; x >= -1; x--) {
            placeFeed(ship, new BlockCell(x, 7, 34));
            placeFeed(ship, new BlockCell(x, 8, 34));
        }
        ship.set(SURVEY_ARRAY, SensorTypes.SURVEY_ARRAY_BLOCK, BlockFacing.SOUTH);
        ship.set(SEARCH_ARRAY, SensorTypes.SEARCH_ARRAY_BLOCK, BlockFacing.SOUTH);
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
        for (BlockCell door : OUTER_DOOR) {
            ship.set(door, AtmosphereTypes.PRESSURE_DOOR);
        }
        for (BlockCell door : INNER_DOOR) {
            ship.set(door, AtmosphereTypes.PRESSURE_DOOR);
        }
        for (BlockCell cell : AIRLOCK_DECKHEAD_RUN) {
            ship.set(cell, CONDUIT);
        }
        for (int y = 1; y <= 4; y++) {
            ship.set(new BlockCell(-9, y, 7), CONDUIT);
        }
        for (int x = -13; x <= -9; x++) {
            if (!new BlockCell(x, 1, 8).equals(AIRLOCK_CONTROLLER)) {
                ship.set(new BlockCell(x, 1, 8), CONDUIT);
            }
        }
        ship.set(AIRLOCK_CONTROLLER, AtmosphereTypes.AIRLOCK_CONTROLLER_BLOCK);
    }

    /**
     * Lays an unbroken conduit path from the keel spine to a face-adjacent cell of {@code load}.
     * Floor run first (x then z as needed), then a vertical climb — never a floating y=5 spur.
     *
     * @param ship the blueprint
     * @param load the attached load cell (not overwritten here)
     */
    private static void stitchToKeel(Blueprint ship, BlockCell load) {
        int spineZ = Math.max(STERN - 1, Math.min(BOW - 1, load.z()));
        placeFeed(ship, new BlockCell(0, 1, spineZ));
        placeFeed(ship, new BlockCell(0, 2, spineZ));
        int zStep = Integer.compare(load.z(), spineZ);
        for (int z = spineZ; z != load.z(); z += zStep) {
            placeFeed(ship, new BlockCell(0, 1, z + zStep));
            placeFeed(ship, new BlockCell(0, 2, z + zStep));
        }
        placeFeed(ship, new BlockCell(0, 1, load.z()));
        placeFeed(ship, new BlockCell(0, 2, load.z()));
        int xStep = Integer.compare(load.x(), 0);
        if (xStep != 0) {
            for (int x = xStep; x != load.x(); x += xStep) {
                placeFeed(ship, new BlockCell(x, 1, load.z()));
                // y=2 bypass: lift engines and other y=1 loads sit on the floor run and would
                // otherwise break face-adjacency through their own cells. If y=2 is a reserved
                // hardpoint (e.g. life support), step up to y=3 so the run stays continuous.
                BlockCell bypass = new BlockCell(x, 2, load.z());
                if (reservedHardpoint(bypass)) {
                    placeFeed(ship, new BlockCell(x, 3, load.z()));
                    placeFeed(ship, new BlockCell(x - xStep, 3, load.z()));
                    placeFeed(ship, new BlockCell(x + xStep, 3, load.z()));
                    placeFeed(ship, new BlockCell(x, 2, load.z() + 1));
                    placeFeed(ship, new BlockCell(x, 2, load.z() - 1));
                } else {
                    placeFeed(ship, bypass);
                }
            }
        }
        if (load.y() > 1) {
            placeFeed(ship, new BlockCell(load.x(), 1, load.z()));
            // Climb beside the command corridor when the load sits on the bridge centerline.
            int climbX = load.x();
            if (inCommandSightline(new BlockCell(0, 3, load.z())) && Math.abs(load.x()) <= SCREEN_HALF_WIDTH) {
                climbX = load.x() >= 0 ? 4 : -4;
                for (int x = 0; x != climbX; x += Integer.compare(climbX, 0)) {
                    placeFeed(ship, new BlockCell(x + Integer.compare(climbX, 0), 1, load.z()));
                }
            }
            placeFeed(ship, new BlockCell(climbX, 2, load.z()));
            for (int y = 2; y < load.y(); y++) {
                placeFeed(ship, new BlockCell(climbX, y, load.z()));
            }
            placeFeed(ship, new BlockCell(load.x(), load.y() - 1, load.z()));
            if (climbX != load.x()) {
                for (int x = climbX; x != load.x(); x += Integer.compare(load.x(), climbX)) {
                    placeFeed(ship, new BlockCell(x + Integer.compare(load.x(), climbX), load.y() - 1, load.z()));
                }
            }
            // Outboard face feed for skin-mounted loads (hull cameras at |x| = SPONSON+1).
            placeFeed(ship, new BlockCell(load.x() - xStep, load.y(), load.z()));
        } else {
            // Floor load: feed from above so the load cell itself is never the only bridge.
            placeFeed(ship, new BlockCell(load.x(), 2, load.z()));
        }
    }

    /**
     * Places a conduit feed cell without overwriting reactors, storage, breakers, the viewscreen,
     * or other hardpoints that must remain their authored block type.
     */
    private static void placeFeed(Blueprint ship, BlockCell cell) {
        if (reservedHardpoint(cell)) {
            return;
        }
        if (cell.z() == SCREEN_Z && Math.abs(cell.x()) <= SCREEN_HALF_WIDTH
                && cell.y() >= SCREEN_LOW && cell.y() <= SCREEN_HIGH) {
            return;
        }
        // Keep the command sightline air — y=1 keel under the deck is fine.
        if (inCommandSightline(cell)) {
            return;
        }
        ship.set(cell, CONDUIT);
    }

    /** Standing eye-line from Helm/Tactical/Captain to the main viewscreen. */
    private static boolean inCommandSightline(BlockCell cell) {
        return cell.z() > BRIDGE_BULKHEAD && cell.z() < SCREEN_Z
                && Math.abs(cell.x()) <= SCREEN_HALF_WIDTH
                && cell.y() >= 2 && cell.y() <= SCREEN_HIGH;
    }

    private static boolean reservedHardpoint(BlockCell cell) {
        if (WARP_CORE.contains(cell) || STORAGE.contains(cell) || cell.equals(BREAKER)
                || cell.equals(AIRLOCK_CONTROLLER) || GRAVITY_GENERATORS.contains(cell)
                || LIFE_SUPPORT.contains(cell) || LIFT_ENGINES.contains(cell)
                || MANEUVERING.contains(cell) || MAIN_ENGINES.contains(cell)
                || cell.equals(TRACTOR) || cell.equals(BEAM) || cell.equals(LAUNCHER)
                || MAGAZINES.contains(cell) || cell.equals(POINT_DEFENSE)
                || cell.equals(PORT_PHASER) || cell.equals(STARBOARD_PHASER) || cell.equals(AFT_PHASER)
                || cell.equals(SURVEY_ARRAY) || cell.equals(SEARCH_ARRAY)
                || cell.equals(FORWARD_EMITTER) || cell.equals(AFT_EMITTER)
                || cell.equals(PORT_EMITTER) || cell.equals(STARBOARD_EMITTER)
                || cell.equals(DORSAL_EMITTER) || cell.equals(VENTRAL_EMITTER)) {
            return true;
        }
        for (CameraMount camera : CAMERAS) {
            if (camera.cell().equals(cell)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Drops conduit cells that have no face-path to a reactor. Midships/outside can leave gen=0
     * islands that lint reports as {@code power.network_no_generator}; attached loads on those
     * islands would also be dark. Production face-adjacency (ADR-0016) is the rule.
     *
     * @param ship the finished blueprint
     */
    private static void pruneOrphanConduits(Blueprint ship) {
        Set<BlockCell> graph = new HashSet<>();
        for (var entry : ship.blocks().entrySet()) {
            if (isPowerNodeType(entry.getValue().type())) {
                graph.add(entry.getKey());
            }
        }
        ArrayDeque<BlockCell> queue = new ArrayDeque<>();
        Set<BlockCell> reachable = new HashSet<>();
        for (BlockCell core : WARP_CORE) {
            if (graph.contains(core)) {
                queue.add(core);
                reachable.add(core);
            }
        }
        int[][] offs = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        while (!queue.isEmpty()) {
            BlockCell cell = queue.removeFirst();
            for (int[] o : offs) {
                BlockCell next = new BlockCell(cell.x() + o[0], cell.y() + o[1], cell.z() + o[2]);
                if (graph.contains(next) && reachable.add(next)) {
                    queue.add(next);
                }
            }
        }
        List<BlockCell> orphans = new ArrayList<>();
        for (BlockCell cell : graph) {
            if (!reachable.contains(cell)
                    && ship.blocks().get(cell).type().equals(CONDUIT)) {
                orphans.add(cell);
            }
        }
        for (BlockCell orphan : orphans) {
            // Floor-height orphans become plating so the deck stays solid; others open to air.
            if (orphan.y() == 1) {
                ship.set(orphan, PLATING);
            } else {
                ship.clear(orphan);
            }
        }
    }

    private static boolean isPowerNode(Blueprint ship, BlockCell cell) {
        Blueprint.Placement placement = ship.blocks().get(cell);
        return placement != null && isPowerNodeType(placement.type());
    }

    private static boolean isPowerNodeType(BlockTypeId type) {
        return type.equals(CONDUIT)
                || type.equals(PowerTypes.REACTOR_CORE_BLOCK)
                || type.equals(PowerTypes.GENERATOR_BLOCK)
                || type.equals(PowerTypes.STORAGE_BLOCK)
                || type.equals(PowerTypes.BREAKER_BLOCK)
                || type.equals(PowerTypes.CONSUMER_BLOCK);
    }

    /** A hull camera site. */
    public record CameraMount(BlockCell cell, BlockFacing facing) {
    }
}
