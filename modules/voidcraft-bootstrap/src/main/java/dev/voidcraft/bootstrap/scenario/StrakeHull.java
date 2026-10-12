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
 * a flat-keeled swept wedge with a dorsal spine and twin flank sponsons, hand-authored as ordinary
 * blocks. Every console, reactor, emitter, engine, mount, array, door and life-support unit is an
 * ordinary STANDARD block; production discovery authors each component from it.
 *
 * <p>Coordinates are relative to the assembler plate's centre: {@code y = 0} is the plate layer,
 * {@code +Z} is the bow, {@code +X} port, {@code +Y} up (ADR-0062). Deck 1's floor is {@code y = 1};
 * Deck 2's floor is {@code y = 5}.
 *
 * <ul>
 *   <li><b>Bridge</b> ({@code z = 28..38}): Helm and Tactical facing the main viewscreen; Captain,
 *       Operations and the viewscreen console behind; Science and Damage Control to starboard;
 *       Engineering and a viewport to port.
 *   <li><b>Midships</b>: starboard airlock, life support, gravity generators, power trunk.
 *   <li><b>Engineering</b> ({@code z = -36..-20}): four STANDARD reactor cores, storage, breaker,
 *       second Engineering console.
 *   <li><b>Outside</b>: STANDARD phaser arrays on each beam, bow beam and launcher, dorsal PD,
 *       STANDARD tractor under the keel, six face shield emitters, main/lift/maneuvering thrusters,
 *       hull cameras on six faces.
 * </ul>
 */
public final class StrakeHull {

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
    static final BlockTypeId VIEWSCREEN_CONSOLE = new BlockTypeId("voidcraft", "viewscreen_console");
    static final BlockTypeId OPERATIONS_CONSOLE = new BlockTypeId("voidcraft", "operations_console");

    /** Bow wall of the primary hull. */
    public static final int BOW = 44;
    /** Stern wall. */
    public static final int STERN = -44;
    /** Roof of the primary hull. */
    public static final int ROOF = 8;
    /** Half-width at midships before sponsons. */
    public static final int HALF_WIDTH = 8;
    /** Sponson half-width (outer face). */
    public static final int SPONSON = 12;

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

    public static final int SCREEN_Z = BOW;
    public static final int SCREEN_HALF_WIDTH = 3;
    public static final int SCREEN_LOW = 2;
    public static final int SCREEN_HIGH = 5;

    public static final BlockCell AIRLOCK_CONTROLLER = new BlockCell(-9, 1, 8);
    public static final List<BlockCell> OUTER_DOOR = List.of(new BlockCell(-12, 2, 8), new BlockCell(-12, 3, 8));
    public static final List<BlockCell> INNER_DOOR = List.of(new BlockCell(-8, 2, 8), new BlockCell(-8, 3, 8));
    public static final List<BlockCell> LIFE_SUPPORT =
            List.of(new BlockCell(6, 2, 4), new BlockCell(6, 2, 2), new BlockCell(-6, 6, 0));
    public static final List<BlockCell> GRAVITY_GENERATORS =
            List.of(new BlockCell(3, 1, -8), new BlockCell(-3, 1, 16));

    public static final List<BlockCell> WARP_CORE = List.of(new BlockCell(-2, 2, -30), new BlockCell(2, 2, -30),
            new BlockCell(-2, 4, -30), new BlockCell(2, 4, -30));
    public static final List<BlockCell> STORAGE =
            List.of(new BlockCell(-2, 2, -34), new BlockCell(2, 2, -34), new BlockCell(0, 2, -34));
    public static final BlockCell BREAKER = new BlockCell(0, 2, -32);

    public static final BlockCell BEAM = new BlockCell(0, 3, BOW + 2);
    public static final BlockCell LAUNCHER = new BlockCell(-2, 3, BOW);
    public static final List<BlockCell> MAGAZINES = List.of(new BlockCell(-2, 3, BOW - 1), new BlockCell(-2, 2, BOW));
    public static final BlockCell SURVEY_ARRAY = new BlockCell(-1, 7, 36);
    public static final BlockCell SEARCH_ARRAY = new BlockCell(1, 7, 36);
    public static final BlockCell POINT_DEFENSE = new BlockCell(0, ROOF + 1, 0);
    public static final BlockCell PORT_PHASER = new BlockCell(SPONSON, 4, 10);
    public static final BlockCell STARBOARD_PHASER = new BlockCell(-SPONSON, 4, 10);
    public static final BlockCell AFT_PHASER = new BlockCell(0, 4, STERN - 1);
    public static final BlockCell TRACTOR = new BlockCell(0, 0, -6);

    public static final List<BlockCell> MAIN_ENGINES = List.of(new BlockCell(-4, 2, STERN - 1),
            new BlockCell(4, 2, STERN - 1), new BlockCell(-4, 4, STERN - 1), new BlockCell(4, 4, STERN - 1),
            new BlockCell(-2, 3, STERN - 1), new BlockCell(2, 3, STERN - 1));
    public static final List<BlockCell> LIFT_ENGINES = liftEngines();
    public static final List<BlockCell> MANEUVERING = maneuvering();

    public static final BlockCell FORWARD_EMITTER = new BlockCell(2, 3, BOW + 1);
    public static final BlockCell AFT_EMITTER = new BlockCell(0, 5, STERN - 1);
    public static final BlockCell PORT_EMITTER = new BlockCell(SPONSON, 3, -4);
    public static final BlockCell STARBOARD_EMITTER = new BlockCell(-SPONSON, 3, -4);
    public static final BlockCell DORSAL_EMITTER = new BlockCell(0, ROOF + 1, 12);
    public static final BlockCell VENTRAL_EMITTER = new BlockCell(0, 0, 12);

    public static final List<CameraMount> CAMERAS = List.of(
            new CameraMount(new BlockCell(0, 4, BOW + 3), BlockFacing.SOUTH),
            new CameraMount(new BlockCell(0, 4, STERN - 2), BlockFacing.NORTH),
            new CameraMount(new BlockCell(SPONSON + 1, 3, 0), BlockFacing.EAST),
            new CameraMount(new BlockCell(-(SPONSON + 1), 3, 0), BlockFacing.WEST),
            new CameraMount(new BlockCell(0, ROOF + 2, 6), BlockFacing.UP),
            new CameraMount(new BlockCell(0, 0, 6), BlockFacing.DOWN));

    /** Console count announced after build (bridge + aft engineering). */
    public static final int CONSOLES = 10;

    private StrakeHull() {
    }

    /**
     * Half-width of the primary wedge at {@code z}, before sponsons.
     *
     * @param z ship-local fore/aft
     * @return cells from centreline to skin
     */
    static int halfWidthAt(int z) {
        if (z >= 30) {
            return 4 + (BOW - z) / 4;
        }
        if (z <= -30) {
            return 6 + (z - STERN) / 6;
        }
        return HALF_WIDTH;
    }

    private static List<BlockCell> liftEngines() {
        List<BlockCell> cells = new ArrayList<>();
        for (int z : new int[] {-24, -12, 0, 12, 24}) {
            for (int x : new int[] {-6, -3, 3, 6}) {
                cells.add(new BlockCell(x, 1, z));
            }
        }
        return List.copyOf(cells);
    }

    private static List<BlockCell> maneuvering() {
        List<BlockCell> cells = new ArrayList<>();
        for (int z : new int[] {32, 16, -16, -32}) {
            cells.add(new BlockCell(SPONSON, 3, z));
            cells.add(new BlockCell(-SPONSON, 3, z));
        }
        cells.add(new BlockCell(-4, 3, BOW + 1));
        cells.add(new BlockCell(4, 3, BOW + 1));
        cells.add(new BlockCell(-3, 6, 0));
        cells.add(new BlockCell(3, 6, 0));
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
        decks(ship);
        spine(ship);
        sponsons(ship);
        bridge(ship);
        engineering(ship);
        // Power trunk last among structure fills so midships systems are not overwritten by conduit.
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

    private static void hull(Blueprint ship) {
        for (int z = STERN; z <= BOW; z++) {
            int half = halfWidthAt(z);
            for (int x = -half; x <= half; x++) {
                ship.set(new BlockCell(x, 0, z), HULL_PLATE);
                ship.set(new BlockCell(x, 1, z), PLATING);
                ship.set(new BlockCell(x, ROOF, z), Math.abs(x) == half ? HULL_PLATE : PLATING);
                for (int y = 2; y < ROOF; y++) {
                    if (Math.abs(x) == half) {
                        ship.set(new BlockCell(x, y, z), y % 2 == 0 ? PLATING : RIB);
                    }
                }
            }
            if (z == STERN || z == BOW) {
                for (int x = -half; x <= half; x++) {
                    for (int y = 2; y < ROOF; y++) {
                        ship.set(new BlockCell(x, y, z), PLATING);
                    }
                }
            }
        }
    }

    private static void decks(Blueprint ship) {
        for (int z = STERN + 1; z <= BOW - 1; z++) {
            int half = halfWidthAt(z) - 1;
            for (int x = -half; x <= half; x++) {
                ship.set(new BlockCell(x, 4, z), WALL_PANEL);
                if (x == 0 && z % 4 == 0) {
                    ship.set(new BlockCell(x, 3, z), LIGHT);
                    ship.set(new BlockCell(x, 7, z), LIGHT);
                }
            }
            if (z % 8 == 0 && z != 0) {
                for (int x = -half; x <= half; x++) {
                    if (Math.abs(x) <= 1) {
                        continue;
                    }
                    ship.set(new BlockCell(x, 2, z), WALL_PANEL);
                    ship.set(new BlockCell(x, 3, z), WALL_PANEL);
                    ship.set(new BlockCell(x, 5, z), WALL_PANEL);
                    ship.set(new BlockCell(x, 6, z), WALL_PANEL);
                }
            }
        }
    }

    private static void spine(Blueprint ship) {
        for (int z = STERN; z <= BOW; z++) {
            ship.set(new BlockCell(0, ROOF + 1, z), HULL_PLATE);
            if (z % 2 == 0) {
                ship.set(new BlockCell(0, ROOF + 2, z), RIB);
            }
        }
    }

    private static void sponsons(Blueprint ship) {
        for (int z = -32; z <= 32; z++) {
            for (int side : new int[] {-1, 1}) {
                for (int x = HALF_WIDTH + 1; x <= SPONSON; x++) {
                    int sx = side * x;
                    ship.set(new BlockCell(sx, 0, z), HULL_PLATE);
                    ship.set(new BlockCell(sx, 1, z), PLATING);
                    ship.set(new BlockCell(sx, 5, z), PLATING);
                    if (x == SPONSON || z == -32 || z == 32) {
                        for (int y = 2; y <= 4; y++) {
                            ship.set(new BlockCell(sx, y, z), PLATING);
                        }
                    }
                }
            }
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
        for (int z = 28; z <= 36; z++) {
            for (int y = 3; y <= 4; y++) {
                ship.set(new BlockCell(-halfWidthAt(z), y, z), WINDOW);
                ship.set(new BlockCell(halfWidthAt(z), y, z), WINDOW);
            }
        }
    }

    private static void midships(Blueprint ship) {
        for (BlockCell door : OUTER_DOOR) {
            ship.set(door, AtmosphereTypes.PRESSURE_DOOR);
        }
        for (BlockCell door : INNER_DOOR) {
            ship.set(door, AtmosphereTypes.PRESSURE_DOOR);
        }
        ship.set(AIRLOCK_CONTROLLER, AtmosphereTypes.AIRLOCK_CONTROLLER_BLOCK);
        // Feed the controller from the midships cross-branch without replacing it.
        ship.set(new BlockCell(-9, 1, 7), CONDUIT);
        ship.set(new BlockCell(-9, 1, 9), CONDUIT);
        for (int x = -11; x <= -9; x++) {
            for (int y = 2; y <= 3; y++) {
                for (int z = 7; z <= 9; z++) {
                    if (x == -11 || z == 7 || z == 9) {
                        ship.set(new BlockCell(x, y, z), WALL_PANEL);
                    }
                }
            }
        }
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
        // Spine conduit from bow systems through engineering.
        for (int z = STERN + 2; z <= BOW - 2; z++) {
            ship.set(new BlockCell(0, 1, z), CONDUIT);
            ship.set(new BlockCell(0, 5, z), CONDUIT);
        }
        // Cross branches to sponson gear; leave the airlock controller cell and gravity cells clear —
        // midships() places those after this pass.
        for (int z : new int[] {-30, -6, 8, 10, 34}) {
            for (int x = -SPONSON; x <= SPONSON; x++) {
                BlockCell cell = new BlockCell(x, 1, z);
                if (cell.equals(AIRLOCK_CONTROLLER) || GRAVITY_GENERATORS.contains(cell)) {
                    continue;
                }
                ship.set(cell, CONDUIT);
            }
        }
        // Feed gravity from the spine without replacing the generators.
        ship.set(new BlockCell(1, 1, -8), CONDUIT);
        ship.set(new BlockCell(2, 1, -8), CONDUIT);
        ship.set(new BlockCell(-1, 1, 16), CONDUIT);
        ship.set(new BlockCell(-2, 1, 16), CONDUIT);
        // Feed the bridge consoles.
        for (int x = -5; x <= 5; x++) {
            ship.set(new BlockCell(x, 1, 30), CONDUIT);
            ship.set(new BlockCell(x, 1, 34), CONDUIT);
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
            if (cell.z() >= BOW) {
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
        // Landing skids.
        for (int x : new int[] {-5, 5}) {
            for (int z : new int[] {-20, 0, 20}) {
                ship.set(new BlockCell(x, 0, z), HULL_PLATE);
            }
        }
    }

    /** A hull camera site. */
    public record CameraMount(BlockCell cell, BlockFacing facing) {
    }
}
