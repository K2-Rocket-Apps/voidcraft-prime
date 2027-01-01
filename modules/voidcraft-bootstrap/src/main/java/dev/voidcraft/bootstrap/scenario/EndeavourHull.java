package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.computer.ComputerCoreTypes;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.sensor.WarpScannerTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.ArrayList;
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
 * ship stands on, {@code +Z} is the bow, {@code +X} port, {@code +Y} up (right-handed: facing the bow,
 * port is on your left; ADR-0062). Deck 1's floor is
 * {@code y = 1}, so people stand in {@code y = 2..3}.
 *
 * <ul>
 *   <li><b>Bridge</b> ({@code z = 10..18}, four cells of headroom): a nine-by-four main viewscreen that
 *       is the front wall itself, deck to deckhead and side to side, backed by the nose (ADR-0083); Helm
 *       and Tactical facing it; the Captain's console behind them on the
 *       centreline with the viewscreen console on one side of it and the Operations console (her tractor
 *       beams, ADR-0119) on the other; Science and Damage Control to starboard;
 *       Engineering, the Computer Station (ADR-0136 D3) and an instrument viewport to port; windows down both
 *       sides.
 *   <li><b>Midships</b> ({@code z = 1..8}): the starboard airlock — a two-by-two lock between an outer
 *       and an inner pressure door, with its controller in the lock's deck — and two life-support units
 *       on the port side.
 *   <li><b>Engineering</b> ({@code z = -14..-1}): a two-core warp core round a conduit column, the
 *       storage bank behind a breaker, a second Engineering console, and the ship computer's core (ADR-0136
 *       D2) against the port wall on the {@code z = -4} branch.
 *   <li><b>Outside</b>: a tapered nose carrying the beam turret, the torpedo launcher and its two
 *       magazines and both sensor arrays; a hull camera on each of her six faces (ADR-0078), each
 *       where none of her is in its picture and nothing fires through it; four main engines aft; twenty-four lift
 *       engines in her keel that carry her weight and let her lift straight off her pad; four main
 *       engines on her spine that push her down (a climb in space has nothing else to stop it); eighteen
 *       maneuvering thrusters for turning, strafing and backing; one shield emitter on each of the
 *       six faces; a point-defense mount on the dorsal spine; a light phaser array on each beam
 *       (Issue #271 LIGHT class, not capital); and a light tractor emitter under the keel.
 *   <li><b>The shape</b> ({@code exterior}): the bridge section is a saucer whose top is the bridge's
 *       own roof, windowed round its rim, with a dome over the bridge and impulse engines on its
 *       trailing edge; the engineering hull behind it has its edges cut back and a ridge that runs
 *       into the saucer; and two nacelles as long as the saucer is wide ride level with it on swept
 *       pylons, red bussard collectors forward and blue warp grilles down both flanks.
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
    static final BlockTypeId VIEWSCREEN_CONSOLE = new BlockTypeId("voidcraft", "viewscreen_console");
    static final BlockTypeId OPERATIONS_CONSOLE = new BlockTypeId("voidcraft", "operations_console");

    /** The front wall of the bridge, and the last row of the main hull. */
    static final int FRONT = 19;
    /** The aft wall, behind which the engines stand. */
    static final int STERN = -15;
    /** Where the landing skids stand: either side of the centreline, and fore and aft of her centre of mass. */
    static final int SKID_X = 5;
    static final int SKID_AFT = 1;
    static final int SKID_FORE = 7;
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
    /** The viewscreen console (ADR-0078): beside the Captain's, facing the main viewscreen. */
    public static final BlockCell VIEWER = new BlockCell(2, 2, 12);
    /** The Operations console (ADR-0119): her tractor beams, beside the Captain's on the other side. */
    public static final BlockCell OPERATIONS = new BlockCell(-2, 2, 12);
    /**
     * The Computer Station (ADR-0136 D3): on the port wall between the instrument viewport and Engineering,
     * facing into the bridge, its operator standing at {@code (4, 2, 12)}. It needs no power: the computer's
     * availability is its core's (ADR-0136 D2).
     */
    public static final BlockCell COMPUTER_STATION = new BlockCell(5, 2, 12);
    /**
     * The Automation Console (ADR-0147): on the starboard wall opposite the Computer Station, between Damage Control
     * and Science, facing into the bridge, its operator standing at {@code (-4, 2, 12)}.
     */
    public static final BlockCell AUTOMATION_CONSOLE = new BlockCell(-5, 2, 12);
    /**
     * The Defense Console (ADR-0148): on the starboard wall between the Automation Console and Science, facing into
     * the bridge, its operator standing at {@code (-4, 2, 13)}.
     */
    public static final BlockCell DEFENSE_CONSOLE = new BlockCell(-5, 2, 13);

    /**
     * Her transporter alcove (ADR-0157, plan section 18.1), in the midships room's port forward quarter: one pad set
     * into the deck, its emitter hung three cells above it, the console facing aft of the bridge bulkhead with its
     * operator at {@code (4, 2, 8)}, a LIGHT core and a STANDARD pattern buffer against the port wall, fed by two deck
     * conduits into the life-support branch at {@code (6, 1, 5)}.
     */
    public static final BlockCell TRANSPORTER_PAD = new BlockCell(4, 1, 6);
    /** The emitter over her one pad. */
    public static final BlockCell TRANSPORTER_EMITTER = new BlockCell(4, 4, 6);
    /** Her Transporter Operations console, facing SOUTH. */
    public static final BlockCell TRANSPORTER_CONSOLE = new BlockCell(4, 2, 7);
    /** Her LIGHT transporter core, facing WEST. */
    public static final BlockCell TRANSPORTER_CORE = new BlockCell(6, 2, 6);
    /** Her STANDARD pattern buffer, facing WEST. */
    public static final BlockCell PATTERN_BUFFER = new BlockCell(6, 2, 7);
    /** The two deck conduits that feed the core and buffer from the life-support branch. */
    public static final List<BlockCell> TRANSPORTER_CONDUITS = List.of(new BlockCell(6, 1, 6), new BlockCell(6, 1, 7));

    /**
     * Where a player is put aboard for a staged fight: on the bridge's centreline, between Helm and
     * Tactical ahead and the Captain's console behind, facing the main viewscreen.
     */
    public static final BlockCell BRIDGE_STANDING = new BlockCell(0, 2, 14);

    /**
     * The main viewscreen: nine tiles wide and four high, set into the front wall itself — every cell of it
     * the bridge's air meets, from the deck ({@code y = 2}) to the deckhead ({@code y = 5}) and from side to
     * side ({@code x = -4..4}), where the nose narrows the hull to eleven — with the nose's plating behind
     * it. ADR-0083 made it as large as her front wall allows; Issue #215's was seven by three, standing in
     * the bridge's last row. Set into the wall rather than in front of it, it adds no block ahead of her
     * centre of mass (the lift engines are centred on it) and gives the bridge its last row back.
     */
    public static final int SCREEN_Z = FRONT;
    public static final int SCREEN_HALF_WIDTH = 4;
    public static final int SCREEN_LOW = 2;
    public static final int SCREEN_HIGH = 5;

    // ------------------------------------------------------------------ the hull cameras (ADR-0078 D6)
    //
    // One on each face, each placed so that no block of hers is in its 70° by 102° picture
    // (EndeavourCameraFramingTest casts the rays) and none stands in a line of fire. The first bow camera
    // sat on the saucer behind the nose, at (0, 6, 21): the arrays and the nose filled the bottom of its
    // picture. It now sits on the beam turret's back at the very tip of the nose, behind the muzzle, where
    // the beam's 5° arc cannot reach it and everything of hers is behind its eye.

    /** Bow: on the beam turret, behind its muzzle, at the tip of the nose. */
    public static final BlockCell CAMERA_FWD = new BlockCell(0, 4, 26);
    /** Stern: under the aft emitter, between the main engines, on the aft wall's conduit column. */
    public static final BlockCell CAMERA_AFT = new BlockCell(0, 3, STERN - 1);
    /** Port: on the saucer's widest rim, outboard of every nacelle and pylon. */
    public static final BlockCell CAMERA_PORT = new BlockCell(12, 5, 13);
    /** Starboard: the port camera's mirror. */
    public static final BlockCell CAMERA_STBD = new BlockCell(-12, 5, 13);
    /** Dorsal: on the spine aft of the point-defense mount, below its 15° field-of-fire floor. */
    public static final BlockCell CAMERA_DORSAL = new BlockCell(0, 7, 2);
    /** Ventral: set into the keel beside the trunk, clear of every lift engine's exhaust. */
    public static final BlockCell CAMERA_VENTRAL = new BlockCell(1, 1, 3);

    /** The six cameras and the way each looks. */
    public static final List<CameraMount> CAMERAS = List.of(
            new CameraMount(CAMERA_FWD, BlockFacing.SOUTH),
            new CameraMount(CAMERA_AFT, BlockFacing.NORTH),
            new CameraMount(CAMERA_PORT, BlockFacing.EAST),
            new CameraMount(CAMERA_STBD, BlockFacing.WEST),
            new CameraMount(CAMERA_DORSAL, BlockFacing.UP),
            new CameraMount(CAMERA_VENTRAL, BlockFacing.DOWN));

    /**
     * One hull camera: where it is and which way it looks.
     *
     * @param cell its cell
     * @param facing its optical axis
     */
    public record CameraMount(BlockCell cell, BlockFacing facing) {
    }

    // ------------------------------------------------------------------ midships

    /** The lock's air: two by two, two high. */
    public static final BlockCell LOCK_LOW = new BlockCell(-6, 2, 4);
    public static final BlockCell LOCK_HIGH = new BlockCell(-5, 3, 5);
    public static final List<BlockCell> OUTER_DOOR = List.of(new BlockCell(-7, 2, 4), new BlockCell(-7, 3, 4));
    public static final List<BlockCell> INNER_DOOR = List.of(new BlockCell(-4, 2, 4), new BlockCell(-4, 3, 4));
    public static final BlockCell AIRLOCK_CONTROLLER = new BlockCell(-5, 1, 5);
    /**
     * The conduit that feeds the doors' upper leaves: over the outer door, across the lock's
     * deckhead, over the inner door, and aft into the column in the lock's corner.
     */
    public static final List<BlockCell> AIRLOCK_DECKHEAD_RUN = List.of(new BlockCell(-7, 4, 4),
            new BlockCell(-6, 4, 4), new BlockCell(-5, 4, 4), new BlockCell(-4, 4, 4), new BlockCell(-4, 4, 5));

    public static final List<BlockCell> LIFE_SUPPORT = List.of(new BlockCell(6, 2, 4), new BlockCell(6, 2, 5));

    // ------------------------------------------------------------------ engineering

    /** Four capital cores round the conduit column, in the original four cells, rated at 16,384 W together. */
    public static final List<BlockCell> WARP_CORE = List.of(new BlockCell(-1, 2, -8), new BlockCell(1, 2, -8),
            new BlockCell(0, 2, -9), new BlockCell(0, 2, -7));
    static final BlockTypeId CAPITAL_CORE = GradedBlocks.variant(PowerTypes.REACTOR_CORE_BLOCK, ComponentGrade.CAPITAL);
    public static final BlockCell ENGINEERING_AFT = new BlockCell(4, 2, -8);
    public static final List<BlockCell> STORAGE = List.of(new BlockCell(-5, 2, -11), new BlockCell(-6, 2, -11));
    public static final BlockCell BREAKER = new BlockCell(-3, 1, -11);
    /**
     * The ship computer's core (ADR-0136 D2): a rack standing on engineering's deck against the port wall, its
     * front to the room. It is an 8 W attached load, fed as the side fittings are: the {@code z = -4} branch runs
     * under it and up the wall beside it, so a conduit touches two of its faces.
     */
    public static final BlockCell COMPUTER_CORE = new BlockCell(6, 2, -4);

    /**
     * Her warp drive (Issue #43, ADR-0171 D2): eight light warp coils, two on each flank of each nacelle where the blue
     * grilles glow, so the nacelles are what lights up when she charges. They are fed by a conduit from the {@code z =
     * -12} branch's wall column, along the wall to {@code z = -10}, out through the pylon and into the nacelle's core.
     */
    public static final List<BlockCell> WARP_COILS = List.of(
            new BlockCell(-11, 6, -11), new BlockCell(-11, 6, -10), new BlockCell(-13, 6, -11),
            new BlockCell(-13, 6, -10), new BlockCell(11, 6, -11), new BlockCell(11, 6, -10),
            new BlockCell(13, 6, -11), new BlockCell(13, 6, -10));

    /**
     * Her two drive cores (ADR-0185): Transwarp in the +x nacelle and Riptide in the -x one, each on the
     * nacelle's centreline in place of one plating cell, touching the conduit that feeds that nacelle's coils.
     */
    public static final BlockCell TRANSWARP_CORE_CELL = new BlockCell(12, 6, -12),
            RIPTIDE_CORE_CELL = new BlockCell(-12, 6, -12);

    /** The class of block Endeavour 1's coils are built in; Endeavour 2 and 3 refit them. */
    static final BlockTypeId WARP_COIL = dev.voidcraft.domain.component.GradedBlocks.variant(
            dev.voidcraft.domain.warp.WarpCoilTypes.COIL_BLOCK, dev.voidcraft.model.component.ComponentGrade.LIGHT);

    // ------------------------------------------------------------------ outside

    public static final BlockCell BEAM = new BlockCell(0, 3, 26);
    public static final BlockCell LAUNCHER = new BlockCell(-3, 3, 23);
    /**
     * The light Nullstar launcher (ADR-0151): on the starboard cheek of the nose, the torpedo tube's mirror,
     * boresight forward with nothing of her own ahead of it. Fed off the nose spine at {@code z = 23}.
     */
    public static final BlockCell NULLSTAR = new BlockCell(3, 3, 23);

    static final BlockTypeId NULLSTAR_LIGHT =
            GradedBlocks.variant(WeaponTypes.NULLSTAR_LAUNCHER_BLOCK, ComponentGrade.LIGHT);
    /**
     * The light flak cannon (Issue #716): a dorsal turret on her spine, aft of the dorsal engines and
     * the dorsal camera, facing up so its 70 degree half-arc covers the whole upper hemisphere above
     * her deck line and clears every block of her own. It sits on the last cell of {@link #FLAK_FEED},
     * which carries the dorsal trunk at {@code (0, 6, 2)} aft along the spine.
     */
    public static final BlockCell FLAK = new BlockCell(0, 7, -2);
    /** The spine conduit feeding {@link #FLAK}, laid in her dorsal skin from the dorsal trunk aft. */
    public static final List<BlockCell> FLAK_FEED = List.of(new BlockCell(0, 6, 1), new BlockCell(0, 6, 0),
            new BlockCell(0, 6, -1), new BlockCell(0, 6, -2));

    static final BlockTypeId FLAK_LIGHT = GradedBlocks.variant(WeaponTypes.FLAK_CANNON_BLOCK, ComponentGrade.LIGHT);
    public static final List<BlockCell> MAGAZINES = List.of(new BlockCell(-3, 3, 22), new BlockCell(-3, 2, 23));
    /**
     * Her warp scanner (ADR-0186 B6): set into the nose's top course in place of a plating cell, open to space above,
     * on the nose spine conduit below it and the arrays' feed behind it, and behind the bow camera's eye. Standard,
     * as her other sensors are, though her coils are light (the logic plan's B12).
     */
    public static final BlockCell WARP_SCANNER_CELL = new BlockCell(0, 4, 23);
    public static final BlockCell SURVEY_ARRAY = new BlockCell(-1, 5, 22);
    public static final BlockCell SEARCH_ARRAY = new BlockCell(1, 5, 22);
    public static final BlockCell POINT_DEFENSE = new BlockCell(0, 7, 5);
    /** The highest course of the yaw clusters. */
    static final int YAW_CLUSTER_TOP = 4;

    /**
     * The yaw clusters: three maneuvering thrusters a side at the bow's shoulders and at the stern's
     * corners, each against a conduit, exhausting outboard.
     */
    public static final List<BlockCell> YAW_CLUSTERS = yawClusters();

    /**
     * The ventral lift engines: twenty-four lift-engine blocks set into her keel, nozzles down, in
     * four rows either side of the conduits that feed them — two under engineering ({@code z = -5}
     * with eight, {@code z = -3} with six, astride the {@code z = -4} branch) and two under the
     * bridge ({@code z = 12} with four, {@code z = 14} with six, astride the {@code z = 13} branch),
     * every row mirrored port and starboard so the allocator can roll her. The counts put the
     * bank's centre at {@code z = 3.08}, on her centre of mass: Valkyrien Skies weighs her at
     * 2,499,300 kg with its centre near {@code z = 3.1}, where six even rows ({@code z = 4.5})
     * flat out made 86 MN m of pitch and put her on her back. At 2.5 MN each they give 60 MN
     * against a weight of about 24.5 MN: she lifts off briskly and hovers at under half throttle.
     *
     * <p>They sit in the deck layer ({@code y = 1}), a block above the pad, so they never touch
     * the ground: every foot on the pad drags against a turn (ADR-0062 D5), and the skids stay her
     * only feet.
     */
    public static final List<BlockCell> LIFT_ENGINES = liftEngines();

    /**
     * The dorsal engines: four main engines set into the raised spine either side of its conduit
     * ({@code x = +-1}, {@code z = 2} and {@code 4}), nozzles up, so she pushes down. Nothing else aboard
     * her does, and in {@code voidcraft:space}, with no gravity to bring her back, a climb the Helm could
     * not brake went on for ever: one Up press left her rising at 7.4 m/s through every All Stop and Down
     * after it. Their centre, {@code z = 3}, is within a fifth of a metre of her block centroid; at
     * 2.5 MN each they stop her at 4 m/s^2. They are main engines, not lift engines, for their alignment
     * cone: no maneuver an overworld hover asks for comes within it, so there she flies exactly as she did
     * without them, and in space the Helm's hold admits them (PropulsionSystem.admittedForTheHold).
     */
    public static final List<BlockCell> DORSAL_ENGINES = List.of(new BlockCell(-1, 6, 2),
            new BlockCell(1, 6, 2), new BlockCell(-1, 6, 4), new BlockCell(1, 6, 4));

    public static final List<BlockCell> MAIN_ENGINES = List.of(new BlockCell(-3, 2, STERN - 1),
            new BlockCell(3, 2, STERN - 1), new BlockCell(-3, 4, STERN - 1), new BlockCell(3, 4, STERN - 1));

    public static final BlockCell FORWARD_EMITTER = new BlockCell(2, 3, 24);
    public static final BlockCell AFT_EMITTER = new BlockCell(0, 4, STERN - 1);
    public static final BlockCell PORT_EMITTER = new BlockCell(8, 3, -4);
    public static final BlockCell STARBOARD_EMITTER = new BlockCell(-8, 3, -4);
    public static final BlockCell DORSAL_EMITTER = new BlockCell(0, 7, 6);
    public static final BlockCell VENTRAL_EMITTER = new BlockCell(0, 0, 6);

    /** Light phaser banks on each beam, exhausting outboard (ADR-0071 own-hull clearance). */
    public static final BlockCell PORT_PHASER = new BlockCell(8, 4, 2);
    public static final BlockCell STARBOARD_PHASER = new BlockCell(-8, 4, 2);
    /** Light tractor under the keel, boresight down (matches CaptureScenario's Endeavour refit). */
    public static final BlockCell LIGHT_TRACTOR = new BlockCell(1, 0, -4);

    static final BlockTypeId PHASER_ARRAY_LIGHT =
            GradedBlocks.variant(WeaponTypes.PHASER_ARRAY_BLOCK, ComponentGrade.LIGHT);

    /**
     * Her two artificial-gravity generators (ADR-0079), set into the keel under the conduit trunk
     * that feeds them: one under engineering, one under the bridge. Either one's 48-block field
     * covers her whole deck, so losing one to a hit or a brown-out leaves the crew standing.
     */
    public static final List<BlockCell> GRAVITY_GENERATORS =
            List.of(new BlockCell(0, 0, -1), new BlockCell(0, 0, 16));

    /**
     * Her two STANDARD hull field emitters (ADR-0148), set into the keel under the trunk that feeds them, aft and
     * forward. Each one's 32-block reach covers most of her; together they cover her saucer, her nacelles to their
     * tails and her nose, and losing one leaves the other holding most of her skin.
     */
    public static final List<BlockCell> HULL_FIELD_EMITTERS = List.of(new BlockCell(0, 0, -9), new BlockCell(0, 0, 9));

    /**
     * Her STANDARD cloaking device (ADR-0148), set into the deck beside the trunk in engineering. It sat in the keel
     * under the trunk amidships until EndeavourCameraFramingTest found it in the ventral camera's picture.
     */
    public static final BlockCell CLOAKING_DEVICE = new BlockCell(-1, 1, -7);

    /**
     * How many consoles she carries, announced after her build: nine before the Lumen computer fit-out added the
     * Computer Station (ADR-0136 D3), ten until the transporter fit-out added its console (ADR-0157), eleven since.
     */
    public static final int CONSOLES = 11;

    private EndeavourHull() {
    }

    private static List<BlockCell> liftEngines() {
        List<BlockCell> cells = new ArrayList<>();
        int[][] rows = {
            {-5, -6, -5, -3, -1, 1, 3, 5, 6},
            {-3, -5, -3, -1, 1, 3, 5},
            {12, -5, -3, 3, 5},
            {14, -5, -3, -1, 1, 3, 5},
        };
        for (int[] row : rows) {
            for (int i = 1; i < row.length; i++) {
                cells.add(new BlockCell(row[i], 1, row[0]));
            }
        }
        return List.copyOf(cells);
    }

    private static List<BlockCell> yawClusters() {
        List<BlockCell> cells = new ArrayList<>();
        for (int y = 2; y <= YAW_CLUSTER_TOP; y++) {
            cells.add(new BlockCell(-(halfWidth(FRONT) + 1), y, FRONT));
            cells.add(new BlockCell(halfWidth(FRONT) + 1, y, FRONT));
            cells.add(new BlockCell(-(halfWidth(STERN) + 1), y, STERN));
            cells.add(new BlockCell(halfWidth(STERN) + 1, y, STERN));
        }
        return List.copyOf(cells);
    }

    /**
     * Fits {@link #WARP_COILS} and their feed after the exterior is laid, so the nacelles' plating cannot cover them.
     */
    private static void warpDrive(Blueprint ship) {
        for (int side : new int[] {-1, 1}) {
            // Up the wall column of the z = -12 branch, along the wall to the pylon's root row.
            ship.set(new BlockCell(side * 7, 4, -12), CONDUIT);
            ship.set(new BlockCell(side * 7, 4, -11), CONDUIT);
            ship.set(new BlockCell(side * 7, 4, -10), CONDUIT);
            ship.set(new BlockCell(side * 7, 5, -10), CONDUIT);
            // Out along the pylon to under the nacelle's inboard flank, and up into its core.
            for (int x = 8; x <= NACELLE_X; x++) {
                ship.set(new BlockCell(side * x, NACELLE_Y - 1, -10), CONDUIT);
            }
            ship.set(new BlockCell(side * NACELLE_X, NACELLE_Y, -10), CONDUIT);
            ship.set(new BlockCell(side * NACELLE_X, NACELLE_Y, -11), CONDUIT);
        }
        for (BlockCell coil : WARP_COILS) {
            ship.set(coil, WARP_COIL);
        }
        // ADR-0185: both drive cores in her coils' class, in place of a nacelle plating cell beside the coil feed.
        ship.set(TRANSWARP_CORE_CELL, GradedBlocks.variant(dev.voidcraft.domain.warp.WarpDriveCoreTypes
                .TRANSWARP_CORE_BLOCK, ComponentGrade.LIGHT));
        ship.set(RIPTIDE_CORE_CELL, GradedBlocks.variant(dev.voidcraft.domain.warp.WarpDriveCoreTypes
                .RIPTIDE_CORE_BLOCK, ComponentGrade.LIGHT));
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
        transporter(ship);
        power(ship);
        outside(ship);
        exterior(ship);
        flak(ship);
        warpDrive(ship);
        // Plan section 7.3, step 4: her rooms by name, for the transporter's landing markers.
        ship.name(new BlockCell(0, 2, BRIDGE_BULKHEAD + 2), "BRIDGE");
        ship.name(new BlockCell(0, 2, (ENGINEERING_BULKHEAD + BRIDGE_BULKHEAD) / 2), "MIDSHIPS");
        ship.name(new BlockCell(0, 2, ENGINEERING_BULKHEAD - 3), "ENGINEERING");
        PresetDroneBays.ENDEAVOUR.install(ship);
        return ship;
    }

    // ------------------------------------------------------------------ structure

    private static void hull(Blueprint ship) {
        // Landing skids either side of her centre of mass (about z = 4), level with the plate, so the
        // hull sits level on its pad. Short on purpose: every foot on the ground resists a turn in
        // proportion to how far it stands from her centre, and skids the length of the hull held her
        // against the Helm's whole yaw authority (ADR-0062 D5).
        for (int z = SKID_AFT; z <= SKID_FORE; z++) {
            ship.set(new BlockCell(-SKID_X, 0, z), HULL_PLATE);
            ship.set(new BlockCell(SKID_X, 0, z), HULL_PLATE);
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
        // Dorsal spine.
        for (int z = -12; z <= 8; z++) {
            for (int x = -1; x <= 1; x++) {
                ship.set(new BlockCell(x, 6, z), x == 0 ? HULL_PLATE : PLATING);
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

    /** The nose, row by row: {@code z}, half-width, lowest and highest {@code y}. */
    private static final int[][] NOSE_ROWS = {
        {20, 4, 1, 5}, {21, 3, 1, 5}, {22, 3, 1, 4}, {23, 2, 2, 4}, {24, 1, 2, 4}, {25, 0, 3, 3},
    };

    private static void nose(Blueprint ship) {
        for (int[] row : NOSE_ROWS) {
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
        ship.set(VIEWER, VIEWSCREEN_CONSOLE, BlockFacing.NORTH);
        ship.set(OPERATIONS, OPERATIONS_CONSOLE, BlockFacing.NORTH);
        ship.set(COMPUTER_STATION, ScenarioHulls.COMPUTER_STATION, BlockFacing.WEST);
        ship.set(AUTOMATION_CONSOLE, ScenarioHulls.AUTOMATION_CONSOLE, BlockFacing.EAST);
        ship.set(DEFENSE_CONSOLE, ScenarioHulls.DEFENSE_CONSOLE, BlockFacing.EAST);
        for (int x = -SCREEN_HALF_WIDTH; x <= SCREEN_HALF_WIDTH; x++) {
            for (int y = SCREEN_LOW; y <= SCREEN_HIGH; y++) {
                ship.set(new BlockCell(x, y, SCREEN_Z), VIEWSCREEN, BlockFacing.NORTH);
            }
        }
        // Windows down both sides of the bridge. The screen now fills the front wall, so the windows that
        // stood either side of it would look out from behind it.
        for (int z = 10; z <= 15; z++) {
            if (z == 13) {
                continue;
            }
            for (int y = 3; y <= 4; y++) {
                ship.set(new BlockCell(-7, y, z), WINDOW);
                ship.set(new BlockCell(7, y, z), WINDOW);
            }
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
        // Every door block needs its own feed: a pressure door is powered only by a conduit face it
        // touches, and a door never relays power to the one above it. With conduit only under the
        // doors, the upper leaf of each stayed shut while the lower one opened, leaving a gap one
        // block high that no player could walk through. A run along the lock's deckhead feeds both
        // upper leaves from the conduit column in the lock's aft corner.
        for (BlockCell cell : AIRLOCK_DECKHEAD_RUN) {
            ship.set(cell, CONDUIT);
        }
        // The outer hatch's frame: dark jambs either side of the door and a lit lintel over it, so
        // the way in reads as a door from outside.
        for (int y = 1; y <= 3; y++) {
            ship.set(new BlockCell(-7, y, 3), HULL_PLATE);
            ship.set(new BlockCell(-7, y, 5), HULL_PLATE);
        }
        ship.set(new BlockCell(-7, 5, 3), LIGHT);
        ship.set(new BlockCell(-7, 5, 5), LIGHT);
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
            ship.set(core, CAPITAL_CORE);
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
        ship.set(COMPUTER_CORE, ComputerCoreTypes.CORE_BLOCK, BlockFacing.WEST);
    }

    /** Plan section 18.1: the transporter alcove, after the rooms and before the trunk is laid. */
    private static void transporter(Blueprint ship) {
        ship.set(TRANSPORTER_PAD, dev.voidcraft.domain.transporter.TransporterTypes.PAD_BLOCK);
        ship.set(TRANSPORTER_EMITTER, dev.voidcraft.domain.transporter.TransporterTypes.EMITTER_BLOCK,
                BlockFacing.DOWN);
        ship.set(TRANSPORTER_CONSOLE, ScenarioHulls.TRANSPORTER_CONSOLE, BlockFacing.SOUTH);
        ship.set(TRANSPORTER_CORE, dev.voidcraft.domain.transporter.TransporterTypes.CORE_LIGHT_BLOCK,
                BlockFacing.WEST);
        ship.set(PATTERN_BUFFER, dev.voidcraft.domain.transporter.TransporterTypes.BUFFER_BLOCK, BlockFacing.WEST);
        for (BlockCell conduit : TRANSPORTER_CONDUITS) {
            ship.set(conduit, CONDUIT);
        }
    }

    // ------------------------------------------------------------------ power

    private static void power(Blueprint ship) {
        // The trunk runs the length of the deck, in the deck itself.
        for (int z = STERN; z <= FRONT; z++) {
            ship.set(new BlockCell(0, 1, z), CONDUIT);
        }
        for (BlockCell generator : GRAVITY_GENERATORS) {
            ship.set(generator, GravityGeneratorTypes.GENERATOR_BLOCK);
        }
        // ADR-0148: the hull field emitters and the cloaking device, fed by the trunk above them.
        for (BlockCell emitter : HULL_FIELD_EMITTERS) {
            ship.set(emitter, dev.voidcraft.domain.hullfield.HullFieldTypes.EMITTER_BLOCK);
        }
        ship.set(CLOAKING_DEVICE, dev.voidcraft.domain.hullfield.CloakingDeviceTypes.DEVICE_BLOCK);
        // The nose spine: from the trunk's end into the nose, up inside it behind the screen, and out to the
        // beam turret. It climbed the front wall until the main viewscreen became the wall (ADR-0083).
        ship.set(new BlockCell(0, 1, FRONT + 1), CONDUIT);
        ship.set(new BlockCell(0, 2, FRONT + 1), CONDUIT);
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
        for (int y = 2; y <= YAW_CLUSTER_TOP; y++) {
            ship.set(new BlockCell(-5, y, FRONT), CONDUIT);
            ship.set(new BlockCell(5, y, FRONT), CONDUIT);
        }
        // Engines: across the stern and up the aft wall behind each pair.
        branch(ship, STERN + 1, -3, 3);
        // The stern's yaw clusters: across the stern's own row and up its two corners.
        branch(ship, STERN, -6, 6);
        for (int y = 2; y <= YAW_CLUSTER_TOP; y++) {
            ship.set(new BlockCell(-6, y, STERN), CONDUIT);
            ship.set(new BlockCell(6, y, STERN), CONDUIT);
        }
        for (int x : new int[] {-3, 0, 3}) {
            for (int y = 1; y <= 4; y++) {
                ship.set(new BlockCell(x, y, STERN), CONDUIT);
            }
        }
        // The storage bank, behind its breaker.
        for (int x = -6; x <= -1; x++) {
            ship.set(new BlockCell(x, 1, -11), CONDUIT);
        }
        // Split the adjacent cross branch at the same cut. Its outboard fittings then share the battery bus.
        ship.set(BREAKER.offset(0, 0, -1), PLATING);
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
        // Nose fittings: the launcher and the arrays off the spine.
        ship.set(new BlockCell(-2, 3, 23), CONDUIT);
        ship.set(new BlockCell(-1, 3, 23), CONDUIT);
        ship.set(new BlockCell(1, 3, 23), CONDUIT);
        ship.set(new BlockCell(2, 3, 23), CONDUIT);
        for (int x = -1; x <= 1; x++) {
            ship.set(new BlockCell(x, 4, 22), CONDUIT);
        }
        ship.set(new BlockCell(1, 3, 24), CONDUIT);
        // Light phaser banks on each beam at z = 2: across the deck, up the hull wall, onto the
        // outboard face each array sits on (x = ±8), the same pattern that feeds the side emitters.
        branch(ship, 2, -7, 7);
        for (int y = 2; y <= 4; y++) {
            ship.set(new BlockCell(-7, y, 2), CONDUIT);
            ship.set(new BlockCell(7, y, 2), CONDUIT);
        }
        cameraFeeds(ship);
    }

    /**
     * The hull cameras' feeds: each camera is an attached load, fed only by a conduit on one of its faces
     * (ADR-0078 D6). The stern and keel cameras sit on the trunk already.
     */
    private static void cameraFeeds(Blueprint ship) {
        // Bow: up the nose spine's last cell to the camera on the turret.
        ship.set(new BlockCell(0, 4, 25), CONDUIT);
        // Port and starboard: up the bridge wall's branch at z = 13 and out along the saucer's underside
        // to its rim.
        for (int side : new int[] {-1, 1}) {
            for (int y = 4; y <= 5; y++) {
                ship.set(new BlockCell(side * 7, y, 13), CONDUIT);
            }
            for (int x = 8; x <= 11; x++) {
                ship.set(new BlockCell(side * x, 5, 13), CONDUIT);
            }
        }
        // Dorsal: aft along the spine from the point-defense mount's feed.
        for (int z = 2; z <= 4; z++) {
            ship.set(new BlockCell(0, 6, z), CONDUIT);
        }
    }

    /**
     * Issue #716: her dorsal flak turret and its feed. Laid after the exterior skin, because the feed
     * replaces four cells of the spine's plate stripe, exactly as the dorsal trunk ahead of it does.
     */
    private static void flak(Blueprint ship) {
        for (BlockCell feed : FLAK_FEED) {
            ship.set(feed, CONDUIT);
        }
        ship.set(FLAK, FLAK_LIGHT, BlockFacing.UP);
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
        ship.set(NULLSTAR, NULLSTAR_LIGHT, BlockFacing.SOUTH);
        for (BlockCell magazine : MAGAZINES) {
            ship.set(magazine, LauncherTypes.MAGAZINE_BLOCK);
        }
        ship.set(SURVEY_ARRAY, SensorTypes.SURVEY_ARRAY_BLOCK, BlockFacing.SOUTH);
        ship.set(SEARCH_ARRAY, SensorTypes.SEARCH_ARRAY_BLOCK, BlockFacing.SOUTH);
        ship.set(WARP_SCANNER_CELL, WarpScannerTypes.WARP_SCANNER_BLOCK, BlockFacing.SOUTH);
        for (CameraMount camera : CAMERAS) {
            ship.set(camera.cell(), HULL_CAMERA, camera.facing());
        }
        ship.set(POINT_DEFENSE, PointDefenseTypes.MOUNT_BLOCK, BlockFacing.UP);
        for (BlockCell engine : MAIN_ENGINES) {
            ship.set(engine, ThrusterTypes.MAIN_ENGINE_BLOCK, BlockFacing.NORTH);
        }
        // Lift engines exhaust down and push up (ADR-0046: the facing is where the exhaust goes).
        for (BlockCell engine : LIFT_ENGINES) {
            ship.set(engine, ThrusterTypes.LIFT_ENGINE_BLOCK, BlockFacing.DOWN);
        }
        for (BlockCell engine : DORSAL_ENGINES) {
            ship.set(engine, ThrusterTypes.MAIN_ENGINE_BLOCK, BlockFacing.UP);
        }
        // Thrusters exhaust along their facing and push the other way (ADR-0046): the side pairs
        // turn her, the forward pair backs her.
        for (int z : new int[] {13, -12}) {
            ship.set(new BlockCell(-8, 3, z), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.WEST);
            ship.set(new BlockCell(8, 3, z), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.EAST);
        }
        // The yaw clusters: three thrusters a side at each end of the hull, where their lever arm is
        // longest. The two side pairs alone made 7.5 MN m, less than the grip of her own weight on the
        // pad, so a full turn command left her where she stood (the sandbox tour measured 0.007
        // degrees); with these she turns.
        for (BlockCell cell : YAW_CLUSTERS) {
            ship.set(cell, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK,
                    cell.x() < 0 ? BlockFacing.WEST : BlockFacing.EAST);
        }
        ship.set(new BlockCell(-5, 3, FRONT + 1), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.SOUTH);
        ship.set(new BlockCell(5, 3, FRONT + 1), ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, BlockFacing.SOUTH);
        for (BlockCell emitter : List.of(FORWARD_EMITTER, AFT_EMITTER, PORT_EMITTER, STARBOARD_EMITTER,
                DORSAL_EMITTER, VENTRAL_EMITTER)) {
            ship.set(emitter, ShieldEmitterTypes.EMITTER_BLOCK);
        }
        ship.set(PORT_PHASER, PHASER_ARRAY_LIGHT, BlockFacing.EAST);
        ship.set(STARBOARD_PHASER, PHASER_ARRAY_LIGHT, BlockFacing.WEST);
        ship.set(LIGHT_TRACTOR, TractorTypes.EMITTER_LIGHT_BLOCK, BlockFacing.DOWN);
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
        dressDrone(drone);
        return drone;
    }

    /**
     * The drone's machinery, in the enemy hulls' industrial style (see {@code IndustrialDressing}):
     * an armour skirt and weapon ports down its starboard side, a machinery housing and a lit conduit
     * run down its port side, a tower and a mast on its roof, and an exhaust grid astern. Its face
     * toward the <i>Endeavour</i> stays exactly as it was — the shielded face her gunner drains, the
     * belt armour behind it, the emitter and the turret on it — so nothing is built forward of it.
     */
    private static void dressDrone(Blueprint drone) {
        IndustrialDressing dress = new IndustrialDressing(drone, cell -> cell.z() < -3);
        dress.reskin(new BlockCell(-4, 9, -2), new BlockCell(4, 9, 3));
        dress.reskin(new BlockCell(-5, 2, 3), new BlockCell(5, 9, 3));
        dress.box(new BlockCell(-6, 1, -3), new BlockCell(-6, 5, 2), IndustrialDressing.ARMOUR);
        dress.box(new BlockCell(-6, 6, -1), new BlockCell(-6, 9, 2), IndustrialDressing.PANEL);
        dress.port(new BlockCell(-6, 6, -2), BlockFacing.WEST);
        dress.port(new BlockCell(-6, 8, -2), BlockFacing.WEST);
        dress.housing(new BlockCell(6, 2, -2), new BlockCell(7, 6, 2));
        dress.run(new BlockCell(6, 8, -3), new BlockCell(6, 8, 3));
        dress.box(new BlockCell(6, 7, -1), new BlockCell(6, 7, 1), IndustrialDressing.WINDOW);
        dress.housing(new BlockCell(1, 10, -2), new BlockCell(4, 11, 1));
        dress.mast(new BlockCell(-3, 10, 2), 4);
        dress.box(new BlockCell(-4, 10, -2), new BlockCell(-2, 10, 0), IndustrialDressing.PANEL);
        for (int x = -4; x <= 4; x++) {
            for (int y = 1; y <= 7; y++) {
                boolean glow = y == 3 && Math.abs(x) == 3;
                dress.put(new BlockCell(x, y, 4), glow ? IndustrialDressing.GLOW
                        : Math.abs(x) == 4 ? IndustrialDressing.PANEL : IndustrialDressing.VENT);
            }
        }
    }

    // ------------------------------------------------------------------ the exterior

    /** The saucer: an ellipse round the bridge, its top the bridge's own roof. */
    static final double SAUCER_CENTRE_Z = 11.5;
    static final double SAUCER_HALF_WIDTH = 12.0;
    static final double SAUCER_HALF_LENGTH = 10.0;
    /** Past this share of the way out, the saucer's top steps down to its thinner rim. */
    static final double SAUCER_RIM = 0.8;
    /** The saucer's top: the bridge roof's own height. */
    static final int SAUCER_TOP = 6;
    /** Inside this share of the way out, the saucer's top rises one plate more, under the dome. */
    static final double SAUCER_CROWN = 0.45;

    /** The nacelles' centrelines, outboard of the engineering hull and level with the saucer. */
    static final int NACELLE_X = 12;
    static final int NACELLE_Y = 6;
    static final int NACELLE_FRONT = -1;
    static final int NACELLE_BACK = -21;

    static final BlockTypeId COLLECTOR = new BlockTypeId("minecraft", "red_stained_glass");
    static final BlockTypeId COLLECTOR_GLOW = new BlockTypeId("minecraft", "shroomlight");

    /**
     * The hull's outer shape, laid over the ship once every room and fitting is in place.
     *
     * <p>It only fills cells that are still empty, and only clears plain plating on the edges it
     * names, so it cannot move a console, a door, a conduit or a mount: the rooms, the power trunk
     * and every fitting above are exactly as they were. What it changes is the silhouette. The
     * bridge section becomes a saucer whose top is the bridge's own roof, so the disk is the
     * forward hull rather than something standing on it; the engineering hull behind it loses its
     * square edges; and two nacelles as long as the saucer is wide sit level with it on swept
     * pylons. Everything added is Voidcraft plating — about a tonne a block — bar four bussard
     * collectors' worth of glass, so she stays light enough for her four main engines to fly.
     */
    private static void exterior(Blueprint ship) {
        saucer(ship);
        dome(ship);
        engineeringHull(ship);
        nacelles(ship);
    }

    /** How far out a cell is on the saucer: 0 at its centre, 1 on its rim. */
    static double saucerRadius(int x, int z) {
        double across = x / SAUCER_HALF_WIDTH;
        double along = (z - SAUCER_CENTRE_Z) / SAUCER_HALF_LENGTH;
        return Math.sqrt(across * across + along * along);
    }

    /** Whether a cell is inside the carved or plated main hull or the nose. */
    private static boolean underHull(int x, int z) {
        if (inHull(x, z)) {
            return true;
        }
        for (int[] row : NOSE_ROWS) {
            if (row[0] == z && Math.abs(x) <= row[1]) {
                return true;
            }
        }
        return false;
    }

    private static void saucer(Blueprint ship) {
        int minZ = (int) Math.floor(SAUCER_CENTRE_Z - SAUCER_HALF_LENGTH);
        int maxZ = (int) Math.ceil(SAUCER_CENTRE_Z + SAUCER_HALF_LENGTH);
        int maxX = (int) Math.ceil(SAUCER_HALF_WIDTH);
        for (int z = minZ; z <= maxZ; z++) {
            for (int x = -maxX; x <= maxX; x++) {
                double r = saucerRadius(x, z);
                if (r > 1.0) {
                    continue;
                }
                boolean rim = r > SAUCER_RIM;
                if (underHull(x, z)) {
                    // Over the hull only the top is added, where the roof is lower than the
                    // saucer's: the forward midships and the nose. Never below the roof, which is
                    // where the bridge's headroom is.
                    if (!rim && z <= BRIDGE_BULKHEAD || z > FRONT) {
                        placeIfAir(ship, new BlockCell(x, SAUCER_TOP, z), topPlate(x, z, r));
                    }
                    continue;
                }
                // Beyond the hull: two plates thick, stepping down to one at the rim, whose outer
                // face is a band of windows broken by running lights.
                if (!rim) {
                    placeIfAir(ship, new BlockCell(x, SAUCER_TOP, z), topPlate(x, z, r));
                }
                placeIfAir(ship, new BlockCell(x, SAUCER_TOP - 1, z), rim ? rimPlate(x, z) : PLATING);
            }
        }
        // Impulse engines: a glowing pair on the saucer's trailing edge, either side of the spine.
        for (int x : new int[] {-4, -3, 3, 4}) {
            ship.set(new BlockCell(x, SAUCER_TOP, 3), COLLECTOR_GLOW);
        }
    }

    /** The saucer's top: plating, with a ring of darker panels two thirds of the way out. */
    private static BlockTypeId topPlate(int x, int z, double r) {
        return r > 0.58 && r <= 0.66 ? HULL_PLATE : PLATING;
    }

    /** The saucer's rim: a band of lit windows, broken every fourth cell round by a dark panel. */
    private static BlockTypeId rimPlate(int x, int z) {
        return Math.floorMod(x + z, 4) == 0 ? HULL_PLATE : LIGHT;
    }

    /**
     * The saucer's raised centre and the bridge dome on it: a plateau one plate above the top over
     * the middle of the saucer, then two courses over the bridge, with a beacon on top.
     */
    private static void dome(Blueprint ship) {
        double centreZ = 13.5;
        for (int z = 5; z <= 19; z++) {
            for (int x = -7; x <= 7; x++) {
                if (saucerRadius(x, z) <= SAUCER_CROWN) {
                    placeIfAir(ship, new BlockCell(x, SAUCER_TOP + 1, z),
                            saucerRadius(x, z) > SAUCER_CROWN - 0.08 ? HULL_PLATE : PLATING);
                }
                double lower = Math.hypot(x / 4.6, (z - centreZ) / 3.6);
                double upper = Math.hypot(x / 2.6, (z - centreZ) / 2.1);
                if (lower <= 1.0) {
                    placeIfAir(ship, new BlockCell(x, SAUCER_TOP + 2, z), lower > 0.72 ? LIGHT : HULL_PLATE);
                }
                if (upper <= 1.0) {
                    placeIfAir(ship, new BlockCell(x, SAUCER_TOP + 3, z), upper < 0.4 ? LIGHT : PLATING);
                }
            }
        }
    }

    /**
     * The engineering hull aft of the saucer, rounded: its four long edges and the stern's
     * corners cut back, a ridge along its back that widens into the saucer, and ribs along the
     * cut edges.
     */
    private static void engineeringHull(Blueprint ship) {
        for (int z = STERN; z <= FRONT; z++) {
            int half = halfWidth(z);
            for (int side : new int[] {-1, 1}) {
                // The lower edges the whole length, so the hull under the saucer reads as its
                // ventral bulge; the upper edges only aft of the saucer, whose plates run on
                // from them further forward.
                chamfer(ship, new BlockCell(side * half, 1, z));
                if (z <= 2) {
                    chamfer(ship, new BlockCell(side * half, roof(z), z));
                    if (Math.floorMod(z, 3) == 0) {
                        placeIfAir(ship, new BlockCell(side * half, roof(z), z), RIB);
                    }
                }
            }
        }
        // The stern, tapered.
        for (int side : new int[] {-1, 1}) {
            for (int y = 1; y <= roof(STERN); y++) {
                chamfer(ship, new BlockCell(side * halfWidth(STERN), y, STERN));
            }
            chamfer(ship, new BlockCell(side * (halfWidth(STERN) - 1), 1, STERN));
            chamfer(ship, new BlockCell(side * (halfWidth(STERN) - 1), roof(STERN), STERN));
        }
        // The dorsal ridge widens forward until it runs into the saucer.
        for (int z = -4; z <= 4; z++) {
            placeIfAir(ship, new BlockCell(-2, 6, z), PLATING);
            placeIfAir(ship, new BlockCell(2, 6, z), PLATING);
        }
    }

    /**
     * Clears a cell of the hull's outer edge, but only plain plating or a decorative rib: never a
     * fitting, a window or a conduit.
     */
    private static void chamfer(Blueprint ship, BlockCell cell) {
        Blueprint.Placement placement = ship.blocks().get(cell);
        if (placement != null && (placement.type().equals(PLATING) || placement.type().equals(RIB))) {
            ship.clear(cell);
        }
    }

    /**
     * The nacelles: rounded, as long as the saucer is wide, level with it and outboard of the
     * engineering hull, each with a red bussard collector at its bow, a blue warp grille down its
     * inboard flank, and a swept pylon to the hull.
     */
    private static void nacelles(Blueprint ship) {
        for (int side : new int[] {-1, 1}) {
            int cx = side * NACELLE_X;
            int inboard = cx - side;
            int outboard = cx + side;
            for (int z = NACELLE_BACK; z <= NACELLE_FRONT; z++) {
                boolean tail = z == NACELLE_BACK;
                boolean bow = z == NACELLE_FRONT;
                if (tail) {
                    ship.set(new BlockCell(cx, NACELLE_Y, z), HULL_PLATE);
                    continue;
                }
                ship.set(new BlockCell(cx, NACELLE_Y + 1, z), bow ? COLLECTOR : HULL_PLATE);
                ship.set(new BlockCell(cx, NACELLE_Y - 1, z), bow ? COLLECTOR : PLATING);
                boolean grille = z >= NACELLE_BACK + 3 && z <= NACELLE_FRONT - 3;
                ship.set(new BlockCell(inboard, NACELLE_Y, z), bow ? COLLECTOR : grille ? LIGHT : PLATING);
                ship.set(new BlockCell(outboard, NACELLE_Y, z), bow ? COLLECTOR : grille ? LIGHT : PLATING);
                ship.set(new BlockCell(cx, NACELLE_Y, z), bow ? COLLECTOR : z == NACELLE_FRONT - 1
                        ? COLLECTOR_GLOW : PLATING);
                // The lower flanks round out the middle two thirds.
                if (z > NACELLE_BACK + 2 && z < NACELLE_FRONT - 2) {
                    ship.set(new BlockCell(inboard, NACELLE_Y - 1, z), PLATING);
                    ship.set(new BlockCell(outboard, NACELLE_Y - 1, z), PLATING);
                }
            }
            // The pylon: a swept strut from the hull's shoulder to the nacelle's inboard flank,
            // two plates deep at its root and one at its tip.
            for (int step = 0; step <= 3; step++) {
                int x = side * (halfWidth(-8) + step);
                for (int z = -10 - step; z <= -6 - step; z++) {
                    placeIfAir(ship, new BlockCell(x, NACELLE_Y - 1, z), PLATING);
                    if (step <= 1) {
                        placeIfAir(ship, new BlockCell(x, NACELLE_Y - 2, z), step == 0 ? RIB : PLATING);
                    }
                }
            }
        }
    }
}
