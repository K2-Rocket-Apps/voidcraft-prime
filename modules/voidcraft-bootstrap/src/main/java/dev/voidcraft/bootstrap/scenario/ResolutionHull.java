package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.computer.ComputerCoreTypes;
import dev.voidcraft.domain.gravity.GravityGeneratorTypes;
import dev.voidcraft.domain.hullfield.CloakingDeviceTypes;
import dev.voidcraft.domain.hullfield.HullFieldTypes;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.transporter.TransporterTypes;
import dev.voidcraft.domain.warp.WarpCoilTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;

import java.util.List;

/**
 * The Resolution, the Endeavour's two-deck sister ship.
 *
 * <p>Same axes as {@link EndeavourHull}: {@code +Z} bow, {@code +X} port, {@code +Y} up, {@code y =
 * 0} the plate layer. Two decks. The lower deck's floor is {@code y = 1} (air {@code 2..4}); the
 * main deck's floor is {@code y = 5} (air {@code 6..8}, the bridge {@code 6..9}). The bridge is the
 * Endeavour's own, four blocks higher.
 *
 * <p>Two power grids: the upper one lives in the main deck's floor ({@code y = 5}), the lower one
 * in the lower deck's floor ({@code y = 1}). The one thing that joins them is {@link #BREAKER}, in
 * a pillar in the lower engine room.
 */
public final class ResolutionHull {
    public static final String SHIP_NAME = "Resolution";
    static final int FRONT = 19, STERN = -17, BOW2 = 16, STERN2 = -14;
    private static final BlockTypeId PLATING = ScenarioHulls.PLATING,
            PLATE = EndeavourHull.HULL_PLATE,
            RIB = ScenarioHulls.STRUCTURAL_RIB,
            LIGHT = mc("sea_lantern"),
            WINDOW = v("canopy_glass"),
            WALL = EndeavourHull.WALL_PANEL,
            BUS = PowerTypes.CONDUIT_BLOCK,
            PAINT = v("hull_marking_light"),
            TRIM = v("hull_marking"),
            ARMOUR = ScenarioHulls.BELT_ARMOR,
            LAMP = mc("sea_lantern"),
            GLASS = mc("light_blue_stained_glass"),
            LADDER = mc("ladder"),
            WOOL = mc("blue_wool"),
            PILLOW = mc("white_wool"),
            TABLE = mc("smooth_quartz"),
            LOCKER = mc("barrel"),
            BENCH = mc("polished_andesite"),
            IRON = mc("iron_block");

    /** Her warp scanner (ADR-0186), refitted to each version's class, and its bow cell between her arrays. */
    static final BlockTypeId WARP_SCANNER = v("warp_scanner_capital");
    static final BlockCell WARP_SCANNER_CELL = c(0, 9, 24);

    /** The two drive cores that add Transwarp and Riptide to plain Warp (ADR-0185), and their cells. */
    static final BlockTypeId TRANSWARP_CORE = v("transwarp_core_capital"),
            RIPTIDE_CORE = v("riptide_core_capital");
    static final BlockCell TRANSWARP_CELL = c(12, 2, -4), RIPTIDE_CELL = c(-12, 2, -13);

    public static final BlockCell BREAKER = c(0, 3, -12);
    static final int NX = 12, NY = 2, NF = -3, NB = -27;
    static final BlockCell BRIDGE_STANDING = c(0, 6, 14), OUTSIDE = c(-12, 0, 4);
    static final List<BlockCell> OUTER_DOOR = List.of(c(-6, 2, 4), c(-6, 3, 4)),
            INNER_DOOR = List.of(c(-3, 2, 4), c(-3, 3, 4));
    static final List<EndeavourHull.CameraMount> CAMERAS =
            List.of(
                    new EndeavourHull.CameraMount(c(0, 8, 27), BlockFacing.SOUTH),
                            new EndeavourHull.CameraMount(c(0, 7, STERN - 1), BlockFacing.NORTH),
                    new EndeavourHull.CameraMount(c(14, 9, 13), BlockFacing.EAST),
                            new EndeavourHull.CameraMount(c(-14, 9, 13), BlockFacing.WEST),
                    new EndeavourHull.CameraMount(c(0, 11, -2), BlockFacing.UP),
                            new EndeavourHull.CameraMount(c(0, 0, 0), BlockFacing.DOWN));

    static final List<BlockCell> CORES =
            List.of(
                    c(-1, 6, -9),
                    c(1, 6, -9),
                    c(0, 6, -10),
                    c(0, 6, -8),
                    c(-1, 2, -9),
                    c(1, 2, -9),
                    c(0, 2, -10),
                    c(0, 2, -8));
    static final List<ReservedCell> WARP_CELLS =
            List.of(
                    new ReservedCell(WARP_SCANNER_CELL, WARP_SCANNER, true, 0),
                    new ReservedCell(TRANSWARP_CELL, TRANSWARP_CORE, false, 0),
                    new ReservedCell(RIPTIDE_CELL, RIPTIDE_CORE, false, 0));
    static final List<ReservedCell> SENSOR_CELLS =
            List.of(
                    new ReservedCell(c(-1, 9, 24), cap(SensorTypes.SURVEY_ARRAY_BLOCK), false, 0),
                    new ReservedCell(c(1, 9, 24), cap(SensorTypes.SEARCH_ARRAY_BLOCK), false, 0),
                    new ReservedCell(c(-1, 3, BOW2), sup(v("deep_planet_scanner")), false, 150),
                    new ReservedCell(c(1, 3, BOW2), cap(v("planet_scanner")), false, 80),
                    new ReservedCell(c(0, 2, BOW2 + 1), sup(v("stellar_scanner")), false, 100),
                    new ReservedCell(c(0, 0, 13), sup(v("long_range_array")), false, 200),
                    new ReservedCell(c(0, 0, 11), cap(v("space_sensor")), false, 80));

    /** Every reserved cell, warp then sensors. */
    static List<ReservedCell> reservedCells() {
        List<ReservedCell> all = new java.util.ArrayList<>(WARP_CELLS);
        all.addAll(SENSOR_CELLS);
        return List.copyOf(all);
    }

    /**
     * A cell kept for a block another job registers: air or plating until then, the planned block refitted to the
     * version's class once it is registered.
     *
     * @param plannedWatts the planned draw at light, standard or capital class, from PR #1064's sensor numbers; 0
     *     when the block is already registered (it draws for itself) or its draw is not known yet (the warp blocks)
     */
    record ReservedCell(BlockCell cell, BlockTypeId planned, boolean air, int plannedWatts) {
        /** The planned draw in a class: four times at supercapital and ten times at strategic, as #1064 scales. */
        int plannedWatts(ComponentGrade grade) {
            return switch (grade) {
                case SUPERCAPITAL -> plannedWatts * 4;
                case STRATEGIC -> plannedWatts * 10;
                default -> plannedWatts;
            };
        }
    }

    private ResolutionHull() {}

    /** The first Resolution as offered in the sandbox. */
    public static Blueprint blueprint() {
        return ResolutionRefit.ONE.blueprint();
    }

    private static BlockTypeId v(String p) {
        return new BlockTypeId("voidcraft", p);
    }

    private static BlockTypeId mc(String p) {
        return new BlockTypeId("minecraft", p);
    }

    private static BlockTypeId cap(BlockTypeId t) {
        return GradedBlocks.variant(t, ComponentGrade.CAPITAL);
    }

    private static BlockTypeId sup(BlockTypeId t) {
        return GradedBlocks.variant(t, ComponentGrade.SUPERCAPITAL);
    }

    private static BlockTypeId light(BlockTypeId t) {
        return GradedBlocks.variant(t, ComponentGrade.LIGHT);
    }

    static BlockCell c(int x, int y, int z) {
        return new BlockCell(x, y, z);
    }

    static int half(int z) {
        return z < STERN || z > FRONT ? -1 : z == STERN ? 6 : z <= 15 ? 7 : z <= 17 ? 6 : 5;
    }

    static int half2(int z) {
        return z < STERN2 || z > BOW2
                ? -1
                : z == STERN2 ? 5 : z <= 10 ? 6 : z <= 13 ? 5 : z <= 15 ? 4 : 3;
    }

    static int roof(int z) {
        return z > 9 ? 10 : 9;
    }

    private static boolean in(int x, int z) {
        return half(z) >= 0 && Math.abs(x) <= half(z);
    }

    private static boolean in2(int x, int z) {
        return half2(z) >= 0 && Math.abs(x) <= half2(z);
    }

    private static boolean room(int x, int z, boolean low) {
        for (int a = -1; a <= 1; a++)
            for (int b = -1; b <= 1; b++)
                if (low ? !in2(x + a, z + b) : !in(x + a, z + b)) return false;
        return true;
    }

    private static void set(Blueprint s, int x, int y, int z, BlockTypeId t) {
        s.set(c(x, y, z), t);
    }

    private static void set(Blueprint s, int x, int y, int z, BlockTypeId t, BlockFacing f) {
        s.set(c(x, y, z), t, f);
    }

    private static void air(Blueprint s, int x, int y, int z, BlockTypeId t) {
        if (!s.blocks().containsKey(c(x, y, z))) set(s, x, y, z, t);
    }

    private static void bus(Blueprint s, int y, int z, int a, int b) {
        for (int x = a; x <= b; x++) set(s, x, y, z, BUS);
    }

    private static void riser(Blueprint s, int x, int z, int a, int b) {
        for (int y = a; y <= b; y++) set(s, x, y, z, BUS);
    }

    static Blueprint designBlueprint() {
        Blueprint s = new Blueprint();
        hull(s);
        nose(s);
        bridge(s);
        midships(s);
        engineering(s);
        lowerDeck(s);
        upperPower(s);
        lowerPower(s);
        fittings(s);
        saucer(s);
        shape(s);
        nacelles(s);
        droneBay(s);
        // the heavy trunk round the lower plant: ten supercapital cells carry what the instruments
        // and coils pull
        for (int z = -13; z <= -4; z++) set(s, 0, 1, z, PowerTypes.CONDUIT_SUPERCAPITAL_BLOCK);
        // the drive cores: Transwarp in the port nacelle on the upper grid, Riptide in the
        // starboard one on the lower grid,
        // each in place of one plating cell, so no room, block count or wiring changes
        set(s, NX, NY, NF - 1, TRANSWARP_CORE, BlockFacing.SOUTH);
        set(s, -NX, NY, -13, RIPTIDE_CORE, BlockFacing.SOUTH);
        s.name(c(0, 6, 11), "Bridge");
        s.name(c(0, 6, 5), "Midships");
        s.name(c(-4, 6, 6), "Captain's ready room");
        s.name(c(0, 6, -4), "Main engineering");
        s.name(c(5, 6, -15), "Drone bay");
        s.name(c(0, 2, 12), "Science lab and lookout");
        s.name(c(1, 2, 5), "Entry hall and mess");
        s.name(c(4, 2, -2), "Port cabin");
        s.name(c(-4, 2, -2), "Starboard cabin");
        s.name(c(0, 2, -7), "Lower engine room");
        return s;
    }

    // ---------------------------------------------------------------- the two decks
    private static void hull(Blueprint s) {
        for (int z = 2; z <= 6; z++) for (int x : new int[] {-5, 5}) set(s, x, 0, z, PLATE);
        for (int z = STERN2; z <= BOW2; z++)
            for (int x = -half2(z); x <= half2(z); x++)
                for (int y = 1; y <= 4; y++)
                    if (y == 1 || !room(x, z, true))
                        set(s, x, y, z, y == 1 ? PLATE : y == 2 ? PLATING : PAINT);
        for (int z = STERN; z <= FRONT; z++)
            for (int x = -half(z); x <= half(z); x++)
                for (int y = 5; y <= roof(z); y++) {
                    boolean shell = y == 5 || y == roof(z) || !room(x, z, false);
                    if (shell) set(s, x, y, z, y > 5 ? PAINT : room(x, z, false) ? PLATING : TRIM);
                }
        // one step in the roof where the bridge starts
        for (int x = -7; x <= 7; x++) set(s, x, 10, 10, PAINT);
        bulkhead(s, 9, 6, 8, 6);
        bulkhead(s, 0, 6, 8, 6);
        bulkhead(s, 8, 2, 4, 5);
        bulkhead(s, 1, 2, 4, 5);
        bulkhead(s, -5, 2, 4, 5);
        for (int z = STERN + 1; z <= 15; z++)
            if (Math.floorMod(z, 4) == 0)
                for (int x : new int[] {-7, 7}) {
                    set(s, x, 8, z, RIB);
                }
        for (int z = -15; z <= 8; z++)
            for (int x = -1; x <= 1; x++) set(s, x, 10, z, x == 0 ? PLATE : PAINT);
        for (int z = STERN + 2; z <= FRONT - 2; z += 3)
            if (half(z) == 7) for (int x : new int[] {-6, 6}) air(s, x, roof(z) - 1, z, LIGHT);
        for (int z : new int[] {-12, -8, 3, 7})
            for (int x : new int[] {-5, 5}) air(s, x, 4, z, LIGHT);
    }

    private static void bulkhead(Blueprint s, int z, int low, int high, int half) {
        for (int x = -half; x <= half; x++)
            for (int y = low; y <= high; y++)
                if (Math.abs(x) > 1 || y > low + 1) set(s, x, y, z, y > low ? PAINT : WALL);
    }

    /** z, half-width, lowest and highest y. */
    private static final int[][] NOSE = {
        {20, 4, 6, 9},
        {21, 4, 6, 9},
        {22, 3, 6, 9},
        {23, 3, 6, 9},
        {24, 2, 6, 8},
        {25, 2, 6, 8},
        {26, 1, 6, 8}
    };

    private static void nose(Blueprint s) {
        for (int[] r : NOSE)
            for (int x = -r[1]; x <= r[1]; x++)
                for (int y = r[2]; y <= r[3]; y++) set(s, x, y, r[0], y == r[2] ? TRIM : PAINT);
    }

    // ---------------------------------------------------------------- main deck rooms
    private static void bridge(Blueprint s) {
        // the Endeavour's bridge, console for console, four blocks up
        for (BlockCell k :
                List.of(
                        EndeavourHull.HELM,
                        EndeavourHull.TACTICAL,
                        EndeavourHull.CAPTAIN,
                        EndeavourHull.VIEWER,
                        EndeavourHull.OPERATIONS)) console(s, k, BlockFacing.NORTH);
        for (BlockCell k :
                List.of(
                        EndeavourHull.SCIENCE,
                        EndeavourHull.DAMAGE_CONTROL,
                        EndeavourHull.AUTOMATION_CONSOLE,
                        EndeavourHull.DEFENSE_CONSOLE)) console(s, k, BlockFacing.EAST);
        for (BlockCell k :
                List.of(
                        EndeavourHull.ENGINEERING,
                        EndeavourHull.BRIDGE_VIEWPORT,
                        EndeavourHull.COMPUTER_STATION)) console(s, k, BlockFacing.WEST);
        for (int x = -4; x <= 4; x++) {
            for (int y = 6; y <= 9; y++)
                set(s, x, y, FRONT, EndeavourHull.VIEWSCREEN, BlockFacing.NORTH);
            set(s, x, 10, FRONT, LIGHT);
        }
        for (int z = 10; z <= 15; z++)
            if (z != 13)
                for (int y = 7; y <= 8; y++)
                    for (int x : new int[] {-7, 7}) set(s, x, y, z, WINDOW);
    }

    private static void console(Blueprint s, BlockCell k, BlockFacing f) {
        s.set(c(k.x(), k.y() + 4, k.z()), EndeavourHull.blueprint().blocks().get(k).type(), f);
    }

    private static void midships(Blueprint s) {
        // the captain's ready room, starboard
        for (int z = 3; z <= 8; z++)
            for (int y = 6; y <= 8; y++) if (z != 6 || y == 8) set(s, -2, y, z, WALL);
        for (int x = -6; x <= -3; x++) for (int y = 6; y <= 8; y++) set(s, x, y, 3, WALL);
        for (int z = 5; z <= 7; z++) for (int y = 7; y <= 8; y++) set(s, -7, y, z, WINDOW);
        set(s, -5, 6, 5, TABLE);
        set(s, -5, 6, 6, TABLE);
        set(s, -6, 6, 8, LOCKER);
        set(s, -3, 8, 5, LIGHT);
        // two transporter pads, port side
        for (int x : new int[] {3, 4}) {
            set(s, x, 5, 6, TransporterTypes.PAD_BLOCK);
            set(s, x, 8, 6, TransporterTypes.EMITTER_BLOCK, BlockFacing.DOWN);
        }
        set(s, 4, 6, 8, ScenarioHulls.TRANSPORTER_CONSOLE, BlockFacing.NORTH);
        set(s, 6, 6, 6, TransporterTypes.CORE_BLOCK, BlockFacing.WEST);
        set(s, 6, 6, 7, TransporterTypes.BUFFER_BLOCK, BlockFacing.WEST);
        for (int z = 4; z <= 5; z++) set(s, 6, 6, z, AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK);
    }

    private static void plant(Blueprint s, int y, int z) {
        for (int[] d : new int[][] {{-1, 0}, {1, 0}, {0, -1}, {0, 1}}) {
            set(s, d[0], y, z + d[1], cap(PowerTypes.REACTOR_CORE_BLOCK));
            set(s, d[0], y + 1, z + d[1], LIGHT);
            set(s, d[0], y + 2, z + d[1], LIGHT);
        }
        for (int x : new int[] {-1, 1})
            for (int q : new int[] {-1, 1}) set(s, x, y + 2, z + q, LIGHT);
    }

    private static void engineering(Blueprint s) {
        plant(s, 6, -9);
        for (int y = 6; y <= 8; y++) set(s, 0, y, -9, BUS);
        set(s, 4, 6, -9, ScenarioHulls.ENGINEERING_CONSOLE, BlockFacing.WEST);
        set(s, 6, 6, -4, ComputerCoreTypes.CORE_BLOCK, BlockFacing.WEST);
        set(s, 6, 6, -11, cap(PowerTypes.STORAGE_BLOCK));
        for (int y = 6; y <= 7; y++) {
            set(s, -6, y, -15, LOCKER);
            set(s, -5, y, -15, LOCKER);
        }
    }

    // ---------------------------------------------------------------- lower deck rooms
    private static void lowerDeck(Blueprint s) {
        // the lookout: glass round the front of the lab
        for (int z = 11; z <= BOW2; z++)
            for (int x = -half2(z); x <= half2(z); x++)
                for (int y = 2; y <= 4; y++)
                    if (s.blocks().containsKey(c(x, y, z)) && !room(x, z, true))
                        set(s, x, y, z, y == 2 ? PLATING : WINDOW);
        for (int y = 2; y <= 4; y++) for (int x = -1; x <= 1; x++) set(s, x, y, BOW2, PAINT);
        set(s, -4, 2, 11, EndeavourHull.SCIENCE_CONSOLE, BlockFacing.EAST);
        for (int z = 11; z <= 12; z++) {
            set(s, 2, 2, z, IRON);
        }
        set(s, 4, 2, 10, LOCKER);
        set(s, 5, 2, 9, TABLE);
        set(s, -5, 2, 9, TABLE);
        // the airlock, starboard, at ground level
        for (int x = -5; x <= -4; x++) {
            for (int y = 2; y <= 4; y++) {
                set(s, x, y, 3, WALL);
                set(s, x, y, 6, WALL);
            }
        }
        for (int z = 3; z <= 6; z++) for (int y = 2; y <= 4; y++) set(s, -3, y, z, WALL);
        for (BlockCell d : OUTER_DOOR) s.set(d, AtmosphereTypes.PRESSURE_DOOR);
        for (BlockCell d : INNER_DOOR) s.set(d, AtmosphereTypes.PRESSURE_DOOR);
        set(s, -5, 4, 5, WALL);
        set(s, -4, 4, 5, WALL);
        for (int y = 1; y <= 3; y++) {
            set(s, -6, y, 3, ARMOUR);
            set(s, -6, y, 5, ARMOUR);
        }
        set(s, -7, 0, 4, PLATE);
        set(s, -7, 1, 4, PLATE);
        set(s, -8, 0, 4, PLATE);
        // the mess
        for (int x = 1; x <= 2; x++) set(s, x, 2, 6, TABLE);
        set(s, 3, 2, 6, BENCH);
        for (int y = 2; y <= 3; y++) set(s, 5, y, 4, LOCKER);
        for (int z = 5; z <= 7; z++) set(s, 6, 3, z, WINDOW);
        // two cabins, two bunks each, a corridor between
        for (int side : new int[] {-1, 1}) {
            for (int z = -4; z <= 0; z++)
                for (int y = 2; y <= 4; y++) if (z != -2 || y == 4) set(s, side * 2, y, z, WALL);
            for (int z : new int[] {-4, 0}) {
                set(s, side * 5, 2, z, PILLOW);
                set(s, side * 4, 2, z, WOOL);
                set(s, side * 3, 2, z, WOOL);
            }
            set(s, side * 5, 2, -2, LOCKER);
            for (int z : new int[] {-3, -1}) set(s, side * 6, 3, z, WINDOW);
        }
        // the lower engine room
        plant(s, 2, -9);
        set(s, 0, 2, -9, BUS);
        set(s, 0, 3, -9, LIGHT);
        set(s, 0, 4, -9, LIGHT);
        set(s, 4, 2, -9, ScenarioHulls.ENGINEERING_CONSOLE, BlockFacing.WEST);
        set(s, 5, 2, -12, cap(PowerTypes.STORAGE_BLOCK));
    }

    // ---------------------------------------------------------------- the upper grid, in the main
    // deck's floor
    private static void upperPower(Blueprint s) {
        for (int z = STERN; z <= FRONT + 1; z++) set(s, 0, 5, z, BUS);
        set(s, 0, 6, 20, BUS);
        for (int z = 20; z <= 26; z++) set(s, 0, 7, z, BUS);
        for (int z : new int[] {13, -4, -14}) {
            bus(s, 5, z, -7, 7);
            for (int x : new int[] {-7, 7}) riser(s, x, z, 6, 7);
        }
        bus(s, 5, FRONT, -5, 5);
        riser(s, -5, FRONT, 6, 8);
        riser(s, 5, FRONT, 6, 8);
        bus(s, 5, STERN, -6, 6);
        riser(s, -6, STERN, 6, 8);
        riser(s, 6, STERN, 6, 8);
        for (int x : new int[] {-3, 0, 3}) riser(s, x, STERN, 5, 8);
        bus(s, 5, -11, 0, 6);
        bus(s, 5, 4, 0, 6);
        for (int z = 5; z <= 7; z++) set(s, 6, 5, z, BUS);
        bus(s, 5, 2, -7, 7);
        riser(s, -7, 2, 6, 8);
        riser(s, 7, 2, 6, 8);
        // up the bulkhead at z = 0 and along her spine
        bus(s, 5, 0, 0, 2);
        riser(s, 2, 0, 6, 8);
        for (int x = 0; x <= 2; x++) set(s, x, 9, 0, BUS);
        for (int z = -6; z <= 8; z++) set(s, 0, 10, z, BUS);
        // nose
        for (int x = -1; x <= 1; x++) set(s, x, 8, 24, BUS);
        set(s, 0, 8, 26, BUS);
        set(s, 0, 6, 26, BUS);
        set(s, 1, 7, 26, BUS);
        for (int x = -2; x <= 2; x++) set(s, x, 7, 25, BUS);
        // out to the side cameras
        for (int side : new int[] {-1, 1}) {
            for (int y = 8; y <= 9; y++) set(s, side * 7, y, 13, BUS);
            for (int x = 8; x <= 13; x++) set(s, side * x, 9, 13, BUS);
        }
    }

    // ---------------------------------------------------------------- the lower grid, in the lower
    // deck's floor
    static final int[][] LIFT = {
        {-8, 1, 3, 5}, {-6, 1, 2, 3, 4, 5}, {9, 1, 2, 3, 4}, {11, 1, 2, 3, 4}
    };
    static final int[] LIFT_BUS = {-7, 10};

    private static void lowerPower(Blueprint s) {
        for (int z = STERN2; z <= BOW2; z++) set(s, 0, 1, z, BUS);
        // the pillar: the only place the two grids can meet
        set(s, 0, 2, -12, BUS);
        s.set(BREAKER, PowerTypes.BREAKER_BLOCK);
        set(s, 0, 4, -12, BUS);
        bus(s, 1, LIFT_BUS[0], -5, 5);
        bus(s, 1, LIFT_BUS[1], -6, 6);
        bus(s, 1, -12, -6, 6);
        for (int x : new int[] {-6, 6}) {
            riser(s, x, 10, 1, 3);
            riser(s, x, -13, 1, 4);
        }
        // airlock
        bus(s, 1, 4, -6, 0);
        for (int x = -6; x <= -3; x++) set(s, x, 4, 4, BUS);
        set(s, -3, 4, 5, BUS);
        riser(s, -3, 6, 1, 4);
        set(s, -3, 1, 5, BUS);
        // life support in the mess
        bus(s, 1, 7, 0, 5);
        set(s, 5, 1, 6, BUS);
        // engines
        bus(s, 1, STERN2, -3, 3);
        riser(s, -3, STERN2, 1, 3);
        riser(s, 3, STERN2, 1, 3);
        // the instrument wall
        riser(s, 0, BOW2, 1, 3);
    }

    private static void fittings(Blueprint s) {
        // ---- upper grid
        set(s, 0, 7, 27, cap(WeaponTypes.BEAM_MOUNT_BLOCK), BlockFacing.SOUTH);
        set(s, 0, 6, 27, light(WeaponTypes.NULLSTAR_LAUNCHER_BLOCK), BlockFacing.SOUTH);
        for (int side : new int[] {-1, 1}) {
            set(s, side * 3, 7, 25, LauncherTypes.LAUNCHER_MOUNT_BLOCK, BlockFacing.SOUTH);
            set(s, side * 3, 7, 24, LauncherTypes.MAGAZINE_BLOCK);
            set(s, side * 3, 6, 25, LauncherTypes.MAGAZINE_BLOCK);
            set(
                    s,
                    side * 8,
                    8,
                    2,
                    WeaponTypes.PHASER_ARRAY_BLOCK,
                    side > 0 ? BlockFacing.EAST : BlockFacing.WEST);
            set(s, side * 8, 7, -4, cap(ShieldEmitterTypes.EMITTER_BLOCK));
            for (int z : new int[] {13, -14})
                set(
                        s,
                        side * 8,
                        7,
                        z,
                        ThrusterTypes.MANEUVERING_THRUSTER_BLOCK,
                        side > 0 ? BlockFacing.EAST : BlockFacing.WEST);
            for (int y = 6; y <= 8; y++) {
                set(
                        s,
                        side * 6,
                        y,
                        FRONT,
                        ThrusterTypes.MANEUVERING_THRUSTER_BLOCK,
                        side > 0 ? BlockFacing.EAST : BlockFacing.WEST);
                set(
                        s,
                        side * 7,
                        y,
                        STERN,
                        ThrusterTypes.MANEUVERING_THRUSTER_BLOCK,
                        side > 0 ? BlockFacing.EAST : BlockFacing.WEST);
            }
            set(
                    s,
                    side * 5,
                    7,
                    FRONT + 1,
                    ThrusterTypes.MANEUVERING_THRUSTER_BLOCK,
                    BlockFacing.SOUTH);
            for (int y : new int[] {6, 8})
                set(s, side * 3, y, STERN - 1, ThrusterTypes.MAIN_ENGINE_BLOCK, BlockFacing.NORTH);
            for (int z : DORSAL)
                set(s, side, 10, z, ThrusterTypes.MAIN_ENGINE_BLOCK, BlockFacing.UP);
        }
        set(s, 0, 6, STERN - 1, WeaponTypes.PHASER_ARRAY_BLOCK, BlockFacing.NORTH);
        set(s, 0, 8, STERN - 1, cap(ShieldEmitterTypes.EMITTER_BLOCK));
        set(s, 2, 7, 26, cap(ShieldEmitterTypes.EMITTER_BLOCK));
        set(s, 0, 11, 6, cap(ShieldEmitterTypes.EMITTER_BLOCK));
        set(s, 0, 11, 4, PointDefenseTypes.MOUNT_BLOCK, BlockFacing.UP);
        set(s, 0, 11, -5, WeaponTypes.FLAK_CANNON_BLOCK, BlockFacing.UP);
        set(s, -1, 9, 24, cap(SensorTypes.SURVEY_ARRAY_BLOCK), BlockFacing.SOUTH);
        set(s, 1, 9, 24, cap(SensorTypes.SEARCH_ARRAY_BLOCK), BlockFacing.SOUTH);
        s.set(WARP_SCANNER_CELL, WARP_SCANNER, BlockFacing.SOUTH);
        set(s, 1, 5, -2, HullFieldTypes.EMITTER_BLOCK);
        set(s, -1, 5, 7, GravityGeneratorTypes.GENERATOR_BLOCK);
        // ---- lower grid
        for (int side : new int[] {-1, 1}) {
            for (int z : new int[] {-13, 10})
                set(
                        s,
                        side * 7,
                        z < 0 ? 4 : 3,
                        z,
                        ThrusterTypes.MANEUVERING_THRUSTER_BLOCK,
                        side > 0 ? BlockFacing.EAST : BlockFacing.WEST);
            set(s, side * 3, 3, STERN2 - 1, ThrusterTypes.MAIN_ENGINE_BLOCK, BlockFacing.NORTH);
            for (int[] r : LIFT)
                for (int i = 1; i < r.length; i++)
                    set(s, side * r[i], 1, r[0], ThrusterTypes.LIFT_ENGINE_BLOCK, BlockFacing.DOWN);
        }
        for (int z = 6; z <= 7; z++) set(s, 5, 2, z, AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK);
        set(s, -4, 1, 5, AtmosphereTypes.AIRLOCK_CONTROLLER_BLOCK);
        set(s, -1, 3, BOW2, sup(v("deep_planet_scanner")), BlockFacing.SOUTH);
        set(s, 1, 3, BOW2, cap(v("planet_scanner")), BlockFacing.SOUTH);
        set(s, 0, 2, BOW2 + 1, sup(v("stellar_scanner")), BlockFacing.SOUTH);
        set(s, 0, 0, 13, sup(v("long_range_array")), BlockFacing.SOUTH);
        set(s, 0, 0, 11, cap(v("space_sensor")), BlockFacing.SOUTH);
        set(s, 0, 0, 3, cap(ShieldEmitterTypes.EMITTER_BLOCK));
        set(s, 0, 0, -3, GravityGeneratorTypes.GENERATOR_BLOCK);
        set(s, 0, 0, -9, HullFieldTypes.EMITTER_BLOCK);
        set(s, 0, 0, 9, HullFieldTypes.EMITTER_BLOCK);
        set(s, 0, 0, -5, TractorTypes.EMITTER_BLOCK, BlockFacing.DOWN);
        set(s, 0, 0, -13, PointDefenseTypes.MOUNT_BLOCK, BlockFacing.DOWN);
        set(s, -1, 1, -4, cap(CloakingDeviceTypes.DEVICE_BLOCK));
        for (EndeavourHull.CameraMount m : CAMERAS)
            s.set(m.cell(), EndeavourHull.HULL_CAMERA, m.facing());
        // ---- ladders, one at each end of the decks
        ladder(s, 4, 3, 1);
        ladder(s, -4, -11, -1);
    }

    static final int[] DORSAL = {0, 2, 3};

    /**
     * A ladder from the lower deck up through the main deck's floor, its back to {@code x + side}.
     */
    private static void ladder(Blueprint s, int x, int z, int side) {
        for (int y = 2; y <= 4; y++) set(s, x + side, y, z, WALL);
        for (int y = 2; y <= 5; y++)
            set(s, x, y, z, LADDER, side > 0 ? BlockFacing.WEST : BlockFacing.EAST);
    }

    // ---------------------------------------------------------------- her shape
    static final double SZ = 11.5, SW = 14.0, SL = 12.0;

    static double r(int x, int z) {
        double a = x / SW, b = (z - SZ) / SL;
        return Math.sqrt(a * a + b * b);
    }

    private static boolean under(int x, int z) {
        if (in(x, z)) return true;
        for (int[] n : NOSE) if (n[0] == z && Math.abs(x) <= n[1]) return true;
        return false;
    }

    private static void saucer(Blueprint s) {
        for (int z = -1; z <= 24; z++)
            for (int x = -14; x <= 14; x++) {
                double q = r(x, z);
                if (q > 1.0) continue;
                boolean rim = q > .84;
                if (under(x, z)) {
                    if (!rim && (z <= 9 || z > FRONT)) air(s, x, 10, z, top(q));
                    continue;
                }
                if (!rim) air(s, x, 10, z, top(q));
                air(s, x, 9, z, rim ? (Math.floorMod(x + z, 4) == 0 ? TRIM : LIGHT) : PLATE);
                if (q < .66) air(s, x, 8, z, PLATE);
            }
        for (int z = 10; z <= FRONT; z++)
            for (int x = -7; x <= 7; x++) {
                Blueprint.Placement p = s.blocks().get(c(x, 10, z));
                if (p != null && p.type().equals(PAINT)) set(s, x, 10, z, top(r(x, z)));
            }
        for (int x : new int[] {-5, -4, -3, 3, 4, 5}) air(s, x, 10, 1, LAMP);
        for (int z = 5; z <= 19; z++)
            for (int x = -7; x <= 7; x++) {
                if (r(x, z) <= .42) air(s, x, 11, z, r(x, z) > .35 ? TRIM : PAINT);
                double lo = Math.hypot(x / 4.6, (z - 13.5) / 3.6),
                        hi = Math.hypot(x / 2.6, (z - 13.5) / 2.1);
                if (lo <= 1) air(s, x, 12, z, lo > .72 ? LIGHT : PLATE);
                if (hi <= 1) air(s, x, 13, z, hi < .4 ? LAMP : PAINT);
            }
    }

    private static BlockTypeId top(double q) {
        return q > .52 && q <= .6 ? TRIM : PAINT;
    }

    private static void cut(Blueprint s, int x, int y, int z) {
        Blueprint.Placement p = s.blocks().get(c(x, y, z));
        if (p != null && List.of(PLATING, PLATE, PAINT, RIB, TRIM).contains(p.type()))
            s.clear(c(x, y, z));
    }

    private static void shape(Blueprint s) {
        for (int z = STERN; z <= FRONT; z++)
            for (int side : new int[] {-1, 1}) {
                if (z > 10 || z < STERN2) cut(s, side * half(z), 5, z);
                if (z <= -1) cut(s, side * half(z), 9, z);
            }
        for (int z = STERN2; z <= BOW2; z++)
            for (int side : new int[] {-1, 1}) cut(s, side * half2(z), 1, z);
        for (int side : new int[] {-1, 1}) {
            for (int y = 5; y <= 9; y++) cut(s, side * 6, y, STERN);
            cut(s, side * 5, 9, STERN);
        }
        // a dark line down each flank, broken by lit windows
        for (int z = -13; z <= -1; z++)
            for (int x : new int[] {-7, 7}) {
                Blueprint.Placement p = s.blocks().get(c(x, 7, z));
                if (p != null && p.type().equals(PAINT))
                    set(s, x, 7, z, Math.floorMod(z, 3) == 0 ? LIGHT : TRIM);
            }
        for (int z = -4; z <= 0; z++) for (int x : new int[] {-2, 2}) air(s, x, 10, z, PAINT);
    }

    private static void nacelles(Blueprint s) {
        for (int side : new int[] {-1, 1}) {
            int cx = side * NX;
            for (int z = NB; z <= NF; z++) {
                if (z == NB) {
                    set(s, cx, NY, z, PLATE);
                    continue;
                }
                boolean bow = z == NF, grille = z >= NB + 3 && z <= NF - 9;
                set(s, cx, NY + 1, z, bow ? GLASS : PAINT);
                set(s, cx, NY - 1, z, bow ? GLASS : PLATING);
                set(s, cx, NY, z, bow ? GLASS : z == NF - 1 ? LAMP : PLATING);
                for (int d : new int[] {-1, 1}) {
                    set(s, cx + d, NY, z, bow ? GLASS : grille ? LAMP : PLATING);
                    if (z > NB + 2 && z < NF) set(s, cx + d, NY - 1, z, PLATE);
                    if (z > NB + 5 && z < NF - 1)
                        set(s, cx + d, NY + 1, z, z % 5 == 0 ? TRIM : PAINT);
                }
            }
            // the big swept arm, from the main deck's shoulder down to the nacelle: it carries the
            // upper grid
            int[][] arm = {{8, 5}, {9, 5}, {9, 4}, {10, 4}, {11, 4}, {12, 4}};
            for (int[] a : arm)
                for (int z = -9 - (a[0] - 8) / 2; z <= -4 - (a[0] - 8) / 2; z++)
                    air(s, side * a[0], a[1], z, a[1] == 5 ? PAINT : PLATING);
            for (int[] a : arm) set(s, side * a[0], a[1], -6, BUS);
            set(s, side * 7, 5, -5, BUS);
            set(s, side * 7, 5, -6, BUS);
            set(s, cx, 3, -6, BUS);
            set(s, cx, 2, -6, BUS);
            set(s, cx, 2, -5, BUS);
            // a spar over the wiring, and a swept fin on each tail with a running light on its tip
            for (int[] a : new int[][] {{8, 6}, {9, 6}, {10, 5}, {11, 5}, {12, 5}})
                for (int z = -7; z <= -5; z++) air(s, side * a[0], a[1], z, PAINT);
            for (int y = 4; y <= 6; y++)
                for (int z = -21 - y; z <= -19 - y + (y == 4 ? 2 : 0); z++)
                    set(s, cx, y, z, y == 6 ? TRIM : PAINT);
            set(s, cx, 6, -25, LAMP);
            // the thin arm, straight out from the lower deck: it carries the lower grid
            bus(s, 1, -10, -6, 6);
            for (int x = 7; x <= 10; x++) {
                for (int z = -11; z <= -9; z++) air(s, side * x, 2, z, PLATE);
                air(s, side * x, 3, -10, PLATE);
            }
            for (int x = 6; x <= 11; x++) set(s, side * x, 2, -10, BUS);
            for (int z = -12; z <= -10; z++) set(s, cx, 2, z, BUS);
            for (int d : new int[] {-1, 1})
                for (int z : new int[] {-5, -12})
                    set(s, cx + d, 2, z, cap(WarpCoilTypes.COIL_BLOCK));
        }
    }

    /**
     * The Endeavour's drone bay ({@link PresetDroneBays#ENDEAVOUR}), four blocks up and two aft.
     */
    private static void droneBay(Blueprint s) {
        s.fill(c(3, 6, -16), c(3, 8, -14), AtmosphereTypes.BULKHEAD_PLATING);
        s.fill(c(4, 6, -13), c(6, 8, -13), AtmosphereTypes.BULKHEAD_PLATING);
        s.fill(c(3, 6, -15), c(3, 7, -15), AtmosphereTypes.PRESSURE_DOOR);
        for (int x = 4; x <= 6; x++)
            for (int z = -16; z <= -14; z++) {
                for (int y = 6; y <= 8; y++) s.clear(c(x, y, z));
                set(s, x, 9, z, PresetDroneBays.LEAF);
            }
        set(s, 5, 5, -15, PresetDroneBays.CONTROLLER);
        set(s, 6, 5, -15, PresetDroneBays.FEED);
        set(s, 3, 7, -16, LOCKER, BlockFacing.SOUTH);
    }
}
