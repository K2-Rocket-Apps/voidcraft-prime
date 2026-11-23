package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.computer.ComputerCoreTypes;
import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.hullfield.CloakingDeviceTypes;
import dev.voidcraft.domain.hullfield.HullFieldTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.viewscreen.HullCameraTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The <i>USS Strake</i>: an original ~10k-block STANDARD-class blade escort.
 *
 * <p>Not a Cosco/Tempest {@code HullProfile} sibling and not an Endeavour saucer-and-nacelle copy.
 * She is a spear: a long lofted hull with a needle bow, a sculpted white command blister over her
 * bridge, two swept delta wings that end in blade nacelles, and a dorsal fin ({@link StrakeShape}).
 * Her skin is painted in three materials ({@link StrakeSkin}); her interior is one sealed pressure
 * hull with a bridge, a long main hall and a two-tower engineering bay; her power is real conduit
 * routed through hidden structure ({@link StrakePower}). Every console, reactor, emitter, engine,
 * mount, array, door and life-support unit is an ordinary STANDARD block; production discovery
 * authors each component from it.
 *
 * <p>Coordinates are relative to the assembler plate's centre: {@code y = 0} is the keel layer,
 * {@code +Z} is the bow, {@code +X} port, {@code +Y} up (ADR-0062). The deck's floor is {@code y = 1},
 * so crew stand in {@code y = 2..}, and her blocks read:
 *
 * <ul>
 *   <li><b>Bridge</b> ({@code z = 22..34}): Helm and Tactical on the front row facing the main
 *       viewscreen, the Captain, Operations and the viewscreen console behind them, Science and
 *       Damage Control to starboard, Engineering, the Computer Station (ADR-0136 D3) and an instrument
 *       viewport to port; a clear sightline from every front station to the seven-by-four screen.
 *   <li><b>Main hall</b> ({@code z = -14..20}): life support, gravity, and the starboard airlock.
 *   <li><b>Engineering</b> ({@code z = -38..-16}): six STANDARD reactor cores in two towers, a
 *       three-block storage bank, a breaker in series on the main bus, a second Engineering
 *       console, and the ship computer's core (ADR-0136 D2) in the storage bank's row.
 *   <li><b>Outside</b>: a bow beam and an exposed bow torpedo tube with two magazines, STANDARD
 *       phaser arrays on both nacelles and the stern, a tractor emitter under the keel, six face shield
 *       emitters, four main engines on each nacelle and four retro engines on her wing edges, eight main
 *       engines on her back pushing down, a bank of lift engines in the keel, sixteen maneuvering thrusters, point
 *       defense and both sensor arrays on the command blister, and six hull cameras.
 * </ul>
 */
public final class StrakeHull {

    static final BlockTypeId PLATING = StrakeSkin.PLATING;
    static final BlockTypeId HULL_PLATE = StrakeSkin.PLATE;
    static final BlockTypeId ARMOUR = StrakeSkin.ARMOUR;
    static final BlockTypeId RIB = StrakeSkin.RIB;
    static final BlockTypeId LIGHT = StrakeSkin.GLOW;
    static final BlockTypeId WINDOW = StrakeSkin.WINDOW;
    static final BlockTypeId WALL_PANEL = new BlockTypeId("voidcraft", "wall_panel");
    static final BlockTypeId CONDUIT = PowerTypes.CONDUIT_BLOCK;
    static final BlockTypeId SCIENCE_CONSOLE = new BlockTypeId("voidcraft", "science_console");
    static final BlockTypeId CAPTAIN_CONSOLE = new BlockTypeId("voidcraft", "captain_console");
    static final BlockTypeId VIEWPORT = new BlockTypeId("voidcraft", "viewport");
    static final BlockTypeId VIEWSCREEN = new BlockTypeId("voidcraft", "viewscreen");
    static final BlockTypeId HULL_CAMERA = new BlockTypeId("voidcraft", "hull_camera");
    static final BlockTypeId VIEWSCREEN_CONSOLE = new BlockTypeId("voidcraft", "viewscreen_console");
    static final BlockTypeId OPERATIONS_CONSOLE = new BlockTypeId("voidcraft", "operations_console");

    /** Bow tip of the spear. */
    public static final int BOW = StrakeShape.BOW;
    /** Stern face of the primary hull (the nacelle engine bells hang a little further aft). */
    public static final int STERN = StrakeShape.STERN;
    /** Outer face of the nacelles, in cells from her centreline. */
    public static final int SPONSON = StrakeShape.NACELLE_X + 3;
    /** Her tallest cell: the tip of the dorsal fin. */
    public static final int ROOF = topY(0, -34);

    /** The main viewscreen's plane, forward wall of the bridge. */
    public static final int SCREEN_Z = 35;
    public static final int SCREEN_HALF_WIDTH = 3;
    public static final int SCREEN_LOW = 2;
    public static final int SCREEN_HIGH = 5;
    /** Aft wall of the bridge; a doorway leads to the main hall. */
    public static final int BRIDGE_BULKHEAD = 21;
    /** Forward wall of engineering; a doorway leads to the main hall. */
    public static final int ENGINEERING_BULKHEAD = -15;
    /** The engineering aft wall: nothing aft of it is habitable. */
    public static final int AFT_WALL = -39;

    public static final BlockCell HELM = new BlockCell(-2, 2, 31);
    public static final BlockCell TACTICAL = new BlockCell(2, 2, 31);
    public static final BlockCell OPERATIONS = new BlockCell(-3, 2, 28);
    public static final BlockCell CAPTAIN = new BlockCell(0, 2, 28);
    public static final BlockCell VIEWER = new BlockCell(3, 2, 28);
    public static final BlockCell SCIENCE = new BlockCell(-4, 2, 32);
    public static final BlockCell DAMAGE_CONTROL = new BlockCell(-4, 2, 25);
    public static final BlockCell ENGINEERING = new BlockCell(4, 2, 32);
    public static final BlockCell BRIDGE_VIEWPORT = new BlockCell(4, 2, 25);
    public static final BlockCell ENGINEERING_AFT = new BlockCell(0, 2, -27);
    public static final BlockCell BRIDGE_STANDING = new BlockCell(0, 2, 26);
    /**
     * The Computer Station (ADR-0136 D3): on the port wall between the instrument viewport and Engineering,
     * facing into the bridge, its operator standing at {@code (3, 2, 29)}, behind Tactical's.
     */
    public static final BlockCell COMPUTER_STATION = new BlockCell(4, 2, 29);
    /**
     * The Automation Console (ADR-0147): on the starboard wall opposite the Computer Station, behind Operations,
     * facing into the bridge, its operator standing at {@code (-3, 2, 29)}.
     */
    public static final BlockCell AUTOMATION_CONSOLE = new BlockCell(-4, 2, 29);
    /**
     * The Defense Console (ADR-0148): on the starboard wall beside the Automation Console, forward of it, facing into
     * the bridge, its operator standing at {@code (-3, 2, 30)}.
     */
    public static final BlockCell DEFENSE_CONSOLE = new BlockCell(-4, 2, 30);
    /**
     * The ship computer's core (ADR-0136 D2): a rack in engineering's aft row beside the middle storage block, its
     * front to the room. It is an 8 W attached load on the plant's own deck conduit, aft of the breaker, so it is fed
     * with no run of its own. A first site against the starboard wall at {@code (-6, 2, -24)} had to be fed by a
     * routed run, and that run joined the forward network to the plant round the breaker
     * ({@code StrakeHullTest.theBreakerIsInSeriesOnTheMainBus}).
     */
    public static final BlockCell COMPUTER_CORE = new BlockCell(1, 2, -36);

    /** The airlock's row of z: lock, doors and approach all run along {@code x} at this z. */
    public static final int AIRLOCK_Z = 18;
    public static final BlockCell AIRLOCK_CONTROLLER = new BlockCell(-9, 2, AIRLOCK_Z - 1);
    public static final List<BlockCell> OUTER_DOOR =
            List.of(new BlockCell(-10, 2, AIRLOCK_Z), new BlockCell(-10, 3, AIRLOCK_Z));
    public static final List<BlockCell> INNER_DOOR =
            List.of(new BlockCell(-7, 2, AIRLOCK_Z), new BlockCell(-7, 3, AIRLOCK_Z));
    /** The lock's own air: two cells long, two high. */
    public static final List<BlockCell> LOCK_AIR = List.of(
            new BlockCell(-9, 2, AIRLOCK_Z), new BlockCell(-9, 3, AIRLOCK_Z),
            new BlockCell(-8, 2, AIRLOCK_Z), new BlockCell(-8, 3, AIRLOCK_Z));

    /** Four units in the hull, one in the lock's own wall so the lock is breathable when it is a room. */
    public static final List<BlockCell> LIFE_SUPPORT = List.of(
            new BlockCell(5, 2, 6), new BlockCell(-5, 2, -8), new BlockCell(4, 2, -24),
            new BlockCell(5, 2, 23), new BlockCell(-9, 2, AIRLOCK_Z + 1));
    public static final List<BlockCell> GRAVITY_GENERATORS =
            List.of(new BlockCell(3, 1, -10), new BlockCell(-3, 1, 12));

    /**
     * Her three STANDARD hull field emitters (ADR-0148), set into the deck beside the main bus at the stern, amidships
     * and under the bridge, so each is fed with no run of its own. Their 32-block reach overlaps along her length and
     * reaches her wing tips, so every plate of her skin is covered, and losing one leaves its neighbours' share.
     */
    public static final List<BlockCell> HULL_FIELD_EMITTERS =
            List.of(new BlockCell(1, 1, -30), new BlockCell(-1, 1, 2), new BlockCell(1, 1, 30));

    /**
     * Her two STANDARD cloaking devices (ADR-0148), beside the bus forward of engineering: together rated for twice
     * one device's thrust, so she can creep under a cloak where one device would let it go.
     */
    public static final List<BlockCell> CLOAKING_DEVICES =
            List.of(new BlockCell(-1, 1, -20), new BlockCell(1, 1, -20));

    /**
     * Six STANDARD reactor cores in two three-high towers either side of the engineering aisle,
     * each tower with its own conduit column down its inboard face (the plant is 2.7 kW at the
     * 450 W sandbox cap; {@code docs/uss-strake.md}).
     */
    public static final List<BlockCell> WARP_CORE = List.of(
            new BlockCell(-3, 2, -32), new BlockCell(-3, 3, -32), new BlockCell(-3, 4, -32),
            new BlockCell(3, 2, -32), new BlockCell(3, 3, -32), new BlockCell(3, 4, -32));
    public static final List<BlockCell> STORAGE =
            List.of(new BlockCell(-3, 2, -36), new BlockCell(0, 2, -36), new BlockCell(3, 2, -36));

    /**
     * Her warp drive (Issue #43, ADR-0171 D2): eight STANDARD warp coils set into the warp strip down each blade
     * nacelle's outboard flank, {@code z = -4..-1}, so the strips are what lights up when she charges. Each is the
     * outermost nacelle cell at the nacelle's axis height; {@code StrakePower} feeds them through the nacelle core from
     * the forward bus, so the breaker in series on the main bus isolates the drive with everything forward of it.
     */
    public static final List<BlockCell> WARP_COILS = warpCoils();

    private static List<BlockCell> warpCoils() {
        List<BlockCell> coils = new ArrayList<>();
        int y = (int) Math.round(StrakeShape.NACELLE_Y);
        for (int side : new int[] {-1, 1}) {
            for (int z = -4; z <= -1; z++) {
                int x = StrakeShape.NACELLE_X;
                while (StrakeShape.part(side * (x + 1), y, z) == StrakeShape.Part.NACELLE) {
                    x++;
                }
                coils.add(new BlockCell(side * x, y, z));
            }
        }
        return List.copyOf(coils);
    }
    /** In series on the main bus: opening it separates the plant from everything forward of it. */
    public static final BlockCell BREAKER = new BlockCell(0, 1, -14);

    public static final BlockCell BEAM = new BlockCell(0, 4, BOW);
    /** Beside the bow beam: the crew's salvo interlock must have a clear muzzle. */
    public static final BlockCell LAUNCHER = new BlockCell(1, 4, BOW);
    public static final List<BlockCell> MAGAZINES = List.of(new BlockCell(-1, 4, 47), new BlockCell(1, 4, 47));
    public static final BlockCell SURVEY_ARRAY = brow(-3, 30);
    public static final BlockCell SEARCH_ARRAY = brow(3, 30);
    public static final BlockCell POINT_DEFENSE = new BlockCell(0, topY(0, 27), 27);
    public static final BlockCell PORT_PHASER = new BlockCell(flank(1, 4, -8), 4, -8);
    public static final BlockCell STARBOARD_PHASER = new BlockCell(flank(-1, 4, -8), 4, -8);
    public static final BlockCell AFT_PHASER = new BlockCell(0, 4, STERN - 1);
    public static final BlockCell TRACTOR = new BlockCell(0, 0, -6);

    /** Four on each nacelle's aft face, in a square round a conduit hub on the nacelle's axis. */
    public static final List<BlockCell> MAIN_ENGINES = mainEngines();
    /**
     * Four retro engines on the leading edges of her wings, facing forward: the same STANDARD main engine
     * as her drive, pushing her aft. A heavy hull stopped by 250 kN maneuvering thrusters alone takes
     * minutes to shed the speed her nacelles gave her; these 10 MN stop her in tens of seconds.
     */
    public static final List<BlockCell> RETRO_ENGINES = List.of(
            new BlockCell(-10, 4, 7), new BlockCell(10, 4, 7), new BlockCell(-14, 4, -5), new BlockCell(14, 4, -5));
    public static final List<BlockCell> LIFT_ENGINES = liftEngines();
    /**
     * The dorsal engines: eight STANDARD main engines set into her spine either side of its ridge
     * ({@code x = +-1}, {@code z = -14, -12, -4, -1}, where the spine is two plates deep and a hidden feed can
     * reach them), nozzles up, so she pushes down. Her four dorsal maneuvering thrusters give 1 MN, under a tenth
     * of a metre a second squared on her mass: in {@code voidcraft:space}, with no gravity to stop a climb,
     * braking one from Hover's 10 m/s took the best part of two minutes. These add 20 MN, about 1.9 m/s^2,
     * centred on her centre of mass so they do not pitch her. They are fed from the plant's side of the breaker
     * through the spine, as her drive is: opening it isolates the forward half's systems, not her engines. Main
     * engines for their alignment cone, as the
     * Endeavour's ({@link EndeavourHull#DORSAL_ENGINES}): unused by an overworld hover, admitted by the hold in
     * space.
     */
    public static final List<BlockCell> DORSAL_ENGINES = dorsalEngines();
    public static final List<BlockCell> MANEUVERING = maneuvering();

    public static final BlockCell FORWARD_EMITTER = new BlockCell(0, topY(0, 46), 46);
    public static final BlockCell AFT_EMITTER = new BlockCell(0, 5, STERN - 1);
    public static final BlockCell PORT_EMITTER = new BlockCell(flank(1, 4, -16), 4, -16);
    public static final BlockCell STARBOARD_EMITTER = new BlockCell(flank(-1, 4, -16), 4, -16);
    public static final BlockCell DORSAL_EMITTER = new BlockCell(0, topY(0, 22), 22);
    public static final BlockCell VENTRAL_EMITTER = new BlockCell(0, 0, 14);

    public static final List<CameraMount> CAMERAS = List.of(
            new CameraMount(brow(0, 42), BlockFacing.SOUTH),
            new CameraMount(new BlockCell(0, 3, STERN - 1), BlockFacing.NORTH),
            new CameraMount(new BlockCell(flank(1, 4, -20), 4, -20), BlockFacing.EAST),
            new CameraMount(new BlockCell(flank(-1, 4, -20), 4, -20), BlockFacing.WEST),
            new CameraMount(new BlockCell(0, topY(0, 33), 33), BlockFacing.UP),
            new CameraMount(new BlockCell(0, 0, 6), BlockFacing.DOWN));

    /**
     * Her two-pad transporter (ADR-0157, plan section 18.2), on the main hall's port side between the ribs at
     * {@code z = 6} and {@code z = 12}: two pads set into the deck, an emitter hung six cells over each, the console
     * facing starboard with its operator at {@code (2, 2, 9)}, and a STANDARD core and pattern buffer against the port
     * wall that the hidden-conduit router feeds.
     */
    public static final List<BlockCell> TRANSPORTER_PADS = List.of(new BlockCell(5, 1, 8), new BlockCell(5, 1, 10));
    /** The emitter over each pad, in the same order. */
    public static final List<BlockCell> TRANSPORTER_EMITTERS =
            List.of(new BlockCell(5, 7, 8), new BlockCell(5, 7, 10));
    /** Her Transporter Operations console, facing WEST. */
    public static final BlockCell TRANSPORTER_CONSOLE = new BlockCell(3, 2, 9);
    /** Her STANDARD transporter core, facing WEST. */
    public static final BlockCell TRANSPORTER_CORE = new BlockCell(6, 2, 9);
    /** Her STANDARD pattern buffer, facing WEST. */
    public static final BlockCell PATTERN_BUFFER = new BlockCell(6, 2, 10);

    /**
     * Console count announced after build (bridge + aft engineering): ten before the Lumen computer fit-out added
     * the Computer Station (ADR-0136 D3), eleven until the transporter fit-out added its console (ADR-0157), twelve
     * since.
     */
    public static final int CONSOLES = 12;

    private StrakeHull() {
    }

    /**
     * The first cell of her upper surface, at or forward of {@code fromZ}, whose forward neighbour is lower:
     * a lens or an array set there looks out over the slope ahead of it instead of into the next cell of
     * hull.
     */
    static BlockCell brow(int x, int fromZ) {
        for (int z = fromZ; z < BOW; z++) {
            if (topY(x, z + 1) < topY(x, z)) {
                return new BlockCell(x, topY(x, z), z);
            }
        }
        throw new IllegalStateException("no brow on column " + x);
    }

    /** The highest solid y of her envelope in column {@code (x, z)}. */
    static int topY(int x, int z) {
        for (int y = 24; y >= 0; y--) {
            if (StrakeShape.solid(x, y, z)) {
                return y;
            }
        }
        throw new IllegalStateException("no hull in column " + x + "," + z);
    }

    /**
     * The outermost solid cell of her envelope on one flank.
     *
     * @param side {@code +1} port, {@code -1} starboard
     * @param y height
     * @param z fore/aft
     * @return the x of that cell
     */
    public static int flank(int side, int y, int z) {
        for (int x = 30; x >= 0; x--) {
            if (StrakeShape.solid(side * x, y, z)) {
                return side * x;
            }
        }
        throw new IllegalStateException("no hull on row " + y + "," + z);
    }

    private static List<BlockCell> mainEngines() {
        List<BlockCell> cells = new ArrayList<>();
        for (int side : new int[] {-1, 1}) {
            int x = side * StrakeShape.NACELLE_X;
            for (int dx : new int[] {-1, 1}) {
                for (int dy : new int[] {-1, 1}) {
                    cells.add(new BlockCell(x + dx, 4 + dy, StrakeShape.ENGINE_FACE + 1));
                }
            }
        }
        return List.copyOf(cells);
    }

    /**
     * The lift bank: grilles in her keel on the columns {@code x = +-2, +-3}, in rows six cells apart.
     * Her centre of mass lies aft of her middle (the nacelles and engineering are solid and heavy, the
     * bridge and the main hall are air), so the rows are centred near {@code z = -6}, where it is, and a
     * test holds the bank's centroid to her block-weighed centre of mass. Fifty engines at 2.5 MN each
     * carry about 11.6 m/s^2 of her 1,000-kg-a-block bulk against Minecraft's 10, so she can leave her
     * pad; the old twenty carried 4.6 and could not.
     */
    private static List<BlockCell> liftEngines() {
        List<BlockCell> cells = new ArrayList<>();
        for (int z = -44; z <= 28; z += 6) {
            for (int x : new int[] {-3, -2, 2, 3}) {
                if (StrakeShape.solid(x, 0, z)) {
                    cells.add(new BlockCell(x, 0, z));
                }
            }
        }
        return List.copyOf(cells);
    }

    private static List<BlockCell> dorsalEngines() {
        List<BlockCell> cells = new ArrayList<>();
        for (int z : new int[] {-14, -12, -4, -1}) {
            for (int x : new int[] {-1, 1}) {
                cells.add(new BlockCell(x, topY(x, z), z));
            }
        }
        return List.copyOf(cells);
    }

    /**
     * Sixteen STANDARD maneuvering thrusters: twelve lateral (three each on her bow flanks and on her
     * nacelle outer faces, far from her centre for yaw) and four dorsal (force down, and pitch and roll
     * couples with the lift bank).
     */
    private static List<BlockCell> maneuvering() {
        List<BlockCell> cells = new ArrayList<>();
        for (int side : new int[] {1, -1}) {
            for (int z : new int[] {23, 29, 36}) {
                cells.add(new BlockCell(flank(side, 4, z), 4, z));
            }
            for (int z : new int[] {-24, -34, -42}) {
                cells.add(new BlockCell(flank(side, 4, z), 4, z));
            }
            cells.add(new BlockCell(side * 4, topY(side * 4, 24), 24));
            cells.add(new BlockCell(side * 3, topY(side * 3, 34), 34));
        }
        return List.copyOf(cells);
    }

    /**
     * The full Strake blueprint.
     *
     * @return every block of her
     */
    public static Blueprint blueprint() {
        Blueprint ship = new Blueprint();
        StrakeVolume volume = new StrakeVolume(AFT_WALL + 1, SCREEN_Z - 1);
        new StrakeSkin(volume).plate(ship);
        Builder build = new Builder(ship, volume);
        build.bulkheads();
        build.airlock();
        build.bridge();
        build.engineering();
        build.equipment();
        build.transporter();
        build.power();
        build.dress();
        build.verify();
        // Plan section 7.3, step 4: her rooms by name, for the transporter's landing markers.
        ship.name(BRIDGE_STANDING, "BRIDGE");
        ship.name(new BlockCell(0, 2, 0), "MAIN HALL");
        ship.name(new BlockCell(0, 2, ENGINEERING_BULKHEAD - 4), "ENGINEERING");
        PresetDroneBays.STRAKE.install(ship);
        return ship;
    }

    private static final class Builder {

        private final Blueprint ship;
        private final StrakeVolume volume;
        private final Map<BlockCell, BlockTypeId> equipment = new LinkedHashMap<>();

        Builder(Blueprint ship, StrakeVolume volume) {
            this.ship = ship;
            this.volume = volume;
        }

        private void place(BlockCell cell, BlockTypeId type, BlockFacing facing) {
            volume.attach(cell);
            ship.set(cell, type, facing);
            equipment.put(cell, type);
        }

        private void place(BlockCell cell, BlockTypeId type) {
            volume.attach(cell);
            ship.set(cell, type);
            equipment.put(cell, type);
        }

        /** Walls across the hull at the bridge and engineering, each with a three-wide doorway. */
        void bulkheads() {
            for (int z : new int[] {BRIDGE_BULKHEAD, ENGINEERING_BULKHEAD}) {
                for (BlockCell cell : volume.interior()) {
                    if (cell.z() != z) {
                        continue;
                    }
                    boolean doorway = Math.abs(cell.x()) <= 1 && cell.y() <= 4;
                    if (!doorway) {
                        ship.set(cell, WALL_PANEL);
                    }
                }
            }
        }

        /** The starboard lock: a housing on the flank, a lock two cells long, a door at each end. */
        void airlock() {
            for (int x = -10; x <= -8; x++) {
                for (int y = 1; y <= 5; y++) {
                    for (int z = AIRLOCK_Z - 1; z <= AIRLOCK_Z + 1; z++) {
                        BlockCell cell = new BlockCell(x, y, z);
                        if (!ship.blocks().containsKey(cell)) {
                            ship.set(cell, y == 5 || y == 1 ? ARMOUR : PLATING);
                        }
                    }
                }
            }
            for (BlockCell air : LOCK_AIR) {
                ship.clear(air);
            }
            for (int x = -6; x <= -4; x++) {
                for (int y = 2; y <= 3; y++) {
                    ship.clear(new BlockCell(x, y, AIRLOCK_Z));
                }
            }
            for (BlockCell door : OUTER_DOOR) {
                place(door, AtmosphereTypes.PRESSURE_DOOR);
            }
            for (BlockCell door : INNER_DOOR) {
                place(door, AtmosphereTypes.PRESSURE_DOOR);
            }
            place(AIRLOCK_CONTROLLER, AtmosphereTypes.AIRLOCK_CONTROLLER_BLOCK);
            // Hatch frame: lit lintel and jambs on the outer face.
            ship.set(new BlockCell(-10, 4, AIRLOCK_Z), LIGHT);
            for (int y = 2; y <= 3; y++) {
                ship.set(new BlockCell(-10, y, AIRLOCK_Z + 1), LIGHT);
            }
        }

        /** The bridge: its consoles and the main viewscreen, with a clear sightline. */
        void bridge() {
            place(HELM, ScenarioHulls.HELM_CONSOLE, BlockFacing.NORTH);
            place(TACTICAL, ScenarioHulls.TACTICAL_CONSOLE, BlockFacing.NORTH);
            place(CAPTAIN, CAPTAIN_CONSOLE, BlockFacing.NORTH);
            place(OPERATIONS, OPERATIONS_CONSOLE, BlockFacing.NORTH);
            place(VIEWER, VIEWSCREEN_CONSOLE, BlockFacing.NORTH);
            place(SCIENCE, SCIENCE_CONSOLE, BlockFacing.EAST);
            place(DAMAGE_CONTROL, ScenarioHulls.DAMAGE_CONTROL_CONSOLE, BlockFacing.EAST);
            place(ENGINEERING, ScenarioHulls.ENGINEERING_CONSOLE, BlockFacing.WEST);
            place(BRIDGE_VIEWPORT, VIEWPORT, BlockFacing.WEST);
            place(COMPUTER_STATION, ScenarioHulls.COMPUTER_STATION, BlockFacing.WEST);
            place(AUTOMATION_CONSOLE, ScenarioHulls.AUTOMATION_CONSOLE, BlockFacing.EAST);
            place(DEFENSE_CONSOLE, ScenarioHulls.DEFENSE_CONSOLE, BlockFacing.EAST);
            for (int x = -SCREEN_HALF_WIDTH; x <= SCREEN_HALF_WIDTH; x++) {
                for (int y = SCREEN_LOW; y <= SCREEN_HIGH; y++) {
                    place(new BlockCell(x, y, SCREEN_Z), VIEWSCREEN, BlockFacing.NORTH);
                }
                ship.set(new BlockCell(x, SCREEN_HIGH + 1, SCREEN_Z), StrakeSkin.LAMP);
            }
        }

        /** Six reactors in two towers, three storage blocks, the breaker and the aft console. */
        void engineering() {
            place(ENGINEERING_AFT, ScenarioHulls.ENGINEERING_CONSOLE, BlockFacing.SOUTH);
            for (BlockCell core : WARP_CORE) {
                place(core, PowerTypes.REACTOR_CORE_BLOCK);
            }
            for (BlockCell cell : STORAGE) {
                place(cell, PowerTypes.STORAGE_BLOCK);
            }
            place(BREAKER, PowerTypes.BREAKER_BLOCK);
            // Each tower's conduit column runs down its inboard face and across the deck.
            for (int side : new int[] {-1, 1}) {
                for (int y = 1; y <= 5; y++) {
                    ship.set(new BlockCell(side * 2, y, -32), CONDUIT);
                }
            }
            for (int x = -3; x <= 3; x++) {
                ship.set(new BlockCell(x, 1, -32), CONDUIT);
                ship.set(new BlockCell(x, 1, -36), CONDUIT);
            }
        }

        /** Every other piece of equipment, each on the cell and facing the hull gives it. */
        void equipment() {
            for (BlockCell unit : LIFE_SUPPORT) {
                place(unit, AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK);
            }
            for (BlockCell generator : GRAVITY_GENERATORS) {
                place(generator, GravityGeneratorTypes.GENERATOR_BLOCK);
            }
            for (BlockCell coil : WARP_COILS) {
                place(coil, dev.voidcraft.domain.warp.WarpCoilTypes.COIL_BLOCK);
            }
            for (BlockCell emitter : HULL_FIELD_EMITTERS) {
                place(emitter, HullFieldTypes.EMITTER_BLOCK);
            }
            for (BlockCell device : CLOAKING_DEVICES) {
                place(device, CloakingDeviceTypes.DEVICE_BLOCK);
            }
            place(COMPUTER_CORE, ComputerCoreTypes.CORE_BLOCK, BlockFacing.SOUTH);
            place(BEAM, WeaponTypes.BEAM_MOUNT_BLOCK, BlockFacing.SOUTH);
            place(LAUNCHER, LauncherTypes.LAUNCHER_MOUNT_BLOCK, BlockFacing.SOUTH);
            for (BlockCell magazine : MAGAZINES) {
                place(magazine, LauncherTypes.MAGAZINE_BLOCK);
            }
            place(SURVEY_ARRAY, SensorTypes.SURVEY_ARRAY_BLOCK, BlockFacing.SOUTH);
            place(SEARCH_ARRAY, SensorTypes.SEARCH_ARRAY_BLOCK, BlockFacing.SOUTH);
            place(POINT_DEFENSE, PointDefenseTypes.MOUNT_BLOCK, BlockFacing.UP);
            place(PORT_PHASER, WeaponTypes.PHASER_ARRAY_BLOCK, BlockFacing.EAST);
            place(STARBOARD_PHASER, WeaponTypes.PHASER_ARRAY_BLOCK, BlockFacing.WEST);
            place(AFT_PHASER, WeaponTypes.PHASER_ARRAY_BLOCK, BlockFacing.NORTH);
            place(TRACTOR, TractorTypes.EMITTER_BLOCK, BlockFacing.DOWN);
            for (CameraMount camera : CAMERAS) {
                place(camera.cell(), HULL_CAMERA, camera.facing());
            }
            for (BlockCell engine : MAIN_ENGINES) {
                place(engine, ThrusterTypes.MAIN_ENGINE_BLOCK, BlockFacing.NORTH);
            }
            for (BlockCell engine : RETRO_ENGINES) {
                place(engine, ThrusterTypes.MAIN_ENGINE_BLOCK, BlockFacing.SOUTH);
            }
            for (BlockCell engine : LIFT_ENGINES) {
                place(engine, ThrusterTypes.LIFT_ENGINE_BLOCK, BlockFacing.DOWN);
            }
            for (BlockCell engine : DORSAL_ENGINES) {
                place(engine, ThrusterTypes.MAIN_ENGINE_BLOCK, BlockFacing.UP);
            }
            for (BlockCell cell : MANEUVERING) {
                place(cell, ThrusterTypes.MANEUVERING_THRUSTER_BLOCK, maneuveringFacing(cell));
            }
            for (BlockCell emitter : List.of(FORWARD_EMITTER, AFT_EMITTER, PORT_EMITTER, STARBOARD_EMITTER,
                    DORSAL_EMITTER, VENTRAL_EMITTER)) {
                place(emitter, ShieldEmitterTypes.EMITTER_BLOCK);
            }
        }

        /**
         * Which way a maneuvering thruster's nozzle faces: the force on the hull is the opposite of
         * the facing, so a port-side thruster that faces east pushes her to starboard.
         */
        private BlockFacing maneuveringFacing(BlockCell cell) {
            if (cell.y() > 6) {
                return BlockFacing.UP;
            }
            return cell.x() > 0 ? BlockFacing.EAST : BlockFacing.WEST;
        }

        /** Plan section 18.2: the transporter, after the other equipment and before power is routed to it. */
        void transporter() {
            for (BlockCell pad : TRANSPORTER_PADS) {
                place(pad, dev.voidcraft.domain.transporter.TransporterTypes.PAD_BLOCK);
            }
            for (BlockCell emitter : TRANSPORTER_EMITTERS) {
                place(emitter, dev.voidcraft.domain.transporter.TransporterTypes.EMITTER_BLOCK, BlockFacing.DOWN);
            }
            place(TRANSPORTER_CONSOLE, ScenarioHulls.TRANSPORTER_CONSOLE, BlockFacing.WEST);
            place(TRANSPORTER_CORE, dev.voidcraft.domain.transporter.TransporterTypes.CORE_BLOCK, BlockFacing.WEST);
            place(PATTERN_BUFFER, dev.voidcraft.domain.transporter.TransporterTypes.BUFFER_BLOCK, BlockFacing.WEST);
        }

        /** The bus, the lock's feeds, and then conduit to every load that is still dark. */
        void power() {
            for (int z = AFT_WALL + 2; z <= SCREEN_Z - 1; z++) {
                BlockCell cell = new BlockCell(0, 1, z);
                if (!cell.equals(BREAKER)) {
                    ship.set(cell, CONDUIT);
                }
            }
            for (int x = -10; x <= -1; x++) {
                ship.set(new BlockCell(x, 1, AIRLOCK_Z), CONDUIT);
            }
            for (int x = -10; x <= -7; x++) {
                ship.set(new BlockCell(x, 4, AIRLOCK_Z), CONDUIT);
            }
            for (int y = 1; y <= 4; y++) {
                ship.set(new BlockCell(-10, y, AIRLOCK_Z - 1), CONDUIT);
            }
            ship.set(new BlockCell(-9, 1, AIRLOCK_Z - 1), CONDUIT);
            ship.set(new BlockCell(-9, 1, AIRLOCK_Z + 1), CONDUIT);
            // This exposed tube shares the beam's nose feed; the hidden-only router cannot cross its skin.
            ship.set(new BlockCell(1, 4, BOW - 1), CONDUIT);
            StrakePower wiring = new StrakePower(ship, volume, equipment.keySet());
            wiring.flood(WARP_CORE);
            wiring.feed(List.of(BEAM));
            // Include the authored tube branch once the beam's hidden run has reached the plant.
            wiring.flood(WARP_CORE);
            List<BlockCell> loads = new ArrayList<>();
            loads.addAll(LIFE_SUPPORT);
            loads.addAll(GRAVITY_GENERATORS);
            loads.addAll(HULL_FIELD_EMITTERS);
            loads.addAll(CLOAKING_DEVICES);
            loads.add(COMPUTER_CORE);
            loads.addAll(MAIN_ENGINES);
            loads.addAll(RETRO_ENGINES);
            loads.addAll(MANEUVERING);
            loads.addAll(LIFT_ENGINES);
            loads.addAll(DORSAL_ENGINES);
            loads.addAll(List.of(BEAM, LAUNCHER, SURVEY_ARRAY, SEARCH_ARRAY, POINT_DEFENSE, PORT_PHASER,
                    STARBOARD_PHASER, AFT_PHASER, TRACTOR, FORWARD_EMITTER, AFT_EMITTER, PORT_EMITTER,
                    STARBOARD_EMITTER, DORSAL_EMITTER, VENTRAL_EMITTER));
            loads.addAll(MAGAZINES);
            for (CameraMount camera : CAMERAS) {
                loads.add(camera.cell());
            }
            loads.addAll(OUTER_DOOR);
            loads.addAll(INNER_DOOR);
            loads.add(AIRLOCK_CONTROLLER);
            loads.add(TRANSPORTER_CORE);
            loads.add(PATTERN_BUFFER);
            // Last, so no earlier load is routed off the coils' forward run (the breaker test pins this).
            loads.addAll(WARP_COILS);
            wiring.feed(loads);
        }

        /** Whether a cell currently holds plain hull (never equipment, conduit, glass or a light). */
        private boolean plain(BlockCell cell) {
            Blueprint.Placement placed = ship.blocks().get(cell);
            if (placed == null || equipment.containsKey(cell)) {
                return false;
            }
            String path = placed.type().path();
            return path.equals("hull_plating") || path.equals("hull_plate") || path.equals("belt_armor")
                    || path.equals("hull_marking") || path.equals("hull_marking_light");
        }

        /** Lights, windows, ribs and skylights: everything that makes her look inhabited and finished. */
        void dress() {
            lettering();
            sideWindows(23, 33, 3, 5, 4, new int[] {-1, 1});
            sideWindows(24, 32, 7, 8, 4, new int[] {-1, 1});
            sideWindows(14, 21, 4, 5, 4, new int[] {1});
            navigationLights();
            for (int z = AFT_WALL + 3; z <= SCREEN_Z - 2; z += 3) {
                if (z != BRIDGE_BULKHEAD && z != ENGINEERING_BULKHEAD) {
                    for (int side : new int[] {-1, 1}) {
                        hang(new BlockCell(side * 3, 0, z));
                    }
                }
            }
            for (int z = -10; z <= 10; z += 5) {
                for (int side : new int[] {-1, 1}) {
                    skylight(side * 3, z);
                }
            }
            for (int z = -12; z <= 12; z += 6) {
                for (int side : new int[] {-1, 1}) {
                    rib(side, z);
                }
            }
        }

        /**
         * Her name in near-black paint along the top of each wing, letter tops pointing outboard so that it
         * reads upright from beside her: five-by-five block capitals, one cell apart.
         */
        private void lettering() {
            String[][] glyphs = {
                {"01111", "10000", "01110", "00001", "11110"},   // S
                {"11111", "00100", "00100", "00100", "00100"},   // T
                {"11110", "10001", "11110", "10010", "10001"},   // R
                {"01110", "10001", "11111", "10001", "10001"},   // A
                {"10010", "10100", "11000", "10100", "10010"},   // K
                {"11111", "10000", "11110", "10000", "11111"}};  // E
            for (int side : new int[] {1, -1}) {
                for (int letter = 0; letter < glyphs.length; letter++) {
                    for (int row = 0; row < 5; row++) {
                        for (int column = 0; column < 5; column++) {
                            if (glyphs[letter][row].charAt(column) != '1') {
                                continue;
                            }
                            // The glyph's top row is outboard: row 0 at the outer x.
                            int ax = 13 - row;
                            // Port reads aft to fore, starboard fore to aft: each reads upright from outboard.
                            int offset = letter * 6 + column;
                            int z = -37 + (side > 0 ? offset : 34 - offset);
                            paint(new BlockCell(side * ax, 0, z));
                        }
                    }
                }
            }
        }

        /** Paints the topmost plain hull cell of a column near-black. */
        private void paint(BlockCell column) {
            for (int y = 14; y >= 0; y--) {
                BlockCell cell = new BlockCell(column.x(), y, column.z());
                if (volume.contains(cell)) {
                    if (plain(cell) && volume.part(cell) == StrakeShape.Part.WING) {
                        ship.set(cell, StrakeSkin.TRIM);
                    }
                    return;
                }
            }
        }

        /** Red to port and green to starboard on the leading edge of each wing tip, and a white tail light. */
        private void navigationLights() {
            for (int side : new int[] {1, -1}) {
                BlockCell cell = new BlockCell(flank(side, 4, 10), 4, 10);
                ship.set(cell, new BlockTypeId("minecraft", side > 0 ? "red_stained_glass" : "green_stained_glass"));
            }
        }

        /** Replaces the whole thickness of the flank wall with glass in a block of rows, leaving pillars. */
        private void sideWindows(int fromZ, int toZ, int lowY, int highY, int pillarEvery, int[] sides) {
            for (int side : sides) {
                for (int z = fromZ; z <= toZ; z++) {
                    if ((z - fromZ) % pillarEvery == pillarEvery - 1) {
                        continue;
                    }
                    for (int y = lowY; y <= highY; y++) {
                        int x = 0;
                        while (volume.interior(new BlockCell(x, y, z))) {
                            x += side;
                        }
                        List<BlockCell> wall = new ArrayList<>();
                        while (volume.contains(new BlockCell(x, y, z)) && plain(new BlockCell(x, y, z))) {
                            wall.add(new BlockCell(x, y, z));
                            x += side;
                        }
                        // Only glaze a wall that is open to the sky on its outer face.
                        if (!wall.isEmpty() && !volume.contains(new BlockCell(x, y, z))) {
                            wall.forEach(cell -> ship.set(cell, WINDOW));
                        }
                    }
                }
            }
        }

        /** A light strip hung from the deckhead over a deck cell. */
        private void hang(BlockCell column) {
            int top = -1;
            for (int y = 2; y <= 12; y++) {
                if (volume.interior(new BlockCell(column.x(), y, column.z()))) {
                    top = y;
                }
            }
            BlockCell cell = new BlockCell(column.x(), top, column.z());
            if (top > 0 && !ship.blocks().containsKey(cell)) {
                ship.set(cell, StrakeSkin.LAMP);
            }
        }

        /** A roof window over the main hall: glass through the deckhead's one layer of skin. */
        private void skylight(int x, int z) {
            for (int y = 12; y >= 2; y--) {
                BlockCell cell = new BlockCell(x, y, z);
                if (volume.contains(cell)) {
                    BlockCell below = new BlockCell(x, y - 1, z);
                    if (plain(cell) && volume.interior(below) && volume.depth(cell) == 1) {
                        ship.set(cell, WINDOW);
                    }
                    return;
                }
            }
        }

        /** A structural rib standing against the flank wall, floor to deckhead. */
        private void rib(int side, int z) {
            int x = 0;
            while (volume.interior(new BlockCell(x + side, 3, z))) {
                x += side;
            }
            for (int y = 2; y <= 12; y++) {
                BlockCell cell = new BlockCell(x, y, z);
                if (volume.interior(cell) && !ship.blocks().containsKey(cell)) {
                    ship.set(cell, RIB);
                }
            }
        }

        /** Fails loudly if any equipment cell was overwritten, so a bad pass cannot ship a dark ship. */
        void verify() {
            for (Map.Entry<BlockCell, BlockTypeId> entry : equipment.entrySet()) {
                Blueprint.Placement placed = ship.blocks().get(entry.getKey());
                if (placed == null || !placed.type().equals(entry.getValue())) {
                    throw new IllegalStateException("USS Strake: " + entry.getValue() + " at " + entry.getKey()
                            + " was overwritten by " + (placed == null ? "air" : placed.type().toString()));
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
                        StationRoles.OPERATIONS, StationRoles.COMPUTER, StationRoles.AUTOMATION,
                        StationRoles.DEFENSE, StationRoles.TRANSPORTER),
                PowerTypes.GENERATOR, WARP_CORE.size(),
                dev.voidcraft.domain.warp.WarpCoilTypes.COIL, WARP_COILS.size(),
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
                ThrusterTypes.MAIN_ENGINE, MAIN_ENGINES.size() + RETRO_ENGINES.size() + DORSAL_ENGINES.size(),
                ThrusterTypes.MANEUVERING_THRUSTER, MANEUVERING.size(),
                ThrusterTypes.LIFT_ENGINE, LIFT_ENGINES.size(),
                AtmosphereTypes.LIFE_SUPPORT, LIFE_SUPPORT.size(),
                AtmosphereTypes.AIRLOCK_CONTROLLER, 1,
                AtmosphereTypes.DOOR, OUTER_DOOR.size() + INNER_DOOR.size(),
                HullCameraTypes.HULL_CAMERA, CAMERAS.size(),
                GravityGeneratorTypes.GENERATOR, GRAVITY_GENERATORS.size(),
                ComputerCoreTypes.CORE, 1,
                HullFieldTypes.EMITTER, HULL_FIELD_EMITTERS.size(),
                CloakingDeviceTypes.DEVICE, CLOAKING_DEVICES.size(),
                dev.voidcraft.domain.transporter.TransporterTypes.CORE, 1,
                dev.voidcraft.domain.transporter.TransporterTypes.PAD, TRANSPORTER_PADS.size(),
                dev.voidcraft.domain.transporter.TransporterTypes.EMITTER, TRANSPORTER_EMITTERS.size(),
                dev.voidcraft.domain.transporter.TransporterTypes.PATTERN_BUFFER, 1);
    }

    /** A hull camera site. */
    public record CameraMount(BlockCell cell, BlockFacing facing) {
    }

}
