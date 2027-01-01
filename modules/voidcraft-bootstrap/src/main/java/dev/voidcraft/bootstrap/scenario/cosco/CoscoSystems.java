package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.bootstrap.scenario.HullSource;
import dev.voidcraft.model.shield.ShieldClassifier;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.IntPredicate;

/**
 * The USS Cosco's systems pass (Issue #279, M5b): every reserved cell gets its real block, and two power
 * buses are laid through her structure so every powered thing touches one.
 *
 * <p><b>Blocks.</b> The plan's reservations become the production blocks discovery authors components
 * from: both bridges' consoles (each with a Computer Station, ADR-0136 D3) and both viewscreens, capital
 * reactor cores in six plants and in the warp core's shaft, capital life support, gravity generators and shield
 * emitters, the ship computer's two cores (ADR-0136 D2, one on each bus), capital phaser arrays,
 * beam mounts and a spinal mount, torpedo tubes with two capital magazines behind each, point defense
 * (standard, every eighth capital), capital sensor arrays, capital main, retro, lateral, dorsal and lift
 * engines and manoeuvring thrusters, tractor emitters, hull cameras and turbolift pads.
 *
 * <p><b>Two buses.</b> ADR-0012 joins power nodes by face adjacency and ADR-0016 attaches a load to the
 * network of a node it touches, so a load is powered exactly when a conduit or a generator touches it. She
 * carries two separate grids, bus A and bus B, and no node of one ever touches a node of the other:
 *
 * <ul>
 *   <li>every plant has a bank of reactor cores on each bus, and the warp core's ring is split into two
 *       halves by a lit seam;
 *   <li>her powered things are split between the buses — each zone's two life-support units, alternate
 *       engines of every kind and facing, alternate emitters on every face of her field, alternate sensors
 *       and mounts — and a bus never lays conduit beside a thing the other bus feeds, so each thing
 *       touches its own bus only (a door leaf is fed by whichever bus reaches it);
 *   <li>in every pressure zone one {@code voidcraft:power_breaker} stands between the two, bus A on one
 *       face and bus B on another: a cross-tie. Discovery places it closed; her engineers open every tie
 *       once she is fitted, so in service the buses run apart and a tie is closed only to carry one bus's
 *       loads on the other's plants.
 * </ul>
 *
 * <p>Each bus is grown, not drawn: its banks are joined into one network nearest first, then one
 * breadth-first search at a time grows it out to the next {@value #BATCH} things it feeds by the paths it
 * reached them along, so the grid is a tree of trunks and branches rather than a wire per load.
 *
 * <p><b>No single point of failure.</b> Last, the pass takes each pressure zone out of her in turn — every
 * node in it — and each plant, closes every surviving cross-tie as her engineers would, and asks which
 * of her engines, life-support units, gravity generators, sensors and shield emitters outside the loss
 * are left on a piece of grid with no generator. For each it lays one more run of its own bus from that
 * piece to a live part of the grid round the lost zone. What is left is a grid with no articulation point
 * between any of those loads and generation ({@link #unrepaired()} names any that could not be made so);
 * {@code CoscoSinglePointOfFailureTest} then proves the same sweep with the production power systems,
 * with the watts counted.
 *
 * <p>A conduit only ever replaces structure that is already solid and not skin: spall liner, armour,
 * bulkhead plating, wall panels, deck plating, ribs and light strips. So the grid changes neither where
 * a player can walk, nor which cells hold air, nor what her outside looks like — except that a mount on
 * her skin with no structure behind it is fed through the skin cell beside it.
 *
 * <p><b>What is not fed.</b> The shuttle bay's and hangars' great doors are fields of blast doors with
 * open space on one side and the bay on the other; no conduit can touch a leaf in the middle of one, so
 * they are left unpowered (shut). Every other door, and every powered system, is fed, and {@link #unfed()}
 * names anything that is not.
 *
 * <p>Built once per hull from a raster of the plan's own blocks ({@link Base}); the result is a few tens
 * of thousands of placed cells, held by section.
 */
final class CoscoSystems {

    /** One block the systems pass sets. */
    record Placed(int x, int y, int z, CoscoBlocks.Block block, BlockFacing facing) {
    }

    /**
     * A powered thing that must touch the grid.
     *
     * @param what what it is
     * @param cell its cell
     */
    record Terminal(String what, BlockCell cell) {
    }

    /**
     * One plant's reactor cores on one bus.
     *
     * @param plant the plant: its room's name, or the warp core
     * @param bus {@link #A} or {@link #B}
     * @param cells the cores, and for the warp core its plinth
     */
    record Bank(String plant, int bus, List<BlockCell> cells) {
    }

    /**
     * A cross-tie: the breaker between bus A and bus B in one pressure zone.
     *
     * @param zone the zone
     * @param cell the breaker
     */
    record CrossTie(int zone, BlockCell cell) {
    }

    /** Bus A. */
    static final int A = 0;

    /** Bus B. */
    static final int B = 1;

    /** Either bus: a door leaf, fed by whichever reaches it first. */
    static final int EITHER = 2;

    /** The warp core's plant name, for its two banks. */
    static final String WARP_CORE = "Warp core";

    /** How many reactor-core levels the warp core's shaft holds, above its plinth. */
    static final int WARP_CORE_LEVELS = 4;

    /** Cores in each level of the warp core: its ring of twelve, less the two cells of its seam. */
    static final int WARP_CORE_RING = 10;

    /** Every eighth point-defense site mounts a capital mount; the rest are standard. */
    static final int CAPITAL_POINT_DEFENSE_EVERY = 8;

    /** Things joined per round of growth, per bus. */
    static final int BATCH = 48;

    /** The most cells one repair or cross-tie search may visit. */
    private static final int SEARCH_CAP = 4_000_000;

    /** The blocks a conduit may replace: structure that is solid, not a fitting, and not a seal's face. */
    private static final Set<CoscoBlocks.Block> ROUTABLE = EnumSet.of(CoscoBlocks.Block.SPALL_LINER,
            CoscoBlocks.Block.ARMOUR, CoscoBlocks.Block.BULKHEAD, CoscoBlocks.Block.WALL_PANEL,
            CoscoBlocks.Block.CATWALK, CoscoBlocks.Block.GRATE, CoscoBlocks.Block.LIGHT_STRIP,
            CoscoBlocks.Block.STRUCTURAL_RIB, CoscoBlocks.Block.CONDUIT);

    /** The hull blocks an exterior mount may be fed through when nothing routable touches it. */
    private static final Set<CoscoBlocks.Block> SKIN = EnumSet.of(CoscoBlocks.Block.HULL_PLATE,
            CoscoBlocks.Block.STRUCTURAL_RIB, CoscoBlocks.Block.ARMOUR, CoscoBlocks.Block.SPALL_LINER);

    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    /**
     * The plan's own blocks, one byte a cell over the hull's bounds: what the generator paints before this
     * pass, which is what a conduit route must respect.
     */
    static final class Base {
        final int minX;
        final int minY;
        final int minZ;
        final int sizeX;
        final int sizeY;
        final int sizeZ;
        final byte[] codes;

        Base(BlockRegion bounds) {
            this.minX = bounds.min().x() - 1;
            this.minY = bounds.min().y() - 1;
            this.minZ = bounds.min().z() - 1;
            this.sizeX = bounds.max().x() - minX + 2;
            this.sizeY = bounds.max().y() - minY + 2;
            this.sizeZ = bounds.max().z() - minZ + 2;
            this.codes = new byte[sizeX * sizeY * sizeZ];
        }

        boolean inGrid(int x, int y, int z) {
            return x >= minX && y >= minY && z >= minZ && x < minX + sizeX && y < minY + sizeY
                    && z < minZ + sizeZ;
        }

        int index(int x, int y, int z) {
            return ((x - minX) * sizeY + (y - minY)) * sizeZ + (z - minZ);
        }

        void put(int x, int y, int z, CoscoBlocks.Block block) {
            if (inGrid(x, y, z)) {
                codes[index(x, y, z)] = block.code();
            }
        }

        CoscoBlocks.Block at(int x, int y, int z) {
            if (!inGrid(x, y, z)) {
                return null;
            }
            byte code = codes[index(x, y, z)];
            return code == 0 ? null : CoscoBlocks.Block.ofCode(code);
        }

        int x(int index) {
            return index / (sizeY * sizeZ) + minX;
        }

        int y(int index) {
            return index / sizeZ % sizeY + minY;
        }

        int z(int index) {
            return index % sizeZ + minZ;
        }

        /** @return the box of every cell holding a block, or null when none does */
        BlockRegion extent() {
            int[] e = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE,
                Integer.MIN_VALUE, Integer.MIN_VALUE};
            for (int index = 0; index < codes.length; index++) {
                if (codes[index] != 0) {
                    e[0] = Math.min(e[0], x(index));
                    e[1] = Math.min(e[1], y(index));
                    e[2] = Math.min(e[2], z(index));
                    e[3] = Math.max(e[3], x(index));
                    e[4] = Math.max(e[4], y(index));
                    e[5] = Math.max(e[5], z(index));
                }
            }
            return e[0] > e[3] ? null
                    : BlockRegion.between(new BlockCell(e[0], e[1], e[2]), new BlockCell(e[3], e[4], e[5]));
        }
    }

    /** A powered thing the grid must reach, and what it came to. */
    private static final class Wanted {
        final String what;
        /** The powered block's own cell, or -1 for an airlock (its feed is the terminal). */
        final int load;
        final List<Integer> cells;
        /** What its bus is balanced within: its kind and facing, a face of her field, her sensors, doors. */
        final String key;
        /** The bus the plan gave it, or -1 when the pass chooses. */
        final int fixed;
        /** Whether it is one of the loads the zone-and-plant sweep keeps fed. */
        final boolean critical;
        int bus = -1;
        boolean fed;
        boolean moved;
        /** An airlock's feed, which joins the bus whole once the bus reaches it. */
        List<BlockCell> feed = List.of();

        Wanted(String what, int load, List<Integer> cells, String key, int fixed, boolean critical) {
            this.what = what;
            this.load = load;
            this.cells = cells;
            this.key = key;
            this.fixed = fixed;
            this.critical = critical;
        }

        String kind() {
            return what.substring(0, what.indexOf(' '));
        }
    }

    /** A powered reservation waiting for its bus. */
    private record Powered(CoscoLayout.Reservation reservation, String key) {
    }

    private final CoscoLayout layout;
    private Base base;
    private ShieldFieldGeometry field;
    private final Map<Integer, Placed> placed = new HashMap<>();
    private final Map<HullSource.SectionKey, List<Placed>> bySection = new HashMap<>();
    private final List<Terminal> unfed = new ArrayList<>();
    private final List<Terminal> unrepaired = new ArrayList<>();
    private final Map<String, Integer> fed = new TreeMap<>();
    private final Map<String, int[]> split = new TreeMap<>();
    private final List<Bank> banks = new ArrayList<>();
    private final List<CrossTie> ties = new ArrayList<>();
    private final List<Wanted> wanted = new ArrayList<>();
    private int conduits;
    private int repairs;
    /** Cells in each bus's grid: generators, conduits placed or already there. */
    private long[][] net;
    /** Cells each bus may not take: the other bus's nodes and every cell beside one. */
    private long[][] near;
    /** The powered blocks each bus feeds. */
    private long[][] claim;
    /** Every cell within two of a block each bus feeds: the other bus lays nothing there. */
    private long[][] guard;

    private int conflicts;
    /** The cross-tie breakers. */
    private long[] tieCells;
    /** The cells beside a door leaf, which runs end in but never pass along. */
    private long[] doorSides;
    /** Every node of either bus, in the order laid. */
    private int[] nodes = new int[1 << 16];
    private int nodeCount;
    /** BFS parent direction per cell, 1..6, or 7 for a source; 0 unvisited. */
    private byte[] parent;
    /** Cells a conduit may take, fixed once the fittings are placed. */
    private long[] route;
    /** Each cell's zone plus one, filled as asked; 0 not yet known. */
    private byte[] zoneCache;

    private CoscoSystems(CoscoLayout layout, Base base) {
        this.layout = layout;
        this.base = base;
        int words = (base.codes.length >>> 6) + 1;
        this.net = new long[][] {new long[words], new long[words]};
        this.near = new long[][] {new long[words], new long[words]};
        this.claim = new long[][] {new long[words], new long[words]};
        this.guard = new long[][] {new long[words], new long[words]};
        this.tieCells = new long[words];
        this.doorSides = new long[words];
        this.parent = new byte[base.codes.length];
        this.zoneCache = new byte[base.codes.length];
    }

    /**
     * Plans the systems for a hull whose plan-only blocks are in {@code base}.
     *
     * @param layout the plan
     * @param base the blocks the generator paints before this pass
     * @return the placed blocks, by section
     */
    static CoscoSystems plan(CoscoLayout layout, Base base) {
        CoscoSystems systems = new CoscoSystems(layout, base);
        BlockRegion extent = base.extent();
        systems.field = extent == null ? null : ShieldFieldGeometry.fittedTo(extent, ShieldFieldGeometry.standard());
        systems.run();
        systems.index();
        // The planning state is a few bytes a cell of her whole box: let it go once the plan is made.
        systems.base = null;
        systems.net = null;
        systems.near = null;
        systems.claim = null;
        systems.guard = null;
        systems.tieCells = null;
        systems.doorSides = null;
        systems.nodes = null;
        systems.parent = null;
        systems.route = null;
        systems.visited = null;
        systems.zoneCache = null;
        systems.doorAt.clear();
        systems.wanted.clear();
        return systems;
    }

    /** @return the blocks this pass sets in one section, in no particular order */
    List<Placed> in(HullSource.SectionKey key) {
        return bySection.getOrDefault(key, List.of());
    }

    /** @return every block this pass sets */
    List<Placed> placed() {
        return List.copyOf(placed.values());
    }

    /** @return the powered things no conduit could reach: empty when her grid is whole */
    List<Terminal> unfed() {
        return Collections.unmodifiableList(unfed);
    }

    /**
     * @return the loads the zone-and-plant sweep found cut off from generation that no run could save:
     *     empty when no single zone or plant is an articulation point between a load and generation
     */
    List<Terminal> unrepaired() {
        return Collections.unmodifiableList(unrepaired);
    }

    /** @return how many powered things of each kind the grid reached */
    Map<String, Integer> fed() {
        return Collections.unmodifiableMap(fed);
    }

    /** @return for each kind of powered thing, how many each bus feeds: {A, B} */
    Map<String, int[]> split() {
        return Collections.unmodifiableMap(split);
    }

    /** @return every plant's banks */
    List<Bank> banks() {
        return Collections.unmodifiableList(banks);
    }

    /** @return the cross-ties, one per zone both buses reach */
    List<CrossTie> ties() {
        return Collections.unmodifiableList(ties);
    }

    /** @return how many clusters of powered things held things the plan put on both buses */
    int conflicts() {
        return conflicts;
    }

    /** @return how many redundant runs the zone-and-plant sweep laid */
    int repairs() {
        return repairs;
    }

    /** @return how many conduit blocks the grid added */
    int conduits() {
        return conduits;
    }

    // ------------------------------------------------------------------ the blocks

    private void run() {
        List<Powered> powered = new ArrayList<>();
        placeComponents(powered);
        route = routableCells();
        if (layout.shape().tuning().compactPlan()) {
            lintelGaps();
        }
        for (Powered p : powered) {
            BlockCell c = p.reservation().cell();
            if (!layout.interiorAt(c.x(), c.y(), c.z())) {
                skinAround(c);
            }
        }
        collect(powered);
        doorTerminals();
        airlockTerminals();
        assignBuses();
        for (Wanted w : wanted) {
            for (BlockCell c : w.feed) {
                reserveNode(w.bus, base.index(c.x(), c.y(), c.z()));
            }
        }
        for (Bank bank : banks) {
            for (BlockCell c : bank.cells()) {
                reserveNode(bank.bus(), base.index(c.x(), c.y(), c.z()));
            }
        }
        for (Wanted w : wanted) {
            if (w.fixed == EITHER) {
                doorAt.put(w.load, w);
            }
        }
        pending = new LinkedHashSet<>(wanted);
        joinBanks();
        feed();
        pending = null;
        crossTies();
        survive();
        for (Wanted w : wanted) {
            if (w.fed && w.bus != EITHER) {
                split.computeIfAbsent(w.kind(), k -> new int[2])[w.bus]++;
            }
        }
    }

    private void place(int x, int y, int z, CoscoBlocks.Block block, BlockFacing facing) {
        int index = base.index(x, y, z);
        placed.put(index, new Placed(x, y, z, block, facing));
    }

    private void placeComponents(List<Powered> powered) {
        Map<CoscoLayout.ReservationKind, Integer> seen = new java.util.EnumMap<>(CoscoLayout.ReservationKind.class);
        Map<String, List<BlockCell>> plants = new LinkedHashMap<>();
        for (CoscoLayout.Reservation r : layout.reservations()) {
            BlockCell c = r.cell();
            BlockFacing facing = r.facing().orElse(null);
            int n = seen.merge(r.kind(), 1, Integer::sum);
            CoscoBlocks.Block block = switch (r.kind()) {
                case CONSOLE -> consoleOf(r.label());
                case VIEWSCREEN -> CoscoBlocks.Block.VIEWSCREEN;
                case HULL_CAMERA -> CoscoBlocks.Block.HULL_CAMERA;
                case WARP_CORE -> null;
                case REACTOR_CORE -> CoscoBlocks.Block.REACTOR_CORE;
                case SHIELD_GENERATOR, SHIELD_EMITTER -> CoscoBlocks.Block.SHIELD_EMITTER;
                case LIFE_SUPPORT -> CoscoBlocks.Block.LIFE_SUPPORT;
                case GRAVITY_GENERATOR -> CoscoBlocks.Block.GRAVITY_GENERATOR;
                case TORPEDO_LAUNCHER -> CoscoBlocks.Block.LAUNCHER;
                case TORPEDO_MAGAZINE -> CoscoBlocks.Block.MAGAZINE;
                case PHASER -> CoscoBlocks.Block.PHASER_ARRAY;
                case BEAM -> CoscoBlocks.Block.BEAM_MOUNT;
                case SPINAL -> CoscoBlocks.Block.SPINAL_MOUNT;
                case TRACTOR_EMITTER -> CoscoBlocks.Block.TRACTOR_EMITTER;
                case POINT_DEFENSE -> n % CAPITAL_POINT_DEFENSE_EVERY == 0 ? CoscoBlocks.Block.POINT_DEFENSE_CAPITAL
                        : CoscoBlocks.Block.POINT_DEFENSE;
                case SENSOR -> n % 2 == 1 ? CoscoBlocks.Block.SEARCH_ARRAY : CoscoBlocks.Block.SURVEY_ARRAY;
                case MAIN_ENGINE, RETRO_ENGINE, LATERAL_ENGINE, DORSAL_ENGINE -> CoscoBlocks.Block.MAIN_ENGINE;
                case LIFT_ENGINE -> CoscoBlocks.Block.LIFT_ENGINE;
                case RCS -> CoscoBlocks.Block.THRUSTER;
                case TURBOLIFT_PAD -> CoscoBlocks.Block.TURBOLIFT;
                case COMPUTER_CORE -> CoscoBlocks.Block.COMPUTER_CORE;
            };
            if (block == null) {
                continue;
            }
            place(c.x(), c.y(), c.z(), block, facing);
            if (r.kind() == CoscoLayout.ReservationKind.REACTOR_CORE) {
                plants.computeIfAbsent(r.group() + "\u0000" + r.label(), g -> new ArrayList<>()).add(c);
            } else if (powered(r.kind())) {
                powered.add(new Powered(r, busKey(r)));
            }
        }
        plants.forEach((key, cells) -> {
            String plant = key.substring(0, key.indexOf('\u0000'));
            String label = key.substring(key.indexOf('\u0000') + 1);
            banks.add(new Bank(plant, LayoutFit.BANK_B.equals(label) ? B : A, List.copyOf(cells)));
        });
        warpCore();
    }

    private static boolean powered(CoscoLayout.ReservationKind kind) {
        return switch (kind) {
            case CONSOLE, VIEWSCREEN, WARP_CORE, REACTOR_CORE, TORPEDO_MAGAZINE, TURBOLIFT_PAD -> false;
            default -> true;
        };
    }

    private static CoscoBlocks.Block consoleOf(String role) {
        return switch (role) {
            case "HELM" -> CoscoBlocks.Block.HELM_CONSOLE;
            case "TACTICAL" -> CoscoBlocks.Block.TACTICAL_CONSOLE;
            case "CAPTAIN" -> CoscoBlocks.Block.CAPTAIN_CONSOLE;
            case "SCIENCE" -> CoscoBlocks.Block.SCIENCE_CONSOLE;
            case "DAMAGE_CONTROL" -> CoscoBlocks.Block.DAMAGE_CONTROL_CONSOLE;
            case "ENGINEERING" -> CoscoBlocks.Block.ENGINEERING_CONSOLE;
            case "VIEWSCREEN" -> CoscoBlocks.Block.VIEWSCREEN_CONSOLE;
            case "COMPUTER" -> CoscoBlocks.Block.COMPUTER_STATION;
            default -> throw new IllegalStateException("no console for role " + role);
        };
    }

    /**
     * The warp core: in the shaft's inner four-by-four, a plinth of conduit on main engineering's deck
     * and {@value #WARP_CORE_LEVELS} levels of capital reactor cores round a glowing centre above it. The
     * ring is cut by a lit seam at two opposite corners, so it is two C-shaped halves that never touch —
     * bus A's on one side of the shaft and bus B's on the other — each on its own column of plinth. The rest
     * of the shaft stays clear inside its glass.
     */
    private void warpCore() {
        List<CoscoLayout.Reservation> shaft = layout.reservations(CoscoLayout.ReservationKind.WARP_CORE);
        if (shaft.isEmpty()) {
            return;
        }
        int floor = Integer.MIN_VALUE;
        for (CoscoLayout.Room room : layout.rooms()) {
            if (room.kind() == CoscoRooms.Kind.MAIN_ENGINEERING) {
                floor = room.anchor().y() - 1;
            }
        }
        int minX = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (CoscoLayout.Reservation r : shaft) {
            minX = Math.min(minX, r.cell().x());
            maxX = Math.max(maxX, r.cell().x());
            minZ = Math.min(minZ, r.cell().z());
            maxZ = Math.max(maxZ, r.cell().z());
        }
        List<List<BlockCell>> halves = List.of(new ArrayList<>(), new ArrayList<>());
        for (CoscoLayout.Reservation r : shaft) {
            BlockCell c = r.cell();
            int level = c.y() - floor;
            int u = c.x() - minX;
            int w = c.z() - minZ;
            int side = warpSide(u, w, maxX - minX, maxZ - minZ);
            if (level == 0) {
                // The plinth: a column under each half's outer side; the cells between stay deck.
                if ((u == 0 || u == maxX - minX) && side >= 0) {
                    place(c.x(), c.y(), c.z(), CoscoBlocks.Block.CONDUIT, null);
                    halves.get(side).add(c);
                    conduits++;
                }
            } else if (level >= 1 && level <= WARP_CORE_LEVELS) {
                boolean edge = u == 0 || u == maxX - minX || w == 0 || w == maxZ - minZ;
                if (edge && side >= 0) {
                    place(c.x(), c.y(), c.z(), CoscoBlocks.Block.REACTOR_CORE, null);
                    halves.get(side).add(c);
                } else {
                    place(c.x(), c.y(), c.z(), CoscoBlocks.Block.SEA_LANTERN, null);
                }
            }
        }
        banks.add(new Bank(WARP_CORE, A, List.copyOf(halves.get(A))));
        banks.add(new Bank(WARP_CORE, B, List.copyOf(halves.get(B))));
    }

    /**
     * Which half of the warp core's ring a cell of its four-by-four is in: A the low-x side and the far
     * end's first cell past the corner, B the high-x side and the near end's cell past its corner, and -1
     * for the two seam cells between them (and the centre).
     */
    private static int warpSide(int u, int w, int maxU, int maxW) {
        if (u == 0) {
            return A;
        }
        if (u == maxU) {
            return B;
        }
        if (w == maxW) {
            return u == 1 ? A : -1;
        }
        if (w == 0) {
            return u == maxU - 1 ? B : -1;
        }
        return -1;
    }

    // ------------------------------------------------------------------ what must touch the grid

    /**
     * The key a powered thing's bus is chosen within: its kind and facing, the face of her field for a
     * shield emitter, or her sensors as one set. Life support, gravity and the computer's cores keep the bus the
     * plan gave them.
     */
    private String busKey(CoscoLayout.Reservation r) {
        return switch (r.kind()) {
            case LIFE_SUPPORT -> r.label().endsWith(" B") ? "=B" : "=A";
            case GRAVITY_GENERATOR, COMPUTER_CORE -> "B".equals(r.group()) ? "=B" : "=A";
            case SHIELD_GENERATOR, SHIELD_EMITTER -> "SHIELD " + shieldRegion(r.cell());
            case SENSOR -> "SENSOR";
            default -> r.kind() + " " + r.facing().map(BlockFacing::name).orElse("-");
        };
    }

    private String shieldRegion(BlockCell c) {
        if (field == null) {
            return "?";
        }
        return ShieldClassifier.classifyLocalPoint(field, new ModelPoint(c.x() + 0.5, c.y() + 0.5, c.z() + 0.5))
                .map(ShieldRegion::name).orElse("?");
    }

    /** Every powered thing, with the cells beside it a conduit could take. */
    private void collect(List<Powered> powered) {
        for (Powered p : powered) {
            CoscoLayout.Reservation r = p.reservation();
            BlockCell c = r.cell();
            boolean exterior = !layout.interiorAt(c.x(), c.y(), c.z());
            int fixed = p.key().equals("=B") ? B : p.key().equals("=A") ? A : -1;
            wanted.add(new Wanted(r.kind() + " " + r.label() + " " + c, base.index(c.x(), c.y(), c.z()),
                    attachCells(c, exterior), p.key(), fixed, critical(r.kind())));
        }
    }

    /**
     * Gives every powered thing its bus. Things within three cells of each other always share one — two
     * things on different buses that close would leave a cell beside one of them that the other's bus
     * needs — so the pass gathers them into clusters, gives a cluster holding a thing the plan put on a bus
     * that bus, and gives every other cluster whichever bus keeps each key's count most even. Then it
     * guards every cell within two of each thing from the other bus.
     */
    private void assignBuses() {
        int n = wanted.size();
        int[] root = new int[n];
        for (int i = 0; i < n; i++) {
            root[i] = i;
        }
        Map<Long, List<int[]>> buckets = new HashMap<>();
        List<List<int[]>> points = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            List<int[]> mine = new ArrayList<>();
            Wanted w = wanted.get(i);
            if (w.fixed == EITHER) {
                points.add(mine);
                continue;
            }
            if (w.load >= 0) {
                mine.add(new int[] {i, base.x(w.load), base.y(w.load), base.z(w.load)});
            }
            for (BlockCell c : w.feed) {
                mine.add(new int[] {i, c.x(), c.y(), c.z()});
            }
            points.add(mine);
            for (int[] p : mine) {
                buckets.computeIfAbsent(bucket(p[1] >> 2, p[2] >> 2, p[3] >> 2), k -> new ArrayList<>()).add(p);
            }
        }
        for (List<int[]> mine : points) {
            for (int[] p : mine) {
                for (int bx = -1; bx <= 1; bx++) {
                    for (int by = -1; by <= 1; by++) {
                        for (int bz = -1; bz <= 1; bz++) {
                            List<int[]> near =
                                    buckets.get(bucket((p[1] >> 2) + bx, (p[2] >> 2) + by, (p[3] >> 2) + bz));
                            if (near == null) {
                                continue;
                            }
                            for (int[] q : near) {
                                if (q[0] != p[0]
                                        && Math.abs(p[1] - q[1]) + Math.abs(p[2] - q[2]) + Math.abs(p[3] - q[3]) <= 3) {
                                    union(root, p[0], q[0]);
                                }
                            }
                        }
                    }
                }
            }
        }
        Map<Integer, List<Wanted>> clusters = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            if (wanted.get(i).fixed == EITHER) {
                wanted.get(i).bus = EITHER;
            } else {
                clusters.computeIfAbsent(find(root, i), k -> new ArrayList<>()).add(wanted.get(i));
            }
        }
        Map<String, int[]> counts = new HashMap<>();
        int turn = 0;
        for (List<Wanted> cluster : clusters.values()) {
            int[] fixed = new int[2];
            Map<String, Integer> tally = new TreeMap<>();
            for (Wanted w : cluster) {
                if (w.fixed >= 0) {
                    fixed[w.fixed]++;
                }
                tally.merge(w.key, 1, Integer::sum);
            }
            int bus;
            if (fixed[A] + fixed[B] > 0) {
                bus = fixed[B] > fixed[A] ? B : A;
                if (fixed[A] > 0 && fixed[B] > 0) {
                    conflicts++;
                }
            } else {
                long cost = 0;
                for (Map.Entry<String, Integer> t : tally.entrySet()) {
                    int[] c = counts.getOrDefault(t.getKey(), new int[2]);
                    cost += Math.abs(c[A] + t.getValue() - c[B]) - Math.abs(c[A] - c[B] - t.getValue());
                }
                bus = cost < 0 ? A : cost > 0 ? B : turn++ % 2;
            }
            for (Wanted w : cluster) {
                w.bus = w.fixed >= 0 ? w.fixed : bus;
                counts.computeIfAbsent(w.key, k -> new int[2])[w.bus]++;
            }
        }
        for (Wanted w : wanted) {
            if (w.bus == EITHER) {
                continue;
            }
            if (w.load >= 0) {
                setBit(claim[w.bus], w.load);
            }
            for (BlockCell c : w.feed) {
                setBit(claim[w.bus], base.index(c.x(), c.y(), c.z()));
            }
        }
        guard();
    }

    private static long bucket(int x, int y, int z) {
        return ((long) (x & 0x1FFFFF) << 42) | ((long) (y & 0x1FFFFF) << 21) | (z & 0x1FFFFF);
    }

    private static int find(int[] root, int i) {
        int r = i;
        while (root[r] != r) {
            root[r] = root[root[r]];
            r = root[r];
        }
        return r;
    }

    private static void union(int[] root, int a, int b) {
        int ra = find(root, a);
        int rb = find(root, b);
        if (ra != rb) {
            root[Math.max(ra, rb)] = Math.min(ra, rb);
        }
    }

    /** Rebuilds each bus's guard: every cell within two of a thing it feeds. */
    private void guard() {
        for (int bus = A; bus <= B; bus++) {
            Arrays.fill(guard[bus], 0L);
            for (long[] mine : new long[][] {claim[bus]}) {
                for (int word = 0; word < mine.length; word++) {
                    long bits = mine[word];
                    while (bits != 0) {
                        int index = (word << 6) + Long.numberOfTrailingZeros(bits);
                        bits &= bits - 1;
                        guardAround(bus, index);
                    }
                }
            }
        }
    }

    private void guardAround(int bus, int index) {
        int x = base.x(index);
        int y = base.y(index);
        int z = base.z(index);
        for (int dx = -2; dx <= 2; dx++) {
            for (int dy = -2 + Math.abs(dx); dy <= 2 - Math.abs(dx); dy++) {
                int rz = 2 - Math.abs(dx) - Math.abs(dy);
                for (int dz = -rz; dz <= rz; dz++) {
                    if (base.inGrid(x + dx, y + dy, z + dz)) {
                        setBit(guard[bus], base.index(x + dx, y + dy, z + dz));
                    }
                }
            }
        }
    }

    /** The loads the zone-and-plant sweep keeps fed: thrust, air, gravity, sight and shields. */
    private static boolean critical(CoscoLayout.ReservationKind kind) {
        return switch (kind) {
            case MAIN_ENGINE, RETRO_ENGINE, LATERAL_ENGINE, DORSAL_ENGINE, LIFT_ENGINE, RCS, LIFE_SUPPORT,
                    GRAVITY_GENERATOR, SENSOR, SHIELD_GENERATOR, SHIELD_EMITTER -> true;
            default -> false;
        };
    }

    /** The cells beside a powered thing a conduit can take: structure, or for a mount, its own skin. */
    private List<Integer> attachCells(BlockCell c, boolean exterior) {
        List<Integer> cells = new ArrayList<>();
        for (int[] f : FACES) {
            int x = c.x() + f[0];
            int y = c.y() + f[1];
            int z = c.z() + f[2];
            if (!base.inGrid(x, y, z)) {
                continue;
            }
            int index = base.index(x, y, z);
            if (routable(index)) {
                cells.add(index);
            } else if (exterior && !placed.containsKey(index) && SKIN.contains(base.at(x, y, z))) {
                cells.add(index);
            }
        }
        return cells;
    }

    private void doorTerminals() {
        for (int index = 0; index < base.codes.length; index++) {
            if (base.codes[index] != CoscoBlocks.Block.BLAST_DOOR.code()) {
                continue;
            }
            int x = base.x(index);
            int y = base.y(index);
            int z = base.z(index);
            boolean hullDoor = false;
            for (BlockRegion door : layout.hullDoors) {
                hullDoor |= CoscoLayout.contains(door, x, y, z);
            }
            if (hullDoor) {
                continue;
            }
            BlockCell cell = new BlockCell(x, y, z);
            wanted.add(new Wanted("DOOR " + cell, index, attachCells(cell, false), "DOOR", EITHER, false));
            for (int n : neighbours(index)) {
                setBit(doorSides, n);
            }
        }
    }

    /** An airlock's own feed is its terminal: on bus A or B alternately, claimed for that bus from the start. */
    private void airlockTerminals() {
        int n = 0;
        for (AirlockModule lock : layout.airlocks()) {
            int bus = n++ % 2;
            List<Integer> cells = new ArrayList<>();
            List<BlockCell> feed = new ArrayList<>();
            for (BlockCell c : lock.feed()) {
                if (base.at(c.x(), c.y(), c.z()) == CoscoBlocks.Block.CONDUIT) {
                    int index = base.index(c.x(), c.y(), c.z());
                    cells.add(index);
                    feed.add(c);
                }
            }
            Wanted w = new Wanted("AIRLOCK " + lock.name(), -1, cells, "AIRLOCK", bus, false);
            w.feed = List.copyOf(feed);
            wanted.add(w);
        }
    }

    // ------------------------------------------------------------------ the grid

    private static boolean bit(long[] bits, int index) {
        return (bits[index >>> 6] & (1L << index)) != 0;
    }

    private static void setBit(long[] bits, int index) {
        bits[index >>> 6] |= 1L << index;
    }

    private static void clearBit(long[] bits, int index) {
        bits[index >>> 6] &= ~(1L << index);
    }

    private boolean inNet(int bus, int index) {
        return bit(net[bus], index);
    }

    private boolean node(int index) {
        return bit(net[A], index) || bit(net[B], index) || bit(tieCells, index);
    }

    /** Marks a cell as one of a bus's nodes to be: the other bus keeps off it and every cell beside it. */
    private void reserveNode(int bus, int index) {
        setBit(near[1 - bus], index);
        int x = base.x(index);
        int y = base.y(index);
        int z = base.z(index);
        for (int[] f : FACES) {
            if (base.inGrid(x + f[0], y + f[1], z + f[2])) {
                setBit(near[1 - bus], base.index(x + f[0], y + f[1], z + f[2]));
            }
        }
    }

    private void addNet(int bus, int index) {
        if (inNet(bus, index)) {
            return;
        }
        setBit(net[bus], index);
        reserveNode(bus, index);
        if (nodeCount == nodes.length) {
            nodes = Arrays.copyOf(nodes, nodes.length * 2);
        }
        nodes[nodeCount++] = index;
    }

    /** Whether a conduit may take a cell: routable structure, not skin, not taken by a fitting. */
    private boolean routable(int index) {
        return (route[index >>> 6] & (1L << index)) != 0;
    }

    /** Whether a cell is within two of a powered block the other bus feeds. */
    private boolean besideOther(int bus, int index) {
        return bit(guard[1 - bus], index);
    }

    /** Whether a bus may lay conduit in a cell, wherever the cell's own kind allows it. */
    private boolean clearFor(int bus, int index) {
        return !bit(near[bus], index) && !bit(tieCells, index) && !besideOther(bus, index);
    }

    /**
     * Whether a bus may route through a cell: never along a door's sill, lintel or jambs, which a run only
     * ever ends in to feed the leaf beside it, so no trunk passing a door can squeeze a leaf off both buses.
     */
    private boolean routableFor(int bus, int index) {
        return routable(index) && !bit(doorSides, index) && clearFor(bus, index);
    }

    /**
     * Every cell a conduit may take: structure that is solid and replaceable, none of whose faces is open
     * space (so the skin stays skin), and that no fitting has taken.
     */
    private long[] routableCells() {
        long[] cells = new long[(base.codes.length >>> 6) + 1];
        boolean[] kinds = new boolean[CoscoBlocks.Block.values().length + 1];
        for (CoscoBlocks.Block block : ROUTABLE) {
            kinds[block.code()] = true;
        }
        for (int index = 0; index < base.codes.length; index++) {
            byte code = base.codes[index];
            if (code == 0 || !kinds[code]) {
                continue;
            }
            Placed there = placed.get(index);
            if (there != null && there.block() != CoscoBlocks.Block.CONDUIT) {
                continue;
            }
            int x = base.x(index);
            int y = base.y(index);
            int z = base.z(index);
            boolean skin = false;
            for (int[] f : FACES) {
                if (!layout.inside(x + f[0], y + f[1], z + f[2])) {
                    skin = true;
                    break;
                }
            }
            if (!skin) {
                cells[index >>> 6] |= 1L << index;
            }
        }
        return cells;
    }

    /**
     * Where a door's leaf is the top of a doorway whose ceiling lies one cell above it, the cell of air over the
     * leaf is the door's lintel, left open because the roof steps up across the bulkhead there. No player stands
     * in it, a cell above the head of anyone passing under, and no structure beside the leaf can carry a conduit
     * to it. A feed may take that cell, and so end a run in it, never passing along it (it is a door side). A
     * cell nothing takes stays air.
     */
    private void lintelGaps() {
        for (int index = 0; index < base.codes.length; index++) {
            if (base.codes[index] != CoscoBlocks.Block.BLAST_DOOR.code()) {
                continue;
            }
            int x = base.x(index);
            int y = base.y(index) + 1;
            int z = base.z(index);
            if (!base.inGrid(x, y + 1, z) || base.at(x, y, z) != null || base.at(x, y + 1, z) == null
                    || !layout.inside(x, y, z)) {
                continue;
            }
            int gap = base.index(x, y, z);
            route[gap >>> 6] |= 1L << gap;
        }
    }

    /**
     * Lets a feed cross the skin close round an exterior mount: plate within two cells of it becomes
     * routable, so a mount on a strip of hull its own liner does not reach can still be fed through the
     * plate beside it.
     */
    private void skinAround(BlockCell c) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -2; dz <= 2; dz++) {
                    int x = c.x() + dx;
                    int y = c.y() + dy;
                    int z = c.z() + dz;
                    if (!base.inGrid(x, y, z) || !layout.inside(x, y, z)) {
                        continue;
                    }
                    int index = base.index(x, y, z);
                    if (!placed.containsKey(index) && SKIN.contains(base.at(x, y, z))) {
                        route[index >>> 6] |= 1L << index;
                    }
                }
            }
        }
    }

    /** The cells face-adjacent to one, inside the grid. */
    private int[] neighbours(int index) {
        int[] out = new int[6];
        int n = 0;
        int x = base.x(index);
        int y = base.y(index);
        int z = base.z(index);
        for (int[] f : FACES) {
            if (base.inGrid(x + f[0], y + f[1], z + f[2])) {
                out[n++] = base.index(x + f[0], y + f[1], z + f[2]);
            }
        }
        return Arrays.copyOf(out, n);
    }

    /**
     * Joins each bus's banks into one network, each to the nearest network of its bus so far, the two
     * buses taking turns so neither takes every way through a narrow place first.
     */
    private void joinBanks() {
        List<List<Bank>> remaining = List.of(new ArrayList<>(), new ArrayList<>());
        for (Bank bank : banks) {
            remaining.get(bank.bus()).add(bank);
        }
        for (int bus = A; bus <= B; bus++) {
            if (!remaining.get(bus).isEmpty()) {
                for (BlockCell c : remaining.get(bus).remove(0).cells()) {
                    addNet(bus, base.index(c.x(), c.y(), c.z()));
                }
            }
        }
        boolean progress = true;
        while (progress) {
            progress = false;
            for (int bus = A; bus <= B; bus++) {
                List<Bank> left = remaining.get(bus);
                if (left.isEmpty()) {
                    continue;
                }
                Map<Integer, Integer> goal = new HashMap<>();
                for (int g = 0; g < left.size(); g++) {
                    for (BlockCell c : left.get(g).cells()) {
                        for (int n : neighbours(base.index(c.x(), c.y(), c.z()))) {
                            if (routableFor(bus, n)) {
                                goal.putIfAbsent(n, g);
                            }
                        }
                    }
                }
                int[] reached = search(bus, goal);
                if (reached == null) {
                    // A bank this bus cannot reach: it stands as a network of its own, and is named.
                    for (Bank bank : left) {
                        BlockCell c = bank.cells().get(0);
                        unfed.add(new Terminal("BANK " + bank.plant() + " " + (bank.bus() == A ? "A" : "B"), c));
                        for (BlockCell cell : bank.cells()) {
                            addNet(bus, base.index(cell.x(), cell.y(), cell.z()));
                        }
                    }
                    left.clear();
                    continue;
                }
                trace(bus, reached[0]);
                for (BlockCell c : left.remove(reached[1]).cells()) {
                    addNet(bus, base.index(c.x(), c.y(), c.z()));
                }
                progress = true;
            }
        }
    }

    /**
     * Breadth-first from a bus's network through the cells it may take until a goal cell is reached.
     *
     * @return {reached cell, its goal's value}, or null when none is reachable
     */
    private int[] search(int bus, Map<Integer, Integer> goal) {
        Arrays.fill(parent, (byte) 0);
        int[] queue = new int[1 << 16];
        int head = 0;
        int tail = 0;
        for (int i = 0; i < nodeCount; i++) {
            if (inNet(bus, nodes[i]) && parent[nodes[i]] == 0) {
                parent[nodes[i]] = 7;
                queue = push(queue, tail++, nodes[i]);
            }
        }
        while (head < tail) {
            int index = queue[head++];
            int x = base.x(index);
            int y = base.y(index);
            int z = base.z(index);
            for (int d = 0; d < 6; d++) {
                int nx = x + FACES[d][0];
                int ny = y + FACES[d][1];
                int nz = z + FACES[d][2];
                if (!base.inGrid(nx, ny, nz)) {
                    continue;
                }
                int next = base.index(nx, ny, nz);
                if (parent[next] != 0 || !routableFor(bus, next)) {
                    continue;
                }
                parent[next] = (byte) (d + 1);
                Integer hit = goal.get(next);
                if (hit != null) {
                    return new int[] {next, hit};
                }
                queue = push(queue, tail++, next);
            }
        }
        return null;
    }

    /**
     * Grows both buses out to what they feed in rounds, nearest things first, the buses taking turns:
     * each round searches outward from everything one bus has laid so far, joins the next {@value #BATCH}
     * things it reaches by the paths it reached them along, and stops. Joining the nearest first, to the
     * grid as it stands, is what makes branches share trunks. A thing its own bus cannot reach is handed
     * to the other bus once, and named if neither can.
     */
    private final Map<Integer, Wanted> doorAt = new HashMap<>();

    /** What is still waiting for the grid, from before the banks are joined. */
    private Set<Wanted> pending;

    private void feed() {
        Map<Integer, List<Wanted>> byCell = new HashMap<>();
        for (Wanted w : wanted) {
            if (w.fed) {
                continue;
            }
            pending.remove(w);
            if (alreadyFed(w)) {
                joined(w, w.bus == EITHER ? (touches(w, A) ? A : B) : w.bus);
                continue;
            }
            if (w.cells.isEmpty()) {
                unfed.add(new Terminal(w.what, cellOf(w)));
                continue;
            }
            pending.add(w);
            for (int cell : w.cells) {
                byCell.computeIfAbsent(cell, c -> new ArrayList<>()).add(w);
            }
        }
        Arrays.fill(parent, (byte) 0);
        touched = 0;
        boolean handedOver = false;
        while (!pending.isEmpty()) {
            int joined = round(A, byCell, pending) + round(B, byCell, pending);
            if (joined > 0) {
                continue;
            }
            if (!handedOver) {
                handedOver = true;
                for (Wanted w : pending) {
                    if (w.load >= 0 && w.fixed != EITHER) {
                        clearBit(claim[w.bus], w.load);
                        w.bus = 1 - w.bus;
                        setBit(claim[w.bus], w.load);
                        w.moved = true;
                    }
                }
                guard();
                continue;
            }
            // A whole search of both buses reached nothing still waiting. A door leaf squeezed between the
            // buses may still be reached past the guard, now every guarded thing is fed; the rest is named.
            for (Wanted w : pending) {
                boolean fed = w.bus == EITHER && (straggler(w, A) || straggler(w, B) || ripUp(w));
                if (!fed) {
                    StringBuilder why = new StringBuilder(w.what + " bus " + w.bus + " attach");
                    for (int c : w.cells) {
                        why.append(" [").append(base.x(c)).append(',').append(base.y(c)).append(',').append(base.z(c))
                                .append(" r").append(routable(c) ? 1 : 0).append(" nA").append(bit(near[A], c) ? 1 : 0)
                                .append(" nB").append(bit(near[B], c) ? 1 : 0).append(" gA")
                                .append(bit(guard[A], c) ? 1 : 0).append(" gB").append(bit(guard[B], c) ? 1 : 0)
                                .append(" node").append(node(c) ? 1 : 0).append(']');
                    }
                    unfed.add(new Terminal(why.toString(), cellOf(w)));
                }
            }
            pending.clear();
        }
    }

    /** One round of one bus's growth: the nearest {@value #BATCH} things it can reach, joined. */
    private int round(int bus, Map<Integer, List<Wanted>> byCell, Set<Wanted> pending) {
        for (int i = 0; i < touched; i++) {
            parent[visited[i]] = 0;
        }
        touched = 0;
        int[] queue = new int[1 << 16];
        int head = 0;
        int tail = 0;
        for (int i = 0; i < nodeCount; i++) {
            int index = nodes[i];
            if (inNet(bus, index) && parent[index] == 0) {
                visit(index, (byte) 7);
                queue = push(queue, tail++, index);
            }
        }
        int joined = 0;
        while (head < tail && joined < BATCH) {
            int index = queue[head++];
            int x = base.x(index);
            int y = base.y(index);
            int z = base.z(index);
            for (int d = 0; d < 6; d++) {
                int nx = x + FACES[d][0];
                int ny = y + FACES[d][1];
                int nz = z + FACES[d][2];
                if (!base.inGrid(nx, ny, nz)) {
                    continue;
                }
                int next = base.index(nx, ny, nz);
                if (parent[next] != 0) {
                    continue;
                }
                boolean route = routable(next) && !bit(doorSides, next);
                List<Wanted> waiting = byCell.get(next);
                if ((!route && waiting == null) || !clearFor(bus, next)) {
                    continue;
                }
                boolean attach = false;
                if (waiting != null) {
                    for (Wanted w : waiting) {
                        attach |= (w.bus == bus || w.bus == EITHER) && pending.contains(w);
                    }
                }
                if (!attach && !route) {
                    continue;
                }
                visit(next, (byte) (d + 1));
                if (attach) {
                    trace(bus, next);
                    for (Wanted w : waiting) {
                        if ((w.bus == bus || w.bus == EITHER) && pending.remove(w)) {
                            joined(w, bus);
                            joined++;
                        }
                    }
                }
                if (route) {
                    queue = push(queue, tail++, next);
                }
            }
        }
        return joined;
    }

    /**
     * A last run to a door leaf neither bus reached: from the leaf out through cells the bus may take
     * without the two-cell guard (it still keeps off the other bus's nodes and the things it feeds), to a
     * cell beside the bus.
     */
    private boolean straggler(Wanted w, int bus) {
        for (int i = 0; i < touched; i++) {
            parent[visited[i]] = 0;
        }
        touched = 0;
        int[] queue = new int[1 << 12];
        int head = 0;
        int tail = 0;
        visit(w.load, (byte) 7);
        queue = push(queue, tail++, w.load);
        while (head < tail && touched < 200_000) {
            int index = queue[head++];
            for (int d = 0; d < 6; d++) {
                int nx = base.x(index) + FACES[d][0];
                int ny = base.y(index) + FACES[d][1];
                int nz = base.z(index) + FACES[d][2];
                if (!base.inGrid(nx, ny, nz)) {
                    continue;
                }
                int next = base.index(nx, ny, nz);
                if (parent[next] != 0 || !routable(next) || node(next) || bit(near[bus], next)
                        || adjacentTo(claim[1 - bus], next)) {
                    continue;
                }
                visit(next, (byte) (d + 1));
                for (int n : neighbours(next)) {
                    if (inNet(bus, n)) {
                        lay(bus, runBack(next));
                        joined(w, bus);
                        return true;
                    }
                }
                queue = push(queue, tail++, next);
            }
        }
        return false;
    }

    /**
     * A door leaf squeezed between the buses: every way in is a cell with a node of each bus beside it.
     * Where the nodes of one bus beside such a cell are the ends of branches that feed nothing but door
     * leaves, those branches are taken back until what is left of them is three cells off; the other bus
     * lays the cell and feeds the leaf, and each leaf the taken branches fed is fed again.
     */
    private boolean ripUp(Wanted w) {
        for (int c : w.cells) {
            if (!routable(c) || node(c)) {
                continue;
            }
            for (int bus = A; bus <= B; bus++) {
                int other = 1 - bus;
                if (!adjacentTo(net[bus], c) || adjacentTo(claim[other], c)) {
                    continue;
                }
                List<Placed> taken = new ArrayList<>();
                boolean ok = true;
                for (int e : neighbours(c)) {
                    int at = e;
                    while (ok && inNet(other, at)) {
                        if (!deadEnd(other, at)) {
                            ok = false;
                            break;
                        }
                        int onward = -1;
                        for (int n : neighbours(at)) {
                            if (inNet(other, n)) {
                                onward = n;
                            }
                        }
                        taken.add(placed.get(at));
                        clearBit(net[other], at);
                        placed.remove(at);
                        conduits--;
                        if (onward < 0 || distance(onward, c) >= 3) {
                            break;
                        }
                        at = onward;
                    }
                }
                if (!ok || taken.isEmpty()) {
                    for (Placed p : taken) {
                        int index = base.index(p.x(), p.y(), p.z());
                        setBit(net[other], index);
                        placed.put(index, p);
                        conduits++;
                    }
                    continue;
                }
                rebuildNear();
                if (bit(near[bus], c)) {
                    throw new IllegalStateException("a squeezed door's cell is still beside the other bus: " + w.what);
                }
                lay(bus, new ArrayList<>(List.of(c)));
                joined(w, bus);
                for (Placed p : taken) {
                    for (int n : neighbours(base.index(p.x(), p.y(), p.z()))) {
                        Wanted leaf = doorAt.get(n);
                        if (leaf != null && leaf.fed && !touches(leaf, A) && !touches(leaf, B)) {
                            leaf.fed = false;
                            fed.merge(leaf.kind(), -1, Integer::sum);
                            if (!straggler(leaf, bus) && !straggler(leaf, other)) {
                                unfed.add(new Terminal(leaf.what + " (lost to a squeezed door)", cellOf(leaf)));
                            }
                        }
                    }
                }
                return true;
            }
        }
        return false;
    }

    private int distance(int a, int b) {
        return Math.abs(base.x(a) - base.x(b)) + Math.abs(base.y(a) - base.y(b)) + Math.abs(base.z(a) - base.z(b));
    }

    /** Whether a node is a conduit this pass laid at the end of a branch, beside no guarded load. */
    private boolean deadEnd(int bus, int index) {
        Placed there = placed.get(index);
        if (there == null || there.block() != CoscoBlocks.Block.CONDUIT || bankCell(index)
                || adjacentTo(claim[bus], index) || adjacentTo(tieCells, index)) {
            return false;
        }
        int links = 0;
        for (int n : neighbours(index)) {
            if (inNet(bus, n)) {
                links++;
            }
        }
        return links == 1;
    }

    private boolean bankCell(int index) {
        for (Bank bank : banks) {
            for (BlockCell c : bank.cells()) {
                if (base.index(c.x(), c.y(), c.z()) == index) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Every cell each bus may not take, again, from the nodes as they stand. */
    private void rebuildNear() {
        Arrays.fill(near[A], 0L);
        Arrays.fill(near[B], 0L);
        for (int i = 0; i < nodeCount; i++) {
            for (int bus = A; bus <= B; bus++) {
                if (inNet(bus, nodes[i])) {
                    reserveNode(bus, nodes[i]);
                }
            }
        }
    }

    private boolean adjacentTo(long[] bits, int index) {
        for (int n : neighbours(index)) {
            if (bit(bits, n)) {
                return true;
            }
        }
        return false;
    }

    private void joined(Wanted w, int bus) {
        w.fed = true;
        fed.merge(w.kind(), 1, Integer::sum);
        for (BlockCell c : w.feed) {
            addNet(bus, base.index(c.x(), c.y(), c.z()));
        }
    }

    private boolean alreadyFed(Wanted w) {
        return w.bus == EITHER ? touches(w, A) || touches(w, B) : touches(w, w.bus);
    }

    private boolean touches(Wanted w, int bus) {
        for (int cell : w.cells) {
            if (inNet(bus, cell)) {
                return true;
            }
        }
        return false;
    }

    private BlockCell cellOf(Wanted w) {
        int index = w.load >= 0 ? w.load : w.cells.isEmpty() ? -1 : w.cells.get(0);
        return index < 0 ? null : new BlockCell(base.x(index), base.y(index), base.z(index));
    }

    private int[] visited = new int[1 << 16];
    private int touched;

    private void visit(int index, byte from) {
        parent[index] = from;
        if (touched == visited.length) {
            visited = Arrays.copyOf(visited, visited.length * 2);
        }
        visited[touched++] = index;
    }

    /** Walks back from a reached cell to the bus's network, turning every cell on the way into conduit. */
    private void trace(int bus, int from) {
        List<Integer> laid = new ArrayList<>();
        int index = from;
        while (!inNet(bus, index)) {
            addNet(bus, index);
            laid.add(index);
            if (!placed.containsKey(index) && base.codes[index] != CoscoBlocks.Block.CONDUIT.code()) {
                place(base.x(index), base.y(index), base.z(index), CoscoBlocks.Block.CONDUIT, null);
                conduits++;
            }
            byte d = parent[index];
            if (d == 7 || d == 0) {
                break;
            }
            int[] f = FACES[d - 1];
            index = base.index(base.x(index) - f[0], base.y(index) - f[1], base.z(index) - f[2]);
        }
        laid.forEach(cell -> doorsBeside(bus, cell));
    }

    /**
     * A bus passing within two cells of a door leaf nobody feeds feeds it there and then — and every leaf
     * of that door it can reach along the door's sill, lintel and jambs — so no bus ever passes a waiting
     * door and leaves its only way in beside it for the other bus to close off.
     */
    private void doorsBeside(int bus, int from) {
        if (pending == null) {
            return;
        }
        java.util.ArrayDeque<Integer> stack = new java.util.ArrayDeque<>();
        stack.push(from);
        while (!stack.isEmpty()) {
            int p = stack.pop();
            for (int q : neighbours(p)) {
                if (!bit(doorSides, q) || !routable(q) || node(q) || !clearFor(bus, q)) {
                    continue;
                }
                boolean feeds = false;
                for (int l : neighbours(q)) {
                    Wanted leaf = doorAt.get(l);
                    feeds |= leaf != null && !leaf.fed && pending.contains(leaf);
                }
                if (!feeds) {
                    continue;
                }
                addNet(bus, q);
                if (!placed.containsKey(q) && base.codes[q] != CoscoBlocks.Block.CONDUIT.code()) {
                    place(base.x(q), base.y(q), base.z(q), CoscoBlocks.Block.CONDUIT, null);
                    conduits++;
                }
                for (int l : neighbours(q)) {
                    Wanted leaf = doorAt.get(l);
                    if (leaf != null && !leaf.fed && pending.remove(leaf)) {
                        joined(leaf, bus);
                    }
                }
                stack.push(q);
            }
        }
    }

    private static int[] push(int[] queue, int at, int value) {
        int[] q = queue;
        if (at >= q.length) {
            q = Arrays.copyOf(q, q.length * 2);
        }
        q[at] = value;
        return q;
    }

    // ------------------------------------------------------------------ cross-ties

    private int zoneAt(int index) {
        byte known = zoneCache[index];
        if (known != 0) {
            return known - 1;
        }
        int zone = layout.systemZoneOf(base.x(index), base.y(index), base.z(index));
        zoneCache[index] = (byte) (zone + 1);
        return zone;
    }

    /**
     * One cross-tie in every zone both buses reach: a breaker in a cell of the zone with bus B on one face,
     * joined to bus A by the shortest run of A's conduit inside the zone.
     */
    private void crossTies() {
        Set<Integer> zones = new TreeSet<>();
        for (int i = 0; i < nodeCount; i++) {
            zones.add(zoneAt(nodes[i]));
        }
        zones.remove(0);
        for (int zone : zones) {
            int tie = tieIn(zone);
            if (tie >= 0) {
                placeTie(tie);
            }
        }
    }

    private void placeTie(int tie) {
        place(base.x(tie), base.y(tie), base.z(tie), CoscoBlocks.Block.BREAKER, null);
        setBit(tieCells, tie);
        clearBit(route, tie);
        if (nodeCount == nodes.length) {
            nodes = Arrays.copyOf(nodes, nodes.length * 2);
        }
        nodes[nodeCount++] = tie;
        ties.add(new CrossTie(zoneAt(tie), new BlockCell(base.x(tie), base.y(tie), base.z(tie))));
    }

    /** The breaker cell for one zone's cross-tie, its run of A laid; -1 when the buses do not both reach it. */
    private int tieIn(int zone) {
        for (int i = 0; i < touched; i++) {
            parent[visited[i]] = 0;
        }
        touched = 0;
        int[] queue = new int[1 << 12];
        int head = 0;
        int tail = 0;
        boolean hasB = false;
        for (int i = 0; i < nodeCount; i++) {
            int index = nodes[i];
            if (inNet(A, index) && zoneAt(index) == zone) {
                visit(index, (byte) 7);
                queue = push(queue, tail++, index);
            }
            hasB |= inNet(B, index) && zoneAt(index) == zone;
        }
        if (!hasB) {
            return -1;
        }
        while (head < tail && touched < SEARCH_CAP) {
            int index = queue[head++];
            int x = base.x(index);
            int y = base.y(index);
            int z = base.z(index);
            for (int d = 0; d < 6; d++) {
                int nx = x + FACES[d][0];
                int ny = y + FACES[d][1];
                int nz = z + FACES[d][2];
                if (!base.inGrid(nx, ny, nz)) {
                    continue;
                }
                int next = base.index(nx, ny, nz);
                if (parent[next] != 0 || !routable(next) || bit(doorSides, next) || node(next)
                        || zoneAt(next) != zone) {
                    continue;
                }
                if (touchesBusB(next) && !besideOther(A, next) && !besideOther(B, next)) {
                    if (!inNet(A, index)) {
                        trace(A, index);
                    }
                    return next;
                }
                if (!routableFor(A, next)) {
                    continue;
                }
                visit(next, (byte) (d + 1));
                queue = push(queue, tail++, next);
            }
        }
        return -1;
    }

    private boolean touchesBusB(int index) {
        for (int n : neighbours(index)) {
            if (inNet(B, n)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ no single point of failure

    /**
     * The zone-and-plant sweep: for each pressure zone and each plant, taken out of her with every
     * cross-tie closed, every critical load outside the loss that is left on a piece of grid with no
     * generator gets one more run of its own bus from that piece to a live part of the grid, round the
     * loss.
     */
    private void survive() {
        Set<Integer> zones = new TreeSet<>();
        for (int i = 0; i < nodeCount; i++) {
            zones.add(zoneAt(nodes[i]));
        }
        List<Wanted> critical = new ArrayList<>();
        for (Wanted w : wanted) {
            if (w.critical && w.fed && w.load >= 0) {
                critical.add(w);
                zones.add(zoneAt(w.load));
            }
        }
        zones.remove(0);
        long[] live = new long[net[A].length];
        for (int zone : zones) {
            sweep(zone, null, critical, live);
        }
        Set<String> plants = new LinkedHashSet<>();
        banks.forEach(b -> plants.add(b.plant()));
        for (String plant : plants) {
            Set<Integer> lost = new java.util.HashSet<>();
            for (Bank bank : banks) {
                if (bank.plant().equals(plant)) {
                    bank.cells().forEach(c -> lost.add(base.index(c.x(), c.y(), c.z())));
                }
            }
            sweep(0, lost, critical, live);
        }
    }

    /** One loss: a zone (with {@code lost} null) or a plant's cells. */
    private void sweep(int zone, Set<Integer> lost, List<Wanted> critical, long[] live) {
        IntPredicate removed = lost == null ? index -> zoneAt(index) == zone : lost::contains;
        Arrays.fill(live, 0L);
        List<Integer> sources = new ArrayList<>();
        for (Bank bank : banks) {
            for (BlockCell c : bank.cells()) {
                int index = base.index(c.x(), c.y(), c.z());
                if (node(index) && !removed.test(index)) {
                    sources.add(index);
                }
            }
        }
        spread(sources, removed, live);
        for (Wanted w : critical) {
            if (removed.test(w.load) || allLive(w.load, removed, live)) {
                continue;
            }
            if (!repair(w, removed, live)) {
                unrepaired.add(new Terminal(w.what + (lost == null ? " without zone " + zone : " without a plant"),
                        cellOf(w)));
            }
        }
    }

    /** Marks live every node reachable from the sources through nodes not lost. */
    private void spread(List<Integer> sources, IntPredicate removed, long[] live) {
        int[] queue = new int[1 << 12];
        int tail = 0;
        for (int s : sources) {
            if (!bit(live, s)) {
                setBit(live, s);
                queue = push(queue, tail++, s);
            }
        }
        int head = 0;
        while (head < tail) {
            int index = queue[head++];
            for (int n : neighbours(index)) {
                if (!bit(live, n) && node(n) && !removed.test(n)) {
                    setBit(live, n);
                    queue = push(queue, tail++, n);
                }
            }
        }
    }

    /**
     * Whether every node beside a load, outside the loss, is live — the allocator attaches a load to one
     * network it touches, not to the best, so a load beside a dead piece and a live one is not safe.
     */
    private boolean allLive(int load, IntPredicate removed, long[] live) {
        boolean any = false;
        for (int n : neighbours(load)) {
            if (node(n) && !removed.test(n)) {
                if (!bit(live, n)) {
                    return false;
                }
                any = true;
            }
        }
        return any;
    }

    private boolean touchesLive(int load, long[] live) {
        for (int n : neighbours(load)) {
            if (bit(live, n)) {
                return true;
            }
        }
        return false;
    }

    /**
     * One more run for a load cut off by a loss: breadth-first from the load and the dead piece of grid it
     * is on, through the cells its bus may take outside the loss, to a cell beside a live node of its bus;
     * the run is laid, and the load and its piece are live again.
     */
    private boolean repair(Wanted w, IntPredicate removed, long[] live) {
        int bus = w.bus;
        // The dead piece: every node joined to the load's own, outside the loss, that no generator reaches.
        List<Integer> piece = new ArrayList<>();
        Set<Integer> inPiece = new java.util.HashSet<>();
        for (int n : neighbours(w.load)) {
            if (node(n) && !removed.test(n) && !bit(live, n) && inPiece.add(n)) {
                piece.add(n);
            }
        }
        for (int i = 0; i < piece.size(); i++) {
            for (int n : neighbours(piece.get(i))) {
                if (node(n) && !removed.test(n) && !bit(live, n) && inPiece.add(n)) {
                    piece.add(n);
                }
            }
        }
        boolean fedAlready = touchesLive(w.load, live);
        for (int i = 0; i < touched; i++) {
            parent[visited[i]] = 0;
        }
        touched = 0;
        int[] queue = new int[1 << 12];
        int head = 0;
        int tail = 0;
        // The run starts from the dead piece, so the piece is what it brings back. Only when no node of the
        // load's bus is left beside it (every one was in the loss) does it start from the load itself, out
        // through the load's own attach cells, as its first feed did. A run from the load while a dead piece
        // still touches it would feed the load and leave the piece dead beside it, and the allocator attaches
        // a load to one network it touches, not to the best.
        for (int index : piece) {
            if (inNet(bus, index)) {
                visit(index, (byte) 7);
                queue = push(queue, tail++, index);
            }
        }
        boolean fromLoad = tail == 0;
        if (fromLoad) {
            if (fedAlready) {
                return false;
            }
            visit(w.load, (byte) 7);
            queue = push(queue, tail++, w.load);
        }
        while (head < tail && touched < SEARCH_CAP) {
            int index = queue[head++];
            int x = base.x(index);
            int y = base.y(index);
            int z = base.z(index);
            for (int d = 0; d < 6; d++) {
                int nx = x + FACES[d][0];
                int ny = y + FACES[d][1];
                int nz = z + FACES[d][2];
                if (!base.inGrid(nx, ny, nz)) {
                    continue;
                }
                int next = base.index(nx, ny, nz);
                // A run from the load itself leaves through its own attach cells, and may keep to her skin
                // from there: a mount on her plating whose one feed crossed into the loss has no structure
                // of its own zone beside it, only plating.
                boolean attach = index == w.load ? w.cells.contains(next)
                        : fromLoad && !placed.containsKey(next) && SKIN.contains(base.at(nx, ny, nz));
                if (parent[next] != 0 || !(routable(next) || attach) || bit(doorSides, next) || removed.test(next)
                        || node(next)) {
                    continue;
                }
                int feeds = liveBuses(nx, ny, nz, live);
                if ((feeds & 1 << (1 - bus)) != 0 && !besideOther(A, next) && !besideOther(B, next) && !fromLoad) {
                    // (A run that starts at the load itself would reach generation only through the tie,
                    // and with the tie open in service it would feed nothing: a tie joins the piece.)
                    // A cross-tie here, to the other bus where it is live: the run of this bus up to it.
                    List<Integer> run = runBack(index);
                    lay(bus, run);
                    placeTie(next);
                    repairs++;
                    run.add(next);
                    run.addAll(piece);
                    spread(run, removed, live);
                    return true;
                }
                if (!clearFor(bus, next)) {
                    continue;
                }
                visit(next, (byte) (d + 1));
                if ((feeds & 1 << bus) != 0) {
                    // Lay the run from the live grid back to the piece, then the piece is live.
                    List<Integer> run = runBack(next);
                    lay(bus, run);
                    repairs++;
                    if (!fromLoad) {
                        run.addAll(piece);
                    }
                    spread(run, removed, live);
                    return true;
                }
                queue = push(queue, tail++, next);
            }
        }
        return false;
    }

    /** Where the search that reached a cell started. */
    private int sourceOf(int from) {
        int at = from;
        while (parent[at] != 7 && parent[at] != 0) {
            int[] f = FACES[parent[at] - 1];
            at = base.index(base.x(at) - f[0], base.y(at) - f[1], base.z(at) - f[2]);
        }
        return at;
    }

    /** The cells from one back along the search to where it started, the start excluded. */
    private List<Integer> runBack(int from) {
        List<Integer> run = new ArrayList<>();
        int at = from;
        while (parent[at] != 7 && parent[at] != 0) {
            run.add(at);
            int[] f = FACES[parent[at] - 1];
            at = base.index(base.x(at) - f[0], base.y(at) - f[1], base.z(at) - f[2]);
        }
        return run;
    }

    private void lay(int bus, List<Integer> run) {
        for (int cell : run) {
            addNet(bus, cell);
            if (!placed.containsKey(cell) && base.codes[cell] != CoscoBlocks.Block.CONDUIT.code()) {
                place(base.x(cell), base.y(cell), base.z(cell), CoscoBlocks.Block.CONDUIT, null);
                conduits++;
            }
        }
        run.forEach(cell -> doorsBeside(bus, cell));
    }

    /** Check both feeds on one pass over the adjacent cells, without building a list for every route candidate. */
    private int liveBuses(int x, int y, int z, long[] live) {
        int feeds = 0;
        for (int[] face : FACES) {
            int nx = x + face[0];
            int ny = y + face[1];
            int nz = z + face[2];
            if (base.inGrid(nx, ny, nz)) {
                int index = base.index(nx, ny, nz);
                if (bit(live, index)) {
                    feeds |= inNet(A, index) ? 1 << A : 0;
                    feeds |= inNet(B, index) ? 1 << B : 0;
                }
            }
        }
        return feeds;
    }

    /** Files every placed block under its section, once planning is done. */
    void index() {
        for (Placed p : placed.values()) {
            bySection.computeIfAbsent(HullSource.SectionKey.containing(p.x(), p.y(), p.z()),
                    k -> new ArrayList<>()).add(p);
        }
    }
}
