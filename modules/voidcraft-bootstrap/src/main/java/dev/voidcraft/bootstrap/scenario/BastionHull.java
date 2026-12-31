package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.computer.ComputerCoreTypes;
import dev.voidcraft.domain.ewar.EwarTypes;
import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.domain.hangar.HangarConsoleTypes;
import dev.voidcraft.domain.hullfield.CloakingDeviceTypes;
import dev.voidcraft.domain.hullfield.HullFieldTypes;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.transit.TurboliftTypes;
import dev.voidcraft.domain.viewscreen.HullCameraTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.station.StationRoles;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The USS Bastion: a 190 x 80 x 40 wedge-hulled capital assault warship (plan revision 4,
 * {@code docs/uss-bastion.md}, ADR-0150).
 *
 * <p>Like the {@link EndeavourHull} nothing here is a fixture: every mount, reactor, emitter, engine, console and
 * door is an ordinary block, and production discovery authors each component from it. Unlike the Endeavour the
 * hull is too large to lay by hand cell by cell, so its <i>shape</i> is the plan's closed-form wedge
 * ({@link #inside}), its armour is the plan's depth layering, and its <i>fittings</i> are read from two plan
 * tables bundled as resources ({@value #EXTERIOR} — the 802 exterior mounts — and {@value #INTERIOR} — reactors,
 * shield and hull-field emitters, magazines). Those tables are the output of the plan's validation model
 * (ray-checked arcs, magazine association, shield classification), so the generator places, it does not design.
 *
 * <p>Coordinates are relative to the assembler plate's centre: {@code y = 0} is the keel layer, {@code +Z} the
 * bow, {@code +X} port, {@code +Y} up (ADR-0062). Decks are five apart: floors at {@code y = 4, 9, 14, 19, 24, 29}
 * (D6 up to D1) with four cells of headroom each.
 *
 * <p>Power is real conduit. {@link BastionPower} routes one ship-wide grid, a shortest path per powered thing
 * through her armour and deck plating (preferring them to open air, taking outer skin only as a last resort, never a
 * walkway). Anything left unreached is listed in {@link BastionPower.Report#unreached()}, which
 * {@code BastionHullTest} asserts is empty; the build itself does not throw.
 */
public final class BastionHull {

    /** Her scenario and picker name. */
    public static final String SHIP_NAME = "USS Bastion";

    static final String EXTERIOR = "/voidcraft/bastion/exterior.csv";
    static final String INTERIOR = "/voidcraft/bastion/interior.csv";

    // ------------------------------------------------------------------ frame

    public static final int X_MIN = -40;
    public static final int X_MAX = 39;
    public static final int Y_MIN = 0;
    public static final int Y_MAX = 39;
    public static final int Z_MIN = -95;
    public static final int Z_MAX = 94;
    static final int NX = X_MAX - X_MIN + 1;
    static final int NY = Y_MAX - Y_MIN + 1;
    static final int NZ = Z_MAX - Z_MIN + 1;

    /** Deck floors, D6 (lowest) to D1, and the deckhead over D1. */
    public static final int[] FLOORS = {4, 9, 14, 19, 24, 29};
    static final int DECKHEAD = 34;
    /** Usable interior: at least this deep inside the hull (three armour layers, a liner, then air). */
    static final int INTERIOR_DEPTH = 5;
    /** The bow's forward rows carry two more armour layers. */
    static final int BOW_ARMOUR_Z = 83;

    // ------------------------------------------------------------------ blocks

    static final BlockTypeId ABLATIVE = id("ablative_plate");
    static final BlockTypeId CAPITAL_PLATE = id("capital_hull_plate");
    static final BlockTypeId BELT = ScenarioHulls.BELT_ARMOR;
    static final BlockTypeId SPALL = id("spall_liner");
    static final BlockTypeId REACTIVE = id("reactive_plate");
    static final BlockTypeId CAPITAL_ARMOR = id("capital_armor");
    static final BlockTypeId DECK = ScenarioHulls.PLATING;
    static final BlockTypeId RIB = ScenarioHulls.STRUCTURAL_RIB;
    static final BlockTypeId BULKHEAD = AtmosphereTypes.BULKHEAD_PLATING;
    static final BlockTypeId WALL_PANEL = id("wall_panel");
    static final BlockTypeId LIGHT = ScenarioHulls.LIGHT_STRIP;
    static final BlockTypeId WINDOW = AtmosphereTypes.VIEWPORT_PANEL;
    static final BlockTypeId VIEWSCREEN = id("viewscreen");
    static final BlockTypeId SLAB = new BlockTypeId("minecraft", "smooth_stone_slab");
    static final BlockTypeId STEP = new BlockTypeId("minecraft", "smooth_stone");

    static final BlockTypeId CAPTAIN_CONSOLE = id("captain_console");
    static final BlockTypeId SCIENCE_CONSOLE = id("science_console");
    static final BlockTypeId VIEWSCREEN_CONSOLE = id("viewscreen_console");
    static final BlockTypeId OPERATIONS_CONSOLE = id("operations_console");

    static final BlockTypeId REACTOR = id("reactor_core_capital");
    static final BlockTypeId STORAGE = id("power_storage_capital");
    static final BlockTypeId BREAKER = PowerTypes.BREAKER_BLOCK;
    static final BlockTypeId CLOAK = CloakingDeviceTypes.DEVICE_CAPITAL_BLOCK;
    static final BlockTypeId GRAVITY = id("gravity_generator_capital");
    static final BlockTypeId LIFE_SUPPORT = id("life_support_unit_capital");
    static final BlockTypeId BREACH_FIELD = HullFieldTypes.BREACH_FIELD_BLOCK;

    private static BlockTypeId id(String path) {
        return new BlockTypeId("voidcraft", path);
    }

    // ------------------------------------------------------------------ the shape (plan section 2)

    static double halfWidth(int z) {
        return z <= -55 ? 40.0 : 40.0 - 24.0 * (z + 55) / 149.0;
    }

    static double top(int z) {
        return z <= 0 ? 39.0 : 39.0 - 9.0 * z / 94.0;
    }

    static double keel(int z) {
        return z <= 20 ? 0.0 : 6.0 * (z - 20) / 74.0;
    }

    /**
     * Whether a cell is inside her hull: the plan's wedge with chamfered shoulders (a convex hexagonal section).
     *
     * @return true for a hull cell
     */
    public static boolean inside(int x, int y, int z) {
        if (z < Z_MIN || z > Z_MAX || x < X_MIN || x > X_MAX || y < Y_MIN || y > Y_MAX) {
            return false;
        }
        double h = halfWidth(z);
        double ax = Math.abs(x + 0.5);
        if (ax > h) {
            return false;
        }
        double e = Math.max(0.0, ax - (h - 8));
        return keel(z) <= y && y <= top(z) - e && y >= keel(z) + e * 0.5;
    }

    /** Depth from the outside (1 = skin), capped at 7, computed once by six face-erosions as the plan model does. */
    static final class Shape {
        static final byte[] DEPTH = depths();

        private static byte[] depths() {
            boolean[] cur = new boolean[NX * NY * NZ];
            byte[] depth = new byte[cur.length];
            for (int x = X_MIN; x <= X_MAX; x++) {
                for (int y = Y_MIN; y <= Y_MAX; y++) {
                    for (int z = Z_MIN; z <= Z_MAX; z++) {
                        if (inside(x, y, z)) {
                            cur[index(x, y, z)] = true;
                            depth[index(x, y, z)] = 1;
                        }
                    }
                }
            }
            for (int d = 2; d <= 7; d++) {
                boolean[] next = new boolean[cur.length];
                for (int x = X_MIN; x <= X_MAX; x++) {
                    for (int y = Y_MIN; y <= Y_MAX; y++) {
                        for (int z = Z_MIN; z <= Z_MAX; z++) {
                            int i = index(x, y, z);
                            if (cur[i] && at(cur, x + 1, y, z) && at(cur, x - 1, y, z) && at(cur, x, y + 1, z)
                                    && at(cur, x, y - 1, z) && at(cur, x, y, z + 1) && at(cur, x, y, z - 1)) {
                                next[i] = true;
                                depth[i] = (byte) d;
                            }
                        }
                    }
                }
                cur = next;
            }
            return depth;
        }

        private static boolean at(boolean[] grid, int x, int y, int z) {
            return inGrid(x, y, z) && grid[index(x, y, z)];
        }
    }

    static boolean inGrid(int x, int y, int z) {
        return x >= X_MIN && x <= X_MAX && y >= Y_MIN && y <= Y_MAX && z >= Z_MIN && z <= Z_MAX;
    }

    static int index(int x, int y, int z) {
        return ((x - X_MIN) * NY + (y - Y_MIN)) * NZ + (z - Z_MIN);
    }

    /** @return depth from the outside: 0 outside her, 1 her skin, up to 7 */
    public static int depth(int x, int y, int z) {
        return inGrid(x, y, z) ? Shape.DEPTH[index(x, y, z)] : 0;
    }

    /** @return whether the cell is usable interior (depth at least {@value #INTERIOR_DEPTH}, more in the bow) */
    public static boolean interior(int x, int y, int z) {
        return depth(x, y, z) >= (z >= BOW_ARMOUR_Z ? INTERIOR_DEPTH + 1 : INTERIOR_DEPTH);
    }

    // ------------------------------------------------------------------ the bridge (D2, plan section 10)

    public static final int BRIDGE_FLOOR = 24;
    public static final int BRIDGE_AFT = 30;
    public static final int SCREEN_Z = 58;
    public static final int SCREEN_HALF_WIDTH = 10;
    public static final int SCREEN_LOW = 25;
    public static final int SCREEN_HIGH = 28;
    static final int BRIDGE_WALL = 15;

    public static final BlockCell HELM = new BlockCell(-3, 25, 54);
    public static final BlockCell TACTICAL = new BlockCell(2, 25, 54);
    public static final BlockCell CAPTAIN = new BlockCell(0, 25, 48);
    public static final BlockCell VIEWER = new BlockCell(2, 25, 48);
    public static final BlockCell OPERATIONS = new BlockCell(-3, 25, 48);
    public static final BlockCell SCIENCE = new BlockCell(-15, 25, 52);
    public static final BlockCell DEFENSE_CONSOLE = new BlockCell(-15, 25, 50);
    public static final BlockCell AUTOMATION_CONSOLE = new BlockCell(-15, 25, 48);
    public static final BlockCell DAMAGE_CONTROL = new BlockCell(-15, 25, 46);
    public static final BlockCell ENGINEERING = new BlockCell(14, 25, 52);
    public static final BlockCell COMPUTER_STATION = new BlockCell(14, 25, 48);
    /** Where a player is put aboard: the bridge centreline between Helm/Tactical and the Captain's console. */
    public static final BlockCell BRIDGE_STANDING = new BlockCell(0, 25, 51);

    // ------------------------------------------------------------------ access, airlocks, bays

    /** Stairwells: two side-by-side three-wide flights (switchback), ten cells long, at these corners. */
    public static final List<BlockCell> STAIRWELLS = List.of(new BlockCell(6, 0, -62), new BlockCell(-12, 0, -62),
            new BlockCell(6, 0, 6), new BlockCell(-12, 0, 6));
    static final int STAIR_LENGTH = 10;
    /** Turbolift shafts: a pad in every deck the shaft passes. */
    public static final List<BlockCell> TURBOLIFTS = List.of(new BlockCell(3, 0, -40), new BlockCell(3, 0, 20));
    /** Transverse bulkheads, every deck, with a three-wide doorway on the centreline. */
    public static final int[] BULKHEADS = {-56, -16, 26, 60};
    static final int CORRIDOR_HALF = 1;

    /** Airlocks on D4, port and starboard, inside the plan's exterior keep-out (no mount within reach). */
    public static final int AIRLOCK_Z = -11;
    static final int AIRLOCK_FLOOR = 14;
    /** The outermost hull cell at the lock's door height, port; starboard is its mirror ({@code -1 - x}). */
    static final int PORT_OUTER_X = outermost(AIRLOCK_FLOOR + 1, AIRLOCK_Z);
    static final int PORT_INNER_X = PORT_OUTER_X - 3;
    public static final BlockCell PORT_AIRLOCK_CONTROLLER = new BlockCell(PORT_OUTER_X - 2, AIRLOCK_FLOOR,
            AIRLOCK_Z + 1);
    public static final BlockCell STBD_AIRLOCK_CONTROLLER = new BlockCell(-1 - (PORT_OUTER_X - 2), AIRLOCK_FLOOR,
            AIRLOCK_Z + 1);

    /** @return the largest x still inside her hull at this height and row */
    static int outermost(int y, int z) {
        int x = X_MAX;
        while (x > 0 && !inside(x, y, z)) {
            x--;
        }
        return x;
    }

    /**
     * The transporter room (D4): eleven by eleven, walled, with the through-corridor's lane along its centreline and
     * its four-pad transporter on the port side (ADR-0157, plan section 18.3).
     */
    public static final BlockRegion TRANSPORTER_ROOM = BlockRegion.between(new BlockCell(-5, 15, -30),
            new BlockCell(5, 18, -20));

    /** Her four transporter pads, set into the D4 floor, aft pair first. */
    public static final List<BlockCell> TRANSPORTER_PADS = List.of(new BlockCell(3, 14, -28),
            new BlockCell(5, 14, -28), new BlockCell(3, 14, -26), new BlockCell(5, 14, -26));
    /** The emitter four cells over each pad, in the same order. */
    public static final List<BlockCell> TRANSPORTER_EMITTERS = List.of(new BlockCell(3, 18, -28),
            new BlockCell(5, 18, -28), new BlockCell(3, 18, -26), new BlockCell(5, 18, -26));
    /** Her Transporter Operations console, facing SOUTH, its operator at {@code (4, 15, -20)}. */
    public static final BlockCell TRANSPORTER_CONSOLE = new BlockCell(4, 15, -21);
    /** Her CAPITAL transporter core, against the starboard wall, facing EAST. */
    public static final BlockCell TRANSPORTER_CORE = new BlockCell(-5, 15, -28);
    /** The capital holographic projector table (plan section 18.5, B13), two cells in front of the console. */
    public static final BlockCell HOLO_PROJECTOR = new BlockCell(4, 15, -23);
    /** Her two CAPITAL pattern buffers, against the starboard wall, facing EAST. */
    public static final List<BlockCell> PATTERN_BUFFERS = List.of(new BlockCell(-5, 15, -26),
            new BlockCell(-5, 15, -24));

    static final int POD_FLOOR = 14;
    static final int POD_ROW = -6;
    static final int POD_MOUTH_X = outermost(POD_FLOOR + 1, POD_ROW);
    static final int POD_INNER_X = POD_MOUTH_X - 4;
    /** The two escape-pod bays (D4), each opening sideways through her flank inside the airlock keep-out. */
    public static final HangarSite PORT_POD_BAY = new HangarSite("Port Pod Bay", HangarCraft.ESCAPE_POD,
            BlockRegion.between(new BlockCell(POD_INNER_X - 5, POD_FLOOR + 1, POD_ROW - 2),
                    new BlockCell(POD_INNER_X, POD_FLOOR + 5, POD_ROW + 2)),
            new BlockCell(POD_MOUTH_X, POD_FLOOR + 2, POD_ROW), BlockFacing.EAST,
            List.of(
                    new BlockCell(POD_MOUTH_X, POD_FLOOR + 1, POD_ROW),
                    new BlockCell(POD_MOUTH_X, POD_FLOOR + 2, POD_ROW)),
            new BlockCell(POD_INNER_X - 2, POD_FLOOR + 1, POD_ROW));
    public static final HangarSite STBD_POD_BAY = new HangarSite("Stbd Pod Bay", HangarCraft.ESCAPE_POD,
            BlockRegion.between(new BlockCell(-1 - POD_INNER_X, POD_FLOOR + 1, POD_ROW - 2),
                    new BlockCell(-1 - (POD_INNER_X - 5), POD_FLOOR + 5, POD_ROW + 2)),
            new BlockCell(-1 - POD_MOUTH_X, POD_FLOOR + 2, POD_ROW), BlockFacing.WEST,
            List.of(new BlockCell(-1 - POD_MOUTH_X, POD_FLOOR + 1, POD_ROW),
                    new BlockCell(-1 - POD_MOUTH_X, POD_FLOOR + 2, POD_ROW)),
            new BlockCell(-1 - (POD_INNER_X - 2), POD_FLOOR + 1, POD_ROW));
    public static final List<HangarSite> POD_BAYS = List.of(PORT_POD_BAY, STBD_POD_BAY);

    // ------------------------------------------------------------------ plan tables

    /** One fitting from a plan table. */
    public record Fitting(String kind, String tag, BlockCell cell, BlockFacing facing) {
    }

    private static List<Fitting> exteriorTable;
    private static List<Fitting> interiorTable;

    /** @return the 802 exterior mounts, in table order */
    public static synchronized List<Fitting> exterior() {
        if (exteriorTable == null) {
            exteriorTable = read(EXTERIOR, true);
        }
        return exteriorTable;
    }

    /** @return the interior systems from the plan table: reactors, shield and hull-field emitters, magazines */
    public static synchronized List<Fitting> interiorTable() {
        if (interiorTable == null) {
            interiorTable = read(INTERIOR, false);
        }
        return interiorTable;
    }

    private static List<Fitting> read(String resource, boolean faced) {
        List<Fitting> out = new ArrayList<>();
        try (InputStream in = BastionHull.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("missing resource " + resource);
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                String[] f = line.split(",");
                if (faced) {
                    out.add(new Fitting(f[0], f[1], new BlockCell(Integer.parseInt(f[2]), Integer.parseInt(f[3]),
                            Integer.parseInt(f[4])), BlockFacing.valueOf(f[5].trim())));
                } else {
                    out.add(new Fitting(f[0], f[1], new BlockCell(Integer.parseInt(f[2]), Integer.parseInt(f[3]),
                            Integer.parseInt(f[4])), null));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return List.copyOf(out);
    }

    /** @return how many exterior fittings of a block kind the table holds */
    public static int count(String kind) {
        int n = 0;
        for (Fitting f : exterior()) {
            if (f.kind().equals(kind)) {
                n++;
            }
        }
        for (Fitting f : interiorTable()) {
            if (f.kind().equals(kind)) {
                n++;
            }
        }
        return n;
    }

    // ------------------------------------------------------------------ hand-placed interior systems

    /** Capital storage: 64, two decks of the engineering storage room (plan R4.2: 16 per bus). */
    public static final List<BlockCell> STORAGE_BANK = storageBank();
    /** Breakers: 20, in main engineering's deck (5 per bus). */
    public static final List<BlockCell> BREAKERS = breakers();
    /** Cloaking devices: 8, rooms A (D4) and B (D5). */
    public static final List<BlockCell> CLOAKS = cloaks();
    public static final List<BlockCell> GRAVITY_GENERATORS = gravity();
    /**
     * Her warp drive (Issue #43, ADR-0171 D2): eight CAPITAL warp coils along the walls of decks 1 and 3 beside the
     * aft gravity generators, two each side, fed from the ship-wide conduit tree like every other system.
     */
    public static final List<BlockCell> WARP_COILS = warpCoils();
    public static final List<BlockCell> LIFE_SUPPORT_UNITS = lifeSupport();
    /** Computer cores A/B (D1) and C/D (D5, secondary engineering). */
    public static final List<BlockCell> COMPUTER_CORES = List.of(new BlockCell(16, 30, 8), new BlockCell(-17, 30, 8),
            new BlockCell(6, 10, 28), new BlockCell(-6, 10, 28));
    /** Breach-field projectors at the citadels (ADR-0148). */
    public static final List<BlockCell> BREACH_FIELDS = List.of(new BlockCell(8, 5, -72), new BlockCell(-8, 5, -72),
            new BlockCell(8, 10, -72), new BlockCell(-8, 10, -72));

    private static List<BlockCell> storageBank() {
        List<BlockCell> out = new ArrayList<>();
        for (int floor : new int[] {4, 9}) {
            for (int z = -52; z <= -46; z += 2) {
                for (int x : new int[] {4, 6, 8, 10, -5, -7, -9, -11}) {
                    out.add(new BlockCell(x, floor + 1, z));
                }
            }
        }
        // Use existing cells from the upper bank for twenty individually protected feeder batteries.
        List<BlockCell> breakers = breakers();
        out.subList(out.size() - breakers.size(), out.size()).clear();
        for (BlockCell breaker : breakers) {
            out.add(BastionPower.protectedBattery(breaker));
        }
        return List.copyOf(out);
    }

    private static List<BlockCell> breakers() {
        List<BlockCell> out = new ArrayList<>();
        for (int z = -44; z <= -26; z += 2) {
            out.add(new BlockCell(4, 4, z));
            out.add(new BlockCell(-5, 4, z));
        }
        return List.copyOf(out);
    }

    private static List<BlockCell> cloaks() {
        List<BlockCell> out = new ArrayList<>();
        for (int floor : new int[] {14, 9}) {
            for (int x = -10; x <= -7; x++) {
                out.add(new BlockCell(x, floor + 1, -36));
            }
        }
        return List.copyOf(out);
    }

    private static List<BlockCell> gravity() {
        List<BlockCell> out = new ArrayList<>();
        for (int i = 0; i < FLOORS.length; i++) {
            int z = i % 2 == 0 ? -40 : 40;
            out.add(new BlockCell(17, FLOORS[i] + 1, z));
            out.add(new BlockCell(-18, FLOORS[i] + 1, z));
        }
        return List.copyOf(out);
    }

    private static List<BlockCell> warpCoils() {
        List<BlockCell> out = new ArrayList<>();
        for (int i : new int[] {0, 2}) {
            for (int z : new int[] {-42, -44}) {
                out.add(new BlockCell(17, FLOORS[i] + 1, z));
                out.add(new BlockCell(-18, FLOORS[i] + 1, z));
            }
        }
        return List.copyOf(out);
    }

    private static List<BlockCell> lifeSupport() {
        List<BlockCell> out = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            out.add(new BlockCell(22, FLOORS[i] + 1, -30));
            out.add(new BlockCell(-23, FLOORS[i] + 1, 0));
        }
        // The isolated maintenance hall has its own supply. Only this room touches the aft overhead unit.
        out.add(new BlockCell(0, 33, -91));
        return List.copyOf(out);
    }

    /** A console: where it stands and what it is. */
    public record Console(BlockCell cell, BlockTypeId type, BlockFacing facing, String station) {
    }

    /** Every console (plan section 10: 51), bridge first. */
    public static final List<Console> CONSOLES = consoles();

    private static List<Console> consoles() {
        List<Console> c = new ArrayList<>();
        // Bridge: every console type there is.
        c.add(new Console(HELM, ScenarioHulls.HELM_CONSOLE, BlockFacing.NORTH, "bridge"));
        c.add(new Console(TACTICAL, ScenarioHulls.TACTICAL_CONSOLE, BlockFacing.NORTH, "bridge"));
        c.add(new Console(CAPTAIN, CAPTAIN_CONSOLE, BlockFacing.NORTH, "bridge"));
        c.add(new Console(VIEWER, VIEWSCREEN_CONSOLE, BlockFacing.NORTH, "bridge"));
        c.add(new Console(OPERATIONS, OPERATIONS_CONSOLE, BlockFacing.NORTH, "bridge"));
        c.add(new Console(SCIENCE, SCIENCE_CONSOLE, BlockFacing.EAST, "bridge"));
        c.add(new Console(DEFENSE_CONSOLE, ScenarioHulls.DEFENSE_CONSOLE, BlockFacing.EAST, "bridge"));
        c.add(new Console(AUTOMATION_CONSOLE, ScenarioHulls.AUTOMATION_CONSOLE, BlockFacing.EAST, "bridge"));
        c.add(new Console(DAMAGE_CONTROL, ScenarioHulls.DAMAGE_CONTROL_CONSOLE, BlockFacing.EAST, "bridge"));
        c.add(new Console(ENGINEERING, ScenarioHulls.ENGINEERING_CONSOLE, BlockFacing.WEST, "bridge"));
        c.add(new Console(COMPUTER_STATION, ScenarioHulls.COMPUTER_STATION, BlockFacing.WEST, "bridge"));
        // Main engineering (D6): the same eleven, along both sides of the centreline.
        BlockTypeId[] all = {
                ScenarioHulls.HELM_CONSOLE,
                ScenarioHulls.TACTICAL_CONSOLE,
                ScenarioHulls.ENGINEERING_CONSOLE,
            OPERATIONS_CONSOLE, SCIENCE_CONSOLE, CAPTAIN_CONSOLE, ScenarioHulls.DAMAGE_CONTROL_CONSOLE,
            VIEWSCREEN_CONSOLE, ScenarioHulls.COMPUTER_STATION, ScenarioHulls.AUTOMATION_CONSOLE,
            ScenarioHulls.DEFENSE_CONSOLE};
        for (int i = 0; i < all.length; i++) {
            boolean port = i % 2 == 0;
            int z = -43 + (i / 2) * 3;
            c.add(new Console(new BlockCell(port ? 5 : -6, 5, z), all[i], port ? BlockFacing.WEST : BlockFacing.EAST,
                    "main engineering"));
        }
        // Secondary engineering (D5).
        c.add(new Console(
                new BlockCell(5, 10, 12),
                ScenarioHulls.ENGINEERING_CONSOLE,
                BlockFacing.WEST,
                "secondary engineering"));
        c.add(new Console(
                new BlockCell(5, 10, 16),
                ScenarioHulls.DAMAGE_CONTROL_CONSOLE,
                BlockFacing.WEST,
                "secondary engineering"));
        c.add(new Console(new BlockCell(5, 10, 20), OPERATIONS_CONSOLE, BlockFacing.WEST, "secondary engineering"));
        c.add(new Console(
                new BlockCell(-6, 10, 12),
                ScenarioHulls.COMPUTER_STATION,
                BlockFacing.EAST,
                "secondary engineering"));
        c.add(new Console(
                new BlockCell(-6, 10, 16),
                ScenarioHulls.DEFENSE_CONSOLE,
                BlockFacing.EAST,
                "secondary engineering"));
        // Spinal fire control (D3).
        c.add(new Console(
                new BlockCell(-3, 20, 36),
                ScenarioHulls.TACTICAL_CONSOLE,
                BlockFacing.NORTH,
                "spinal fire control"));
        c.add(new Console(
                new BlockCell(3, 20, 36),
                ScenarioHulls.TACTICAL_CONSOLE,
                BlockFacing.NORTH,
                "spinal fire control"));
        c.add(new Console(
                new BlockCell(5, 20, 32),
                ScenarioHulls.COMPUTER_STATION,
                BlockFacing.WEST,
                "spinal fire control"));
        c.add(new Console(
                new BlockCell(-6, 20, 32),
                ScenarioHulls.DAMAGE_CONTROL_CONSOLE,
                BlockFacing.EAST,
                "spinal fire control"));
        // Port and starboard galleries (D3).
        for (int side : new int[] {1, -1}) {
            String name = side > 0 ? "port gallery" : "starboard gallery";
            int x = side > 0 ? 16 : -17;
            BlockFacing f = side > 0 ? BlockFacing.WEST : BlockFacing.EAST;
            c.add(new Console(new BlockCell(x, 20, -4), ScenarioHulls.TACTICAL_CONSOLE, f, name));
            c.add(new Console(new BlockCell(x, 20, -2), ScenarioHulls.DAMAGE_CONTROL_CONSOLE, f, name));
            c.add(new Console(new BlockCell(x, 20, 0), ScenarioHulls.COMPUTER_STATION, f, name));
        }
        // Dorsal (D1) and ventral (D6) stations.
        c.add(new Console(
                new BlockCell(5, 30, -24),
                ScenarioHulls.TACTICAL_CONSOLE,
                BlockFacing.WEST,
                "dorsal station"));
        c.add(new Console(
                new BlockCell(5, 30, -22),
                ScenarioHulls.COMPUTER_STATION,
                BlockFacing.WEST,
                "dorsal station"));
        c.add(new Console(
                new BlockCell(-6, 5, -24),
                ScenarioHulls.TACTICAL_CONSOLE,
                BlockFacing.EAST,
                "ventral station"));
        c.add(new Console(
                new BlockCell(-6, 5, -22),
                ScenarioHulls.COMPUTER_STATION,
                BlockFacing.EAST,
                "ventral station"));
        // Aft gallery (D4).
        c.add(new Console(new BlockCell(5, 15, -86), ScenarioHulls.TACTICAL_CONSOLE, BlockFacing.WEST, "aft gallery"));
        c.add(new Console(
                new BlockCell(5, 15, -84),
                ScenarioHulls.DAMAGE_CONTROL_CONSOLE,
                BlockFacing.WEST,
                "aft gallery"));
        c.add(new Console(new BlockCell(5, 15, -82), ScenarioHulls.COMPUTER_STATION, BlockFacing.WEST, "aft gallery"));
        // Forward torpedo rooms A (D3) and B (D4).
        c.add(new Console(
                new BlockCell(5, 20, 70),
                ScenarioHulls.TACTICAL_CONSOLE,
                BlockFacing.WEST,
                "torpedo room A"));
        c.add(new Console(
                new BlockCell(-6, 20, 70),
                ScenarioHulls.COMPUTER_STATION,
                BlockFacing.EAST,
                "torpedo room A"));
        c.add(new Console(
                new BlockCell(5, 15, 70),
                ScenarioHulls.TACTICAL_CONSOLE,
                BlockFacing.WEST,
                "torpedo room B"));
        c.add(new Console(
                new BlockCell(-6, 15, 70),
                ScenarioHulls.COMPUTER_STATION,
                BlockFacing.EAST,
                "torpedo room B"));
        // Aft torpedo room (D6) and tractor control (D6).
        c.add(new Console(
                new BlockCell(-6, 5, -86),
                ScenarioHulls.TACTICAL_CONSOLE,
                BlockFacing.EAST,
                "aft torpedo room"));
        c.add(new Console(
                new BlockCell(-6, 5, -84),
                ScenarioHulls.COMPUTER_STATION,
                BlockFacing.EAST,
                "aft torpedo room"));
        c.add(new Console(new BlockCell(5, 5, -12), OPERATIONS_CONSOLE, BlockFacing.WEST, "tractor control"));
        return List.copyOf(c);
    }

    /** The pod bays' hangar consoles, inboard of each bay. */
    public static final List<BlockCell> HANGAR_CONSOLES = List.of(
            new BlockCell(POD_INNER_X - 6, POD_FLOOR + 1, POD_ROW - 3),
            new BlockCell(-1 - (POD_INNER_X - 6), POD_FLOOR + 1, POD_ROW - 3));

    private BastionHull() {
    }

    // ------------------------------------------------------------------ the build

    private static Blueprint cached;

    /**
     * Her blocks. Built once and shared: the hull is ~190k blocks and the conduit routing is deterministic.
     *
     * @return the blueprint, relative to the plate centre
     */
    public static synchronized Blueprint blueprint() {
        if (cached == null) {
            cached = build().ship;
        }
        return cached;
    }

    private static Blueprint streamedCache;
    private static Blueprint magazineCache;

    /**
     * Her blocks less her magazines: what the stream lays. ADR-0049 keeps a magazine on the first live tube it is
     * associated with, and discovery of a streamed hull is not ordered tube-before-magazine (measured: one magazine in
     * 48 went to the wrong tube), so the magazines are loaded in one commit after every tube is discovered
     * ({@link #magazineLoad()}).
     *
     * @return the streamed blueprint
     */
    public static synchronized Blueprint streamed() {
        if (streamedCache == null) {
            Blueprint all = blueprint();
            Blueprint hull = new Blueprint();
            Blueprint load = new Blueprint();
            for (Map.Entry<BlockCell, Blueprint.Placement> e : all.blocks().entrySet()) {
                Blueprint target = e.getValue().type().equals(MAGAZINE) ? load : hull;
                if (e.getValue().facing().isPresent()) {
                    target.set(e.getKey(), e.getValue().type(), e.getValue().facing().get());
                } else {
                    target.set(e.getKey(), e.getValue().type());
                }
            }
            all.rooms().forEach(hull::name);
            streamedCache = hull;
            magazineCache = load;
        }
        return streamedCache;
    }

    /** @return her 48 capital magazines, committed once her tubes are discovered */
    public static synchronized Blueprint magazineLoad() {
        streamed();
        return magazineCache;
    }

    static final BlockTypeId MAGAZINE = id("launcher_magazine_capital");

    /** @return a fresh build with its power report, for tests and lint */
    static Build build() {
        Build b = new Build();
        b.hull();
        b.decks();
        b.bulkheads();
        b.stairs();
        b.bridge();
        b.airlocks();
        b.podBays();
        b.transporterRoom();
        b.transporterFitOut();
        b.fittings();
        b.power = BastionPower.route(b);
        b.bridgeDressing();
        PresetDroneBays.BASTION.install(b.ship);
        b.nameDecks();
        return b;
    }

    /** A build in progress: the blueprint, plus which cells are walkways a conduit must never take. */
    static final class Build {
        final Blueprint ship = new Blueprint();
        /** Cells that must stay clear for people: corridors, doorways, stairs, the bridge, locks, bays. */
        final boolean[] keepClear = new boolean[NX * NY * NZ];
        /** Fittings: cells that hold a component and must not be overwritten by a later fitting. */
        final Map<BlockCell, String> fitted = new LinkedHashMap<>();
        /** Every cell a conduit must reach, in placement order. */
        final List<BlockCell> powered = new ArrayList<>();
        BastionPower.Report power;

        BlockTypeId at(int x, int y, int z) {
            Blueprint.Placement p = ship.blocks().get(new BlockCell(x, y, z));
            return p == null ? null : p.type();
        }

        void clear(int x, int y, int z) {
            ship.clear(new BlockCell(x, y, z));
            if (inGrid(x, y, z)) {
                keepClear[index(x, y, z)] = true;
            }
        }

        void walk(int x, int y, int z) {
            if (inGrid(x, y, z)) {
                keepClear[index(x, y, z)] = true;
            }
        }

        boolean clearAt(int x, int y, int z) {
            return inGrid(x, y, z) && keepClear[index(x, y, z)];
        }

        /**
         * Plan section 7.3, step 4: each deck's corridors by its name, D6 (lowest) to D1, at the walkway cell on her
         * centreline nearest midships, so the transporter's landing markers read D1 to D6, not DECK n.
         */
        void nameDecks() {
            for (int deck = 0; deck < FLOORS.length; deck++) {
                int y = FLOORS[deck] + 1;
                for (int offset = 0; offset <= Z_MAX - Z_MIN; offset++) {
                    int z = offset % 2 == 0 ? offset / 2 : -(offset + 1) / 2;
                    if (z < Z_MIN || z > Z_MAX) {
                        continue;
                    }
                    if (clearAt(0, y, z) && at(0, y, z) == null) {
                        ship.name(new BlockCell(0, y, z), "D" + (FLOORS.length - deck));
                        break;
                    }
                }
            }
        }

        void fit(BlockCell cell, BlockTypeId type, BlockFacing facing, String what, boolean needsPower) {
            if (clearAt(cell.x(), cell.y(), cell.z()) && !what.startsWith("console") && !what.startsWith("hangar")
                    && !what.equals("viewscreen")) {
                throw new IllegalStateException("USS Bastion: " + what + " at " + cell + " stands in a walkway");
            }
            String before = fitted.putIfAbsent(cell, what);
            if (before != null) {
                throw new IllegalStateException("USS Bastion: " + what + " at " + cell + " collides with " + before);
            }
            if (facing == null) {
                ship.set(cell, type);
            } else {
                ship.set(cell, type, facing);
            }
            if (needsPower) {
                powered.add(cell);
            }
        }

        // ---- shell and decks

        void hull() {
            for (int x = X_MIN; x <= X_MAX; x++) {
                for (int y = Y_MIN; y <= Y_MAX; y++) {
                    for (int z = Z_MIN; z <= Z_MAX; z++) {
                        int d = depth(x, y, z);
                        if (d == 0) {
                            continue;
                        }
                        BlockTypeId type = armour(d, z);
                        if (type != null) {
                            ship.set(new BlockCell(x, y, z), type);
                        }
                    }
                }
            }
        }

        static BlockTypeId armour(int d, int z) {
            boolean bow = z >= BOW_ARMOUR_Z;
            return switch (d) {
                case 1 -> ABLATIVE;
                case 2 -> bow ? REACTIVE : CAPITAL_PLATE;
                case 3 -> bow ? CAPITAL_ARMOR : BELT;
                case 4 -> bow ? CAPITAL_PLATE : SPALL;
                case 5 -> bow ? BELT : null;
                default -> null;
            };
        }

        void decks() {
            for (int x = X_MIN; x <= X_MAX; x++) {
                for (int z = Z_MIN; z <= Z_MAX; z++) {
                    for (int y = Y_MIN; y <= Y_MAX; y++) {
                        if (!interior(x, y, z)) {
                            continue;
                        }
                        if (isFloor(y) || y == DECKHEAD) {
                            boolean lamp = Math.floorMod(z, 6) == 0 && (x == 0 || Math.floorMod(x, 8) == 4);
                            ship.set(new BlockCell(x, y, z), y != FLOORS[0] && lamp ? LIGHT : DECK);
                        } else if (y > DECKHEAD) {
                            ship.set(new BlockCell(x, y, z), RIB);
                        } else if (y < FLOORS[0]) {
                            ship.set(new BlockCell(x, y, z), RIB);
                        } else if (Math.abs(x + 0.5) <= CORRIDOR_HALF + 0.5 && y <= floorUnder(y) + 3) {
                            walk(x, y, z);
                        }
                    }
                }
            }
        }

        void bulkheads() {
            for (int z : BULKHEADS) {
                for (int x = X_MIN; x <= X_MAX; x++) {
                    for (int floor : FLOORS) {
                        for (int y = floor + 1; y <= floor + 4; y++) {
                            if (!interior(x, y, z)) {
                                continue;
                            }
                            boolean door = Math.abs(x + 0.5) <= CORRIDOR_HALF + 0.5 && y <= floor + 3;
                            if (door) {
                                clear(x, y, z);
                            } else {
                                ship.set(new BlockCell(x, y, z), BULKHEAD);
                            }
                        }
                    }
                }
            }
        }

        /**
         * Switchback stairs of half steps (no jumping): a flight climbs five cells over ten, the next flight climbs
         * back the other way in the lane beside it, and each flight's head cuts its own lane out of the floor above.
         */
        void stairs() {
            for (BlockCell well : STAIRWELLS) {
                for (int k = 0; k + 1 < FLOORS.length; k++) {
                    int floor = FLOORS[k];
                    int lane = well.x() + (k % 2 == 0 ? 0 : 3);
                    boolean north = k % 2 == 1;
                    if (!flightFits(lane, floor, well.z())) {
                        continue;
                    }
                    for (int i = 0; i < STAIR_LENGTH; i++) {
                        int z = north ? well.z() + STAIR_LENGTH - 1 - i : well.z() + i;
                        int halfSteps = i + 1;
                        for (int dx = 0; dx < 3; dx++) {
                            int x = lane + dx;
                            for (int y = floor + 1; y <= floor + 5 + 4; y++) {
                                clear(x, y, z);
                            }
                            int full = halfSteps / 2;
                            for (int y = floor + 1; y <= floor + full; y++) {
                                ship.set(new BlockCell(x, y, z), STEP);
                            }
                            if (halfSteps % 2 == 1) {
                                ship.set(new BlockCell(x, floor + full + 1, z), SLAB);
                            }
                            if (i == STAIR_LENGTH - 1) {
                                ship.set(new BlockCell(x, floor + 5, z), DECK);
                            }
                        }
                    }
                }
            }
        }

        private boolean flightFits(int lane, int floor, int z0) {
            for (int dx = 0; dx < 3; dx++) {
                for (int i = 0; i < STAIR_LENGTH; i++) {
                    for (int y = floor; y <= floor + 9 && y <= DECKHEAD; y++) {
                        if (!interior(lane + dx, y, z0 + i)) {
                            return false;
                        }
                    }
                }
            }
            return floor + 5 < DECKHEAD + 1;
        }

        void bridge() {
            int floor = BRIDGE_FLOOR;
            for (int z = BRIDGE_AFT; z < SCREEN_Z; z++) {
                for (int x = -BRIDGE_WALL; x <= BRIDGE_WALL - 1; x++) {
                    for (int y = floor + 1; y <= floor + 4; y++) {
                        boolean wall = x == -BRIDGE_WALL || x == BRIDGE_WALL - 1;
                        if (wall && !(z >= 39 && z <= 46)) {
                            ship.set(new BlockCell(x, y, z), WALL_PANEL);
                        } else {
                            clear(x, y, z);
                        }
                    }
                }
            }
            // Aft wall with its doorway.
            for (int x = -BRIDGE_WALL; x <= BRIDGE_WALL - 1; x++) {
                for (int y = floor + 1; y <= floor + 4; y++) {
                    if (Math.abs(x + 0.5) <= CORRIDOR_HALF + 0.5 && y <= floor + 3) {
                        clear(x, y, BRIDGE_AFT - 1);
                    } else {
                        ship.set(new BlockCell(x, y, BRIDGE_AFT - 1), WALL_PANEL);
                    }
                }
            }
            // The wings, out to real glass through the flank armour (plan: z 39..46, windows z 40..45, y 26..27).
            for (int z = 39; z <= 46; z++) {
                for (int x = X_MIN; x <= X_MAX; x++) {
                    if (Math.abs(x + 0.5) < BRIDGE_WALL) {
                        continue;
                    }
                    for (int y = floor + 1; y <= floor + 4; y++) {
                        int d = depth(x, y, z);
                        if (d == 0) {
                            continue;
                        }
                        boolean glass = z >= 40 && z <= 45 && y >= 26 && y <= 27;
                        if (d >= INTERIOR_DEPTH) {
                            clear(x, y, z);
                        } else if (glass) {
                            ship.set(new BlockCell(x, y, z), WINDOW);
                        }
                    }
                }
            }
            // Behind the screen is the armoured bow void, a dead end on this deck: the screen's feed runs there.
            for (int x = -CORRIDOR_HALF - 1; x <= CORRIDOR_HALF; x++) {
                for (int y = floor + 1; y <= floor + 4; y++) {
                    keepClear[index(x, y, SCREEN_Z + 1)] = false;
                }
            }
            // The main viewscreen: the forward bulkhead itself, 21 wide and 4 high.
            for (int x = -SCREEN_HALF_WIDTH; x <= SCREEN_HALF_WIDTH; x++) {
                for (int y = SCREEN_LOW; y <= SCREEN_HIGH; y++) {
                    fit(new BlockCell(x, y, SCREEN_Z), VIEWSCREEN, BlockFacing.NORTH, "viewscreen", true);
                }
            }
            for (int x = -BRIDGE_WALL; x <= BRIDGE_WALL - 1; x++) {
                for (int y = floor + 1; y <= floor + 4; y++) {
                    if (Math.abs(x) > SCREEN_HALF_WIDTH || y > SCREEN_HIGH) {
                        ship.set(new BlockCell(x, y, SCREEN_Z), WALL_PANEL);
                    }
                }
            }
        }

        /**
         * Makes the bridge read as a bridge, after power is routed so no conduit path is changed: light strips frame
         * the main viewscreen (as the Endeavour's do) and wash the deck in front of it, a lit runner leads from the
         * aft doorway up the centreline to the screen, a lit ring marks the command well round the Captain's
         * console, and a shoulder-height light band runs down both bridge walls. Only plain deck plating and wall
         * panels are swapped for light strips, so the block count, every fitting and every conduit stay where they
         * were, and nothing is added to a walkway.
         */
        void bridgeDressing() {
            int floor = BRIDGE_FLOOR;
            // The screen's frame: a lit column either side, a lit lintel above and a footlight below.
            for (int y = SCREEN_LOW; y <= SCREEN_HIGH; y++) {
                relight(-SCREEN_HALF_WIDTH - 1, y, SCREEN_Z, WALL_PANEL);
                relight(SCREEN_HALF_WIDTH + 1, y, SCREEN_Z, WALL_PANEL);
            }
            for (int x = -SCREEN_HALF_WIDTH - 1; x <= SCREEN_HALF_WIDTH + 1; x++) {
                relight(x, SCREEN_HIGH + 1, SCREEN_Z - 1, DECK);
                relight(x, floor, SCREEN_Z - 1, DECK);
            }
            // The centreline runner, aft doorway to the screen.
            for (int z = BRIDGE_AFT; z < SCREEN_Z - 1; z++) {
                relight(0, floor, z, DECK);
                relight(-1, floor, z, DECK);
            }
            // The command well round the Captain's console.
            int cx = CAPTAIN.x();
            int cz = CAPTAIN.z();
            for (int dx = -5; dx <= 5; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    if (Math.abs(dx) == 5 || Math.abs(dz) == 3) {
                        relight(cx + dx, floor, cz + dz, DECK);
                    }
                }
            }
            // A light band at shoulder height down both walls.
            for (int z = BRIDGE_AFT; z < SCREEN_Z; z += 2) {
                relight(-BRIDGE_WALL, floor + 3, z, WALL_PANEL);
                relight(BRIDGE_WALL - 1, floor + 3, z, WALL_PANEL);
            }
        }

        private void relight(int x, int y, int z, BlockTypeId only) {
            if (only.equals(at(x, y, z))) {
                ship.set(new BlockCell(x, y, z), LIGHT);
            }
        }

        void airlocks() {
            for (int side : new int[] {1, -1}) {
                int outer = side > 0 ? PORT_OUTER_X : -1 - PORT_OUTER_X;
                int inner = side > 0 ? PORT_INNER_X : -1 - PORT_INNER_X;
                // The passage from the corridor out to the inner door.
                int from = side > 0 ? CORRIDOR_HALF + 1 : -CORRIDOR_HALF - 2;
                for (int x = Math.min(from, inner); x <= Math.max(from, inner); x++) {
                    for (int y = AIRLOCK_FLOOR + 1; y <= AIRLOCK_FLOOR + 3; y++) {
                        if (x != inner) {
                            clear(x, y, AIRLOCK_Z);
                        }
                    }
                }
                // The lock: two by two between the doors.
                for (int x = Math.min(inner, outer) + 1; x < Math.max(inner, outer); x++) {
                    for (int z = AIRLOCK_Z; z <= AIRLOCK_Z + 1; z++) {
                        for (int y = AIRLOCK_FLOOR + 1; y <= AIRLOCK_FLOOR + 2; y++) {
                            clear(x, y, z);
                        }
                        ship.set(new BlockCell(x, AIRLOCK_FLOOR + 3, z), BULKHEAD);
                        ship.set(new BlockCell(x, AIRLOCK_FLOOR, z), BULKHEAD);
                    }
                }
                for (int y = AIRLOCK_FLOOR + 1; y <= AIRLOCK_FLOOR + 2; y++) {
                    fit(new BlockCell(outer, y, AIRLOCK_Z), AtmosphereTypes.PRESSURE_DOOR, null, "outer door", false);
                    fit(new BlockCell(inner, y, AIRLOCK_Z), AtmosphereTypes.PRESSURE_DOOR, null, "inner door", false);
                    ship.set(new BlockCell(outer, y, AIRLOCK_Z + 1), BULKHEAD);
                    ship.set(new BlockCell(inner, y, AIRLOCK_Z + 1), BULKHEAD);
                }
                // Sealed around the passage where the armour was cut.
                ship.set(new BlockCell(outer, AIRLOCK_FLOOR + 3, AIRLOCK_Z), BULKHEAD);
                ship.set(new BlockCell(inner, AIRLOCK_FLOOR + 3, AIRLOCK_Z), BULKHEAD);
                BlockCell controller = side > 0 ? PORT_AIRLOCK_CONTROLLER : STBD_AIRLOCK_CONTROLLER;
                fit(controller, AtmosphereTypes.AIRLOCK_CONTROLLER_BLOCK, null, "airlock controller", true);
            }
        }

        void podBays() {
            for (HangarSite bay : POD_BAYS) {
                BlockRegion r = bay.bay();
                for (int x = r.min().x(); x <= r.max().x(); x++) {
                    for (int y = r.min().y(); y <= r.max().y(); y++) {
                        for (int z = r.min().z(); z <= r.max().z(); z++) {
                            clear(x, y, z);
                        }
                    }
                }
                // The launch tube out through the flank armour to the hatch.
                int step = bay.outward() == BlockFacing.EAST ? 1 : -1;
                int edge = step > 0 ? r.max().x() : r.min().x();
                for (int x = edge + step; x != bay.mouth().x(); x += step) {
                    for (int y = POD_FLOOR + 1; y <= POD_FLOOR + 2; y++) {
                        clear(x, y, POD_ROW);
                    }
                }
                for (BlockCell door : bay.door()) {
                    fit(door, AtmosphereTypes.PRESSURE_DOOR, null, "pod hatch", false);
                }
                // A walkway from the corridor to the bay.
                int from = step > 0 ? CORRIDOR_HALF + 1 : -CORRIDOR_HALF - 2;
                for (int x = Math.min(from, edge); x <= Math.max(from, edge); x++) {
                    for (int y = POD_FLOOR + 1; y <= POD_FLOOR + 3; y++) {
                        if (interior(x, y, POD_ROW)) {
                            clear(x, y, POD_ROW);
                        }
                    }
                }
            }
            for (BlockCell console : HANGAR_CONSOLES) {
                fit(console, HangarConsoleTypes.CONSOLE_BLOCK, console.x() > 0 ? BlockFacing.WEST : BlockFacing.EAST,
                        "hangar console", true);
            }
        }

        void transporterRoom() {
            BlockRegion r = TRANSPORTER_ROOM;
            for (int x = r.min().x() - 1; x <= r.max().x() + 1; x++) {
                for (int z = r.min().z() - 1; z <= r.max().z() + 1; z++) {
                    for (int y = r.min().y(); y <= r.max().y(); y++) {
                        boolean wall = x < r.min().x() || x > r.max().x() || z < r.min().z() || z > r.max().z();
                        boolean lane = Math.abs(x + 0.5) <= CORRIDOR_HALF + 0.5 && y <= r.min().y() + 2;
                        if (wall && !lane) {
                            ship.set(new BlockCell(x, y, z), WALL_PANEL);
                        } else if (lane) {
                            // The through-corridor's lane and both doorways stay clear for people.
                            clear(x, y, z);
                        } else {
                            // The rest is air the transporter fit-out may stand in; it is walled off from conduit
                            // routing once the fit-out is placed.
                            ship.clear(new BlockCell(x, y, z));
                        }
                    }
                }
            }
        }

        /**
         * Plan section 18.3: the four-pad transporter (B1 to B12) and its accent lights (B14), then every air cell
         * left in the room, and its floor and deckhead lights, marked as walkway so no conduit takes them.
         */
        void transporterFitOut() {
            for (BlockCell pad : TRANSPORTER_PADS) {
                fit(pad, dev.voidcraft.domain.transporter.TransporterTypes.PAD_BLOCK, null, "transporter pad",
                        false);
            }
            for (BlockCell emitter : TRANSPORTER_EMITTERS) {
                fit(emitter, dev.voidcraft.domain.transporter.TransporterTypes.EMITTER_BLOCK, BlockFacing.DOWN,
                        "transporter emitter", false);
            }
            fit(TRANSPORTER_CONSOLE, ScenarioHulls.TRANSPORTER_CONSOLE, BlockFacing.SOUTH,
                    "console (transporter room)", true);
            fit(TRANSPORTER_CORE, dev.voidcraft.domain.transporter.TransporterTypes.CORE_CAPITAL_BLOCK,
                    BlockFacing.EAST, "transporter core", true);
            for (BlockCell buffer : PATTERN_BUFFERS) {
                fit(buffer, dev.voidcraft.domain.transporter.TransporterTypes.BUFFER_CAPITAL_BLOCK, BlockFacing.EAST,
                        "pattern buffer", true);
            }
            // Plan section 18.5, B13: the capital projector table between the console and the pads.
            fit(HOLO_PROJECTOR, dev.voidcraft.domain.transporter.TransporterTypes.PROJECTOR_CAPITAL_BLOCK,
                    BlockFacing.SOUTH, "holo projector", true);
            for (int z = -29; z <= -25; z++) {
                fit(new BlockCell(6, 17, z), LIGHT, null, "transporter light", false);
            }
            for (int z = -29; z <= -23; z++) {
                fit(new BlockCell(-6, 17, z), LIGHT, null, "transporter light", false);
            }
            BlockRegion r = TRANSPORTER_ROOM;
            for (int x = r.min().x(); x <= r.max().x(); x++) {
                for (int y = r.min().y(); y <= r.max().y(); y++) {
                    for (int z = r.min().z(); z <= r.max().z(); z++) {
                        if (at(x, y, z) == null) {
                            walk(x, y, z);
                        }
                    }
                }
            }
            for (int x : new int[] {4, 0, -4}) {
                for (int z : new int[] {-24, -30}) {
                    walk(x, r.min().y() - 1, z);
                    walk(x, r.max().y() + 1, z);
                }
            }
        }

        // ---- fittings

        void fittings() {
            for (Fitting f : exterior()) {
                fit(f.cell(), blockOf(f.kind()), f.facing(), f.kind() + " " + f.tag(), true);
            }
            for (Fitting f : interiorTable()) {
                boolean magazine = f.kind().startsWith("launcher_magazine");
                fit(f.cell(), blockOf(f.kind()), null, f.kind() + " " + f.tag(), !magazine);
            }
            for (BlockCell c : STORAGE_BANK) {
                fit(c, STORAGE, null, "storage", true);
            }
            for (BlockCell c : BREAKERS) {
                fit(c, BREAKER, null, "breaker", true);
            }
            for (BlockCell c : CLOAKS) {
                fit(c, CLOAK, null, "cloaking device", true);
            }
            for (BlockCell c : GRAVITY_GENERATORS) {
                fit(c, GRAVITY, null, "gravity generator", true);
            }
            for (BlockCell c : WARP_COILS) {
                fit(c, dev.voidcraft.domain.component.GradedBlocks.variant(
                        dev.voidcraft.domain.warp.WarpCoilTypes.COIL_BLOCK,
                        dev.voidcraft.model.component.ComponentGrade.CAPITAL), null, "warp coil", true);
            }
            for (BlockCell c : LIFE_SUPPORT_UNITS) {
                fit(c, LIFE_SUPPORT, null, "life support", true);
            }
            for (BlockCell c : COMPUTER_CORES) {
                fit(c, ComputerCoreTypes.CORE_BLOCK, BlockFacing.NORTH, "computer core", true);
            }
            for (BlockCell c : BREACH_FIELDS) {
                fit(c, BREACH_FIELD, null, "breach field", true);
            }
            for (Console c : CONSOLES) {
                fit(c.cell(), c.type(), c.facing(), "console (" + c.station() + ")", true);
            }
            for (BlockCell shaft : TURBOLIFTS) {
                for (int floor : FLOORS) {
                    if (interior(shaft.x(), floor, shaft.z()) && interior(shaft.x(), floor + 4, shaft.z())) {
                        fit(new BlockCell(shaft.x(), floor, shaft.z()), TurboliftTypes.TURBOLIFT_BLOCK, null,
                                "turbolift pad", false);
                    }
                }
            }
        }
    }

    static boolean isFloor(int y) {
        for (int f : FLOORS) {
            if (f == y) {
                return true;
            }
        }
        return false;
    }

    static int floorUnder(int y) {
        int best = FLOORS[0];
        for (int f : FLOORS) {
            if (f < y) {
                best = f;
            }
        }
        return best;
    }

    /** The block a plan-table kind is placed as. */
    static BlockTypeId blockOf(String kind) {
        return switch (kind) {
            case "tractor_emitter_capital" -> TractorTypes.EMITTER_CAPITAL_BLOCK;
            case "hull_camera" -> id("hull_camera");
            default -> id(kind);
        };
    }

    // ------------------------------------------------------------------ what discovery must author

    /** @return the stations and component counts the build must discover before she counts as built */
    public static ScenarioBuild.Fitted fitted() {
        return fitted(true);
    }

    /**
     * @param magazines whether to count her magazines (the stream lays none; {@link #magazineLoad()} does)
     * @return the stations and component counts
     */
    public static ScenarioBuild.Fitted fitted(boolean magazines) {
        return ScenarioBuild.fitted(
                List.of(StationRoles.HELM, StationRoles.TACTICAL, StationRoles.ENGINEERING, StationRoles.SCIENCE,
                        StationRoles.CAPTAIN, StationRoles.DAMAGE_CONTROL, StationRoles.VIEWSCREEN,
                        StationRoles.OPERATIONS, StationRoles.COMPUTER, StationRoles.AUTOMATION,
                        StationRoles.DEFENSE, StationRoles.TRANSPORTER),
                PowerTypes.GENERATOR, count("reactor_core_capital"),
                PowerTypes.STORAGE, STORAGE_BANK.size(),
                PowerTypes.BREAKER, BREAKERS.size(),
                ShieldEmitterTypes.EMITTER, count("shield_emitter_capital"),
                HullFieldTypes.EMITTER, count("hull_field_emitter_capital"),
                CloakingDeviceTypes.DEVICE, CLOAKS.size(),
                WeaponTypes.SPINAL_MOUNT, count("spinal_mount_capital"),
                WeaponTypes.BEAM_MOUNT, count("beam_mount_capital"),
                WeaponTypes.PHASER_ARRAY, count("phaser_array_capital"),
                LauncherTypes.LAUNCHER_MOUNT, count("launcher_mount_capital"),
                LauncherTypes.MAGAZINE, magazines ? count("launcher_magazine_capital") : 0,
                PointDefenseTypes.MOUNT, count("pointdefense_mount_capital"),
                TractorTypes.EMITTER, count("tractor_emitter_capital"),
                SensorTypes.SEARCH_ARRAY, count("search_array_capital"),
                SensorTypes.SURVEY_ARRAY, count("survey_array_capital"),
                EwarTypes.JAMMER_ARRAY, count("jammer_array_capital"),
                EwarTypes.DECOY_LAUNCHER, count("decoy_launcher_capital"),
                ThrusterTypes.MAIN_ENGINE, count("main_engine_capital"),
                ThrusterTypes.LIFT_ENGINE, count("lift_engine_capital"),
                ThrusterTypes.MANEUVERING_THRUSTER, count("thruster_capital"),
                HullCameraTypes.HULL_CAMERA, count("hull_camera"),
                GravityGeneratorTypes.GENERATOR, GRAVITY_GENERATORS.size(),
                dev.voidcraft.domain.warp.WarpCoilTypes.COIL, WARP_COILS.size(),
                AtmosphereTypes.LIFE_SUPPORT, LIFE_SUPPORT_UNITS.size(),
                AtmosphereTypes.AIRLOCK_CONTROLLER, 2,
                ComputerCoreTypes.CORE, COMPUTER_CORES.size(),
                TurboliftTypes.TURBOLIFT, turboliftPads(),
                dev.voidcraft.domain.transporter.TransporterTypes.CORE, 1,
                dev.voidcraft.domain.transporter.TransporterTypes.PAD, TRANSPORTER_PADS.size(),
                dev.voidcraft.domain.transporter.TransporterTypes.EMITTER, TRANSPORTER_EMITTERS.size(),
                dev.voidcraft.domain.transporter.TransporterTypes.PATTERN_BUFFER, PATTERN_BUFFERS.size());
    }

    /** @return how many turbolift pads her shafts carry */
    public static int turboliftPads() {
        int n = 0;
        for (BlockCell shaft : TURBOLIFTS) {
            for (int floor : FLOORS) {
                if (interior(shaft.x(), floor, shaft.z()) && interior(shaft.x(), floor + 4, shaft.z())) {
                    n++;
                }
            }
        }
        return n;
    }

    /** @return the weapon mounts: spinal, beam, phaser, torpedo and point defense */
    public static int weaponMounts() {
        return count("spinal_mount_capital") + count("beam_mount_capital") + count("phaser_array_capital")
                + count("launcher_mount_capital") + count("pointdefense_mount_capital");
    }

    /**
     * Where a hull-relative point stands about one of her airlocks.
     *
     * @param port the port lock, or the starboard
     * @return the zone function the airlock keeper uses
     */
    static java.util.function.Function<ModelPoint, SandboxScenario.Zone> airlockZones(boolean port) {
        return p -> {
            double x = port ? p.x() : -p.x();
            double y = p.y();
            double z = p.z();
            double lockLow = PORT_INNER_X + 1;
            double lockHigh = PORT_OUTER_X;
            if (z >= AIRLOCK_Z && z < AIRLOCK_Z + 2 && y >= AIRLOCK_FLOOR + 1 - 0.5 && y < AIRLOCK_FLOOR + 3
                    && x >= lockLow && x < lockHigh) {
                return SandboxScenario.Zone.LOCK;
            }
            if (z >= AIRLOCK_Z - 2 && z < AIRLOCK_Z + 3 && y >= AIRLOCK_FLOOR - 5 && y < AIRLOCK_FLOOR + 3.5
                    && x >= lockHigh && x < lockHigh + 5) {
                return SandboxScenario.Zone.OUTSIDE;
            }
            if (z >= AIRLOCK_Z - 1 && z < AIRLOCK_Z + 2 && y >= AIRLOCK_FLOOR + 0.5 && y < AIRLOCK_FLOOR + 3.5
                    && x >= lockLow - 4 && x < lockLow - 1) {
                return SandboxScenario.Zone.INSIDE;
            }
            return SandboxScenario.Zone.ELSEWHERE;
        };
    }
}
