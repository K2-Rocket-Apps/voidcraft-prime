package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.bootstrap.scenario.HullSource;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The USS Cosco's systems pass (Issue #279, M5b): every reserved cell gets its real block, and one
 * power grid is laid through her structure so every powered thing touches a conduit.
 *
 * <p><b>Blocks.</b> The plan's reservations become the production blocks discovery authors components
 * from: the twelve bridge consoles and both viewscreens, capital reactor cores in four plants and a
 * stack of them in the warp core's shaft, capital life support, gravity generators and shield emitters,
 * capital phaser-site beam mounts, torpedo tubes with two capital magazines behind each, point defense
 * (standard, every eighth capital), capital sensor arrays, capital main, retro, lateral, dorsal and lift
 * engines and manoeuvring thrusters, hull cameras and turbolift pads.
 *
 * <p><b>Power.</b> ADR-0012 joins power nodes by face adjacency and ADR-0016 attaches a load to the
 * network of a node it touches, so a load is powered exactly when a conduit or a generator touches
 * it, and a door leaf moves only when one touches it. The grid is grown, not drawn:
 *
 * <ol>
 *   <li>the generator groups (the four plants and the warp core's plinth) are joined into one network,
 *       nearest first, by shortest paths through her structure;
 *   <li>one breadth-first search then grows out of that network through the cells a conduit may
 *       replace, and every powered thing it reaches is joined to it by the path it was reached along.
 * </ol>
 *
 * <p>A conduit only ever replaces structure that is already solid and not skin: spall liner, armour,
 * bulkhead plating, wall panels, deck plating, ribs and light strips. So the grid changes neither where
 * a player can walk, nor which cells hold air, nor what her outside looks like — except that a mount on
 * her skin with no structure behind it (a torpedo tube with its magazines behind it) is fed through the
 * skin cell beside it. Paths share their prefixes, so the grid is a tree of trunks and branches rather
 * than a wire per load.
 *
 * <p><b>What is not fed.</b> The shuttle bay's and hangars' great doors are fields of blast doors with
 * open space on one side and the bay on the other; no conduit can touch a leaf in the middle of one, so
 * they are left unpowered (shut) until the hangar work gives them a mechanism. Every other door, and
 * every powered system, is fed, and {@link #unfed()} names anything that is not.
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

    /** How many reactor-core levels the warp core's shaft holds, above its plinth. */
    static final int WARP_CORE_LEVELS = 4;

    /** Every eighth point-defense site mounts a capital mount; the rest are standard. */
    static final int CAPITAL_POINT_DEFENSE_EVERY = 8;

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
    }

    private final CoscoLayout layout;
    private Base base;
    private final Map<Integer, Placed> placed = new HashMap<>();
    private final Map<HullSource.SectionKey, List<Placed>> bySection = new HashMap<>();
    private final List<Terminal> unfed = new ArrayList<>();
    private final Map<String, Integer> fed = new TreeMap<>();
    private int conduits;
    /** Cells in the grid: generators, conduits placed or already there. */
    private long[] net;
    /** BFS parent direction per cell, 1..6, or 7 for a source; 0 unvisited. */
    private byte[] parent;
    /** Cells a conduit may take, fixed once the fittings are placed. */
    private long[] route;

    private CoscoSystems(CoscoLayout layout, Base base) {
        this.layout = layout;
        this.base = base;
        this.net = new long[(base.codes.length >>> 6) + 1];
        this.parent = new byte[base.codes.length];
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
        systems.run();
        systems.index();
        // The planning state is a few bytes a cell of her whole box: let it go once the plan is made.
        systems.base = null;
        systems.net = null;
        systems.parent = null;
        systems.route = null;
        systems.visited = null;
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

    /** @return how many powered things of each kind the grid reached */
    Map<String, Integer> fed() {
        return Collections.unmodifiableMap(fed);
    }

    /** @return how many conduit blocks the grid added */
    int conduits() {
        return conduits;
    }

    // ------------------------------------------------------------------ the blocks

    private void run() {
        List<List<Integer>> generators = new ArrayList<>();
        Map<String, BlockCell> powered = new LinkedHashMap<>();
        placeComponents(generators, powered);
        route = routableCells();
        powered.values().forEach(c -> {
            if (!layout.interiorAt(c.x(), c.y(), c.z())) {
                skinAround(c);
            }
        });
        Map<String, List<Integer>> terminals = new LinkedHashMap<>();
        powered.forEach((what, c) -> terminals.put(what, attachCells(c, !layout.interiorAt(c.x(), c.y(), c.z()))));
        doorTerminals(terminals);
        airlockTerminals(terminals);
        joinGenerators(generators);
        feed(terminals);
    }

    private void place(int x, int y, int z, CoscoBlocks.Block block, BlockFacing facing) {
        int index = base.index(x, y, z);
        placed.put(index, new Placed(x, y, z, block, facing));
    }

    private void placeComponents(List<List<Integer>> generators, Map<String, BlockCell> powered) {
        Map<CoscoLayout.ReservationKind, Integer> seen = new EnumMap<>(CoscoLayout.ReservationKind.class);
        Map<String, List<Integer>> plants = new LinkedHashMap<>();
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
            };
            if (block == null) {
                continue;
            }
            place(c.x(), c.y(), c.z(), block, facing);
            if (r.kind() == CoscoLayout.ReservationKind.REACTOR_CORE) {
                plants.computeIfAbsent(r.group(), g -> new ArrayList<>()).add(base.index(c.x(), c.y(), c.z()));
            } else if (powered(r.kind())) {
                powered.put(r.kind() + " " + r.label() + " " + c, c);
            }
        }
        generators.addAll(plants.values());
        warpCore(generators);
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
            default -> throw new IllegalStateException("no console for role " + role);
        };
    }

    /**
     * The warp core: in the shaft's inner four-by-four, a plinth of conduit on main engineering's deck
     * and {@value #WARP_CORE_LEVELS} levels of capital reactor cores round a glowing centre above it. The
     * rest of the shaft stays clear inside its glass.
     */
    private void warpCore(List<List<Integer>> generators) {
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
        List<Integer> group = new ArrayList<>();
        for (CoscoLayout.Reservation r : shaft) {
            BlockCell c = r.cell();
            int level = c.y() - floor;
            boolean edge = c.x() == minX || c.x() == maxX || c.z() == minZ || c.z() == maxZ;
            if (level == 0) {
                place(c.x(), c.y(), c.z(), CoscoBlocks.Block.CONDUIT, null);
                group.add(base.index(c.x(), c.y(), c.z()));
                conduits++;
            } else if (level >= 1 && level <= WARP_CORE_LEVELS) {
                place(c.x(), c.y(), c.z(), edge ? CoscoBlocks.Block.REACTOR_CORE : CoscoBlocks.Block.SEA_LANTERN,
                        null);
                if (edge) {
                    group.add(base.index(c.x(), c.y(), c.z()));
                }
            }
        }
        if (!group.isEmpty()) {
            generators.add(group);
        }
    }

    // ------------------------------------------------------------------ what must touch the grid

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

    private void doorTerminals(Map<String, List<Integer>> terminals) {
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
            terminals.put("DOOR " + new BlockCell(x, y, z), attachCells(new BlockCell(x, y, z), false));
        }
    }

    private void airlockTerminals(Map<String, List<Integer>> terminals) {
        for (AirlockModule lock : layout.airlocks()) {
            List<Integer> cells = new ArrayList<>();
            for (BlockCell c : lock.feed()) {
                if (base.at(c.x(), c.y(), c.z()) == CoscoBlocks.Block.CONDUIT) {
                    cells.add(base.index(c.x(), c.y(), c.z()));
                }
            }
            terminals.put("AIRLOCK " + lock.name(), cells);
        }
    }

    // ------------------------------------------------------------------ the grid

    private boolean inNet(int index) {
        return (net[index >>> 6] & (1L << index)) != 0;
    }

    private void addNet(int index) {
        net[index >>> 6] |= 1L << index;
    }

    /** Whether a conduit may take a cell: routable structure, not skin, not taken by a fitting. */
    private boolean routable(int index) {
        return (route[index >>> 6] & (1L << index)) != 0;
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

    /** Joins the generator groups into one network, each to the nearest network so far. */
    private void joinGenerators(List<List<Integer>> groups) {
        if (groups.isEmpty()) {
            return;
        }
        groups.get(0).forEach(this::addNet);
        List<List<Integer>> remaining = new ArrayList<>(groups.subList(1, groups.size()));
        while (!remaining.isEmpty()) {
            Map<Integer, Integer> goal = new HashMap<>();
            for (int g = 0; g < remaining.size(); g++) {
                for (int cell : remaining.get(g)) {
                    for (int n : neighbours(cell)) {
                        if (routable(n)) {
                            goal.putIfAbsent(n, g);
                        }
                    }
                }
            }
            int[] reached = search(goal);
            if (reached == null) {
                // A plant nothing routable reaches: left out, and named.
                for (List<Integer> group : remaining) {
                    int cell = group.get(0);
                    unfed.add(new Terminal("GENERATOR", new BlockCell(base.x(cell), base.y(cell), base.z(cell))));
                }
                return;
            }
            trace(reached[0]);
            List<Integer> joined = remaining.remove(reached[1]);
            joined.forEach(this::addNet);
        }
    }

    /** The cells face-adjacent to one, inside the grid. */
    private List<Integer> neighbours(int index) {
        List<Integer> out = new ArrayList<>(6);
        int x = base.x(index);
        int y = base.y(index);
        int z = base.z(index);
        for (int[] f : FACES) {
            if (base.inGrid(x + f[0], y + f[1], z + f[2])) {
                out.add(base.index(x + f[0], y + f[1], z + f[2]));
            }
        }
        return out;
    }

    /**
     * Breadth-first from the network through routable cells until a goal cell is reached.
     *
     * @return {reached cell, its goal's value}, or null when none is reachable
     */
    private int[] search(Map<Integer, Integer> goal) {
        Arrays.fill(parent, (byte) 0);
        int[] queue = new int[1 << 16];
        int head = 0;
        int tail = 0;
        for (int w = 0; w < net.length; w++) {
            long bits = net[w];
            while (bits != 0) {
                int index = (w << 6) + Long.numberOfTrailingZeros(bits);
                bits &= bits - 1;
                parent[index] = 7;
                queue = push(queue, tail++, index);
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
                if (parent[next] != 0) {
                    continue;
                }
                if (!routable(next)) {
                    continue;
                }
                Integer hit = goal.get(next);
                if (hit != null) {
                    parent[next] = (byte) (d + 1);
                    return new int[] {next, hit};
                }
                parent[next] = (byte) (d + 1);
                queue = push(queue, tail++, next);
            }
        }
        return null;
    }

    /**
     * Grows the grid out of the network in rounds, nearest things first: each round searches outward from
     * everything laid so far, joins the next {@value #BATCH} powered things it reaches by the paths it
     * reached them along, and stops. Joining the nearest first, to the grid as it stands, is what makes
     * branches share trunks — a single search from the plants would give every load its own wire home.
     */
    private void feed(Map<String, List<Integer>> terminals) {
        Map<Integer, List<String>> byCell = new HashMap<>();
        Set<String> pending = new java.util.LinkedHashSet<>();
        for (Map.Entry<String, List<Integer>> t : terminals.entrySet()) {
            if (alreadyFed(t.getValue())) {
                count(t.getKey());
                continue;
            }
            if (t.getValue().isEmpty()) {
                unfed.add(new Terminal(t.getKey(), null));
                continue;
            }
            pending.add(t.getKey());
            for (int cell : t.getValue()) {
                byCell.computeIfAbsent(cell, c -> new ArrayList<>()).add(t.getKey());
            }
        }
        int[] queue = new int[1 << 16];
        Arrays.fill(parent, (byte) 0);
        touched = 0;
        while (!pending.isEmpty()) {
            for (int i = 0; i < touched; i++) {
                parent[visited[i]] = 0;
            }
            touched = 0;
            int head = 0;
            int tail = 0;
            for (int w = 0; w < net.length; w++) {
                long bits = net[w];
                while (bits != 0) {
                    int index = (w << 6) + Long.numberOfTrailingZeros(bits);
                    bits &= bits - 1;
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
                    List<String> waiting = byCell.get(next);
                    boolean route = routable(next);
                    boolean attach = false;
                    if (waiting != null) {
                        for (String terminal : waiting) {
                            attach |= pending.contains(terminal);
                        }
                    }
                    if (!attach && !route) {
                        continue;
                    }
                    visit(next, (byte) (d + 1));
                    if (attach) {
                        trace(next);
                        for (String terminal : waiting) {
                            if (pending.remove(terminal)) {
                                count(terminal);
                                joined++;
                            }
                        }
                    }
                    if (route) {
                        queue = push(queue, tail++, next);
                    }
                }
            }
            if (joined == 0) {
                // A whole search reached nothing still waiting: what is left cannot be fed.
                for (String terminal : pending) {
                    unfed.add(new Terminal(terminal, null));
                }
                pending.clear();
            }
        }
    }

    /** Things joined per round of {@link #feed}. */
    static final int BATCH = 48;

    private int[] visited = new int[1 << 16];
    private int touched;

    private void visit(int index, byte from) {
        parent[index] = from;
        if (touched == visited.length) {
            visited = Arrays.copyOf(visited, visited.length * 2);
        }
        visited[touched++] = index;
    }

    private boolean alreadyFed(List<Integer> cells) {
        for (int cell : cells) {
            if (inNet(cell)) {
                return true;
            }
        }
        return false;
    }

    private void count(String terminal) {
        fed.merge(terminal.substring(0, terminal.indexOf(' ')), 1, Integer::sum);
    }

    /** Walks back from a reached cell to the network, turning every cell on the way into conduit. */
    private void trace(int from) {
        int index = from;
        while (!inNet(index)) {
            addNet(index);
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
    }

    private static int[] push(int[] queue, int at, int value) {
        int[] q = queue;
        if (at >= q.length) {
            q = Arrays.copyOf(q, q.length * 2);
        }
        q[at] = value;
        return q;
    }

    /** Files every placed block under its section, once planning is done. */
    void index() {
        for (Placed p : placed.values()) {
            bySection.computeIfAbsent(HullSource.SectionKey.containing(p.x(), p.y(), p.z()),
                    k -> new ArrayList<>()).add(p);
        }
    }
}
