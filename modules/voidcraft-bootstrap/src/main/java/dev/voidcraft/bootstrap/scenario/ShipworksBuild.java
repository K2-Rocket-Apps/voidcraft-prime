package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.IntFunction;

/**
 * The shared shipwright behind ADR-0174's two original hulls, the USS Thessaly and the USS Concordance: what the
 * {@link BastionHull} does for one wedge, generalised to any closed-form shape.
 *
 * <p>A hull is a {@link Shape} (its bounds and an inside test). The build erodes it face by face into depth layers
 * (1 is the skin), lays armour by depth, decks the interior, partitions each deck into compartments off a corridor,
 * cuts stair flights between decks, and takes fittings: surface mounts found by walking in from outside along the
 * mount's own facing (so every weapon, engine, thruster and sensor faces open space), and interior equipment set on a
 * deck. Power is real conduit of the hull's own trunk class (ADR-0174 D7): {@link #ringMains} lays mains in every
 * deck's floor beside its corridor and risers between decks, and {@link #route} joins every powered fitting to that
 * grid by a cheapest path through structure (Dial's algorithm, as {@code BastionPower}), never through a walkway, a
 * fitting or a window, then stitches every fragment into one network. The stitches are single runs, so a grid is not
 * yet proof against a single cut (#844). Nothing is a fixture: production discovery authors every component from
 * these blocks.
 *
 * <p>Coordinates are relative to the assembler plate's centre: {@code +Z} the bow, {@code +X} port, {@code +Y} up
 * (ADR-0062). {@link BlockFacing#SOUTH} is the bow, {@link BlockFacing#EAST} port.
 */
final class ShipworksBuild {

    /** A closed-form hull: its inclusive bounds and an inside test. */
    interface Shape {
        BlockCell min();

        BlockCell max();

        boolean inside(int x, int y, int z);
    }

    static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    static final BlockTypeId DECK = ScenarioHulls.PLATING;
    static final BlockTypeId RIB = ScenarioHulls.STRUCTURAL_RIB;
    static final BlockTypeId LIGHT = ScenarioHulls.LIGHT_STRIP;
    static final BlockTypeId WALL_PANEL = new BlockTypeId("voidcraft", "wall_panel");
    static final BlockTypeId BULKHEAD = AtmosphereTypes.BULKHEAD_PLATING;
    static final BlockTypeId SPALL = new BlockTypeId("voidcraft", "spall_liner");
    static final BlockTypeId WINDOW = AtmosphereTypes.VIEWPORT_PANEL;
    static final BlockTypeId STEP = new BlockTypeId("minecraft", "smooth_stone");
    static final BlockTypeId SLAB = new BlockTypeId("minecraft", "smooth_stone_slab");
    static final BlockTypeId BED = new BlockTypeId("minecraft", "white_bed");
    static final BlockTypeId TABLE = new BlockTypeId("minecraft", "polished_andesite_slab");
    static final BlockTypeId PLANTER = new BlockTypeId("minecraft", "moss_block");
    static final BlockTypeId LOCKER = new BlockTypeId("minecraft", "barrel");

    /** Rise of one deck, floor to floor, and the stair flight length that climbs it in half steps. */
    static final int DECK_PITCH = 5;
    static final int FLIGHT = 2 * DECK_PITCH;

    final String name;
    final Shape shape;
    final int x0;
    final int y0;
    final int z0;
    final int nx;
    final int ny;
    final int nz;
    final byte[] depth;
    final int interiorDepth;
    final Blueprint ship = new Blueprint();
    final boolean[] keepClear;
    final Map<BlockCell, String> fitted = new LinkedHashMap<>();
    final List<BlockCell> powered = new ArrayList<>();
    final Map<BlockCell, String> rooms = new LinkedHashMap<>();
    /** Every generator, by the plant it belongs to (for the single-point-of-failure tests). */
    final Map<String, List<BlockCell>> plants = new LinkedHashMap<>();
    /** The ring-main cells {@link #ringMains} laid, as distinct from the feeders {@link #route} adds to them. */
    final java.util.Set<BlockCell> mains = new java.util.HashSet<>();
    int[] floors = new int[0];
    int deckhead;

    ShipworksBuild(String name, Shape shape, int interiorDepth) {
        this.name = Objects.requireNonNull(name, "name");
        this.shape = Objects.requireNonNull(shape, "shape");
        this.interiorDepth = interiorDepth;
        this.x0 = shape.min().x();
        this.y0 = shape.min().y();
        this.z0 = shape.min().z();
        this.nx = shape.max().x() - x0 + 1;
        this.ny = shape.max().y() - y0 + 1;
        this.nz = shape.max().z() - z0 + 1;
        this.keepClear = new boolean[nx * ny * nz];
        this.depth = erode(interiorDepth + 2);
    }

    // ------------------------------------------------------------------ frame

    boolean inGrid(int x, int y, int z) {
        return x >= x0 && x < x0 + nx && y >= y0 && y < y0 + ny && z >= z0 && z < z0 + nz;
    }

    int index(int x, int y, int z) {
        return ((x - x0) * ny + (y - y0)) * nz + (z - z0);
    }

    int depth(int x, int y, int z) {
        return inGrid(x, y, z) ? depth[index(x, y, z)] : 0;
    }

    boolean interior(int x, int y, int z) {
        return depth(x, y, z) >= interiorDepth;
    }

    private byte[] erode(int layers) {
        boolean[] cur = new boolean[nx * ny * nz];
        byte[] d = new byte[cur.length];
        for (int x = x0; x < x0 + nx; x++) {
            for (int y = y0; y < y0 + ny; y++) {
                for (int z = z0; z < z0 + nz; z++) {
                    if (shape.inside(x, y, z)) {
                        cur[index(x, y, z)] = true;
                        d[index(x, y, z)] = 1;
                    }
                }
            }
        }
        for (int k = 2; k <= layers; k++) {
            boolean[] next = new boolean[cur.length];
            for (int x = x0; x < x0 + nx; x++) {
                for (int y = y0; y < y0 + ny; y++) {
                    for (int z = z0; z < z0 + nz; z++) {
                        int i = index(x, y, z);
                        if (!cur[i]) {
                            continue;
                        }
                        boolean all = true;
                        for (int[] f : FACES) {
                            int ax = x + f[0];
                            int ay = y + f[1];
                            int az = z + f[2];
                            if (!inGrid(ax, ay, az) || !cur[index(ax, ay, az)]) {
                                all = false;
                                break;
                            }
                        }
                        if (all) {
                            next[i] = true;
                            d[i] = (byte) k;
                        }
                    }
                }
            }
            cur = next;
        }
        return d;
    }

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

    boolean clearAt(int x, int y, int z) {
        return inGrid(x, y, z) && keepClear[index(x, y, z)];
    }

    void set(int x, int y, int z, BlockTypeId type) {
        ship.set(new BlockCell(x, y, z), type);
    }

    // ------------------------------------------------------------------ shell and decks

    /**
     * Lays the hull's layers: every cell shallower than the interior takes the block {@code layer} names for its
     * depth (none for a gap).
     */
    void shell(IntFunction<BlockTypeId> layer) {
        for (int x = x0; x < x0 + nx; x++) {
            for (int y = y0; y < y0 + ny; y++) {
                for (int z = z0; z < z0 + nz; z++) {
                    int d = depth[index(x, y, z)];
                    if (d >= 1 && d < interiorDepth) {
                        BlockTypeId type = layer.apply(d);
                        if (type != null) {
                            set(x, y, z, type);
                        }
                    }
                }
            }
        }
    }

    /**
     * Decks the interior: plating at every floor and the deckhead, a lamp every sixth cell, and structural ribs in the
     * keel void below the lowest floor and the crown above the deckhead, so the hull is braced, not hollow.
     */
    void decks(int[] floors, int deckhead) {
        this.floors = floors.clone();
        this.deckhead = deckhead;
        for (int x = x0; x < x0 + nx; x++) {
            for (int z = z0; z < z0 + nz; z++) {
                for (int y = y0; y < y0 + ny; y++) {
                    if (!interior(x, y, z)) {
                        continue;
                    }
                    if (isFloor(y) || y == deckhead) {
                        boolean lamp = Math.floorMod(z, 6) == 0 && Math.floorMod(x, 6) == 3;
                        set(x, y, z, y != floors[0] && lamp ? LIGHT : DECK);
                    } else if (y < floors[0] || y > deckhead) {
                        // Columns, not planes: the keel void and the crown are braced, not filled.
                        if (Math.floorMod(x, 6) == 0 && Math.floorMod(z, 6) == 0) {
                            set(x, y, z, RIB);
                        }
                    }
                }
            }
        }
    }

    boolean isFloor(int y) {
        for (int f : floors) {
            if (f == y) {
                return true;
            }
        }
        return false;
    }

    /** The floor a standing cell is over, or {@code Integer.MIN_VALUE} outside every deck. */
    int floorUnder(int y) {
        int found = Integer.MIN_VALUE;
        for (int f : floors) {
            if (f < y && y <= f + DECK_PITCH - 1) {
                found = f;
            }
        }
        return found;
    }

    /** A cell a person can stand in on a deck: interior, above a floor, under the next. */
    boolean standing(int x, int y, int z) {
        return interior(x, y, z) && floorUnder(y) != Integer.MIN_VALUE && y < deckhead;
    }

    /**
     * Partitions every deck: a corridor wherever {@code corridor} says, walled along its sides with a door every
     * {@code pitch} cells, and transverse walls every {@code pitch} cells off it, so each deck is a row of
     * compartments either side of a walkway, each with its own door. Corridor cells are walkways.
     */
    void partition(CorridorPlan corridor, int pitch) {
        for (int floor : floors) {
            for (int x = x0; x < x0 + nx; x++) {
                for (int z = z0; z < z0 + nz; z++) {
                    if (!interior(x, floor + 1, z)) {
                        continue;
                    }
                    boolean walk = corridor.walk(x, z);
                    for (int y = floor + 1; y < floor + DECK_PITCH; y++) {
                        if (!interior(x, y, z)) {
                            continue;
                        }
                        if (walk) {
                            if (y <= floor + 3) {
                                clear(x, y, z);
                            }
                            continue;
                        }
                        boolean edge = corridor.besideWalk(x, z);
                        boolean door = edge && Math.floorMod(corridor.along(x, z), pitch) == pitch / 2
                                && y <= floor + 2;
                        boolean transverse = Math.floorMod(corridor.along(x, z), pitch) == 0;
                        if (door) {
                            clear(x, y, z);
                        } else if (edge || transverse) {
                            set(x, y, z, WALL_PANEL);
                        }
                    }
                }
            }
        }
    }

    /** Where a deck's corridor runs, and how far along it a cell is (for door and wall spacing). */
    interface CorridorPlan {
        boolean walk(int x, int z);

        boolean besideWalk(int x, int z);

        int along(int x, int z);
    }

    /** Clears a room on a deck (keeping its floor) and names it. */
    void room(String roomName, int floor, int xa, int xb, int za, int zb) {
        for (int x = Math.min(xa, xb); x <= Math.max(xa, xb); x++) {
            for (int z = Math.min(za, zb); z <= Math.max(za, zb); z++) {
                for (int y = floor + 1; y < floor + DECK_PITCH; y++) {
                    if (interior(x, y, z) && !fitted.containsKey(new BlockCell(x, y, z))) {
                        ship.clear(new BlockCell(x, y, z));
                    }
                }
            }
        }
        name(new BlockCell((xa + xb) / 2, floor + 1, (za + zb) / 2), roomName);
    }

    void name(BlockCell cell, String roomName) {
        rooms.put(cell, roomName);
        ship.name(cell, roomName);
    }

    /**
     * A stair flight up from {@code floor} to the next deck, three wide, climbing along +z from {@code zStart}: smooth
     * stone half steps (a slab, then a block), its well cut through the deck above, every cell a walkway.
     */
    boolean stairs(int x, int floor, int zStart) {
        for (int dx = 0; dx < 3; dx++) {
            for (int i = 0; i < FLIGHT; i++) {
                for (int y = floor; y <= floor + DECK_PITCH + 3; y++) {
                    if (!interior(x + dx, y, zStart + i)) {
                        return false;
                    }
                }
            }
        }
        for (int i = 0; i < FLIGHT; i++) {
            int z = zStart + i;
            int halfSteps = i + 1;
            for (int dx = 0; dx < 3; dx++) {
                int sx = x + dx;
                for (int y = floor + 1; y <= floor + DECK_PITCH + 3; y++) {
                    clear(sx, y, z);
                }
                int full = halfSteps / 2;
                for (int y = floor + 1; y <= floor + full; y++) {
                    set(sx, y, z, STEP);
                }
                if (halfSteps % 2 == 1) {
                    set(sx, floor + full + 1, z, SLAB);
                }
                if (i == FLIGHT - 1) {
                    set(sx, floor + DECK_PITCH, z, DECK);
                }
            }
        }
        return true;
    }

    /**
     * An airlock through the flank at {@code z} on {@code floor}, on the {@code side} (+1 port, -1 starboard): a
     * passage from the corridor out, a two-by-two lock between an inner and an outer pressure door, and its
     * controller. Returns the controller's cell.
     */
    BlockCell airlock(int side, int floor, int z, int fromX) {
        int outer = fromX;
        while (depth(outer + side, floor + 1, z) > 0) {
            outer += side;
        }
        int inner = outer - 3 * side;
        for (int x = Math.min(fromX, inner); x <= Math.max(fromX, inner); x++) {
            for (int y = floor + 1; y <= floor + 3; y++) {
                if (x != inner) {
                    clear(x, y, z);
                }
            }
        }
        for (int x = Math.min(inner, outer) + 1; x < Math.max(inner, outer); x++) {
            for (int dz = 0; dz <= 1; dz++) {
                for (int y = floor + 1; y <= floor + 2; y++) {
                    clear(x, y, z + dz);
                }
                set(x, floor + 3, z + dz, BULKHEAD);
                set(x, floor, z + dz, BULKHEAD);
            }
        }
        for (int y = floor + 1; y <= floor + 2; y++) {
            fit(new BlockCell(outer, y, z), AtmosphereTypes.PRESSURE_DOOR, null, "outer door", false);
            fit(new BlockCell(inner, y, z), AtmosphereTypes.PRESSURE_DOOR, null, "inner door", false);
            set(outer, y, z + 1, BULKHEAD);
            set(inner, y, z + 1, BULKHEAD);
        }
        set(outer, floor + 3, z, BULKHEAD);
        set(inner, floor + 3, z, BULKHEAD);
        BlockCell controller = new BlockCell(inner - 2 * side, floor, z);
        ship.clear(controller);
        fit(controller, AtmosphereTypes.AIRLOCK_CONTROLLER_BLOCK, null, "airlock controller", true);
        return controller;
    }

    // ------------------------------------------------------------------ fittings

    void fit(BlockCell cell, BlockTypeId type, BlockFacing facing, String what, boolean needsPower) {
        String before = fitted.putIfAbsent(cell, what);
        if (before != null) {
            throw new IllegalStateException(name + ": " + what + " at " + cell + " collides with " + before);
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

    boolean free(BlockCell cell) {
        return !fitted.containsKey(cell);
    }

    /**
     * The skin cell a mount facing {@code facing} takes at the two other coordinates given: found by walking in from
     * outside against the facing until the hull is met, so the mount faces open space. Empty when the line misses the
     * hull or the cell is taken.
     */
    java.util.Optional<BlockCell> surface(BlockFacing facing, int a, int b) {
        int dx = facing.stepX();
        int dy = facing.stepY();
        int dz = facing.stepZ();
        int x;
        int y;
        int z;
        if (dx != 0) {
            y = a;
            z = b;
            x = dx > 0 ? x0 + nx - 1 : x0;
        } else if (dy != 0) {
            x = a;
            z = b;
            y = dy > 0 ? y0 + ny - 1 : y0;
        } else {
            x = a;
            y = b;
            z = dz > 0 ? z0 + nz - 1 : z0;
        }
        while (inGrid(x, y, z)) {
            if (depth(x, y, z) == 1) {
                BlockCell cell = new BlockCell(x, y, z);
                return free(cell) ? java.util.Optional.of(cell) : java.util.Optional.empty();
            }
            x -= dx;
            y -= dy;
            z -= dz;
        }
        return java.util.Optional.empty();
    }

    /** Offsets in a square spiral out to a radius, nearest first: where a placement looks when its cell is taken. */
    static final List<int[]> SPIRAL = spiral(5);

    private static List<int[]> spiral(int radius) {
        List<int[]> out = new ArrayList<>();
        for (int ring = 0; ring <= radius; ring++) {
            for (int da = -ring; da <= ring; da++) {
                for (int db = -ring; db <= ring; db++) {
                    if (Math.max(Math.abs(da), Math.abs(db)) == ring) {
                        out.add(new int[] {da, db});
                    }
                }
            }
        }
        return List.copyOf(out);
    }

    /**
     * Places a powered mount on the skin facing out, at the given coordinates or the nearest place round them where
     * the skin is backed by structure a conduit can reach (the cell behind it at least two deep), so every mount faces
     * open space and is fed. Returns the cell, or empty when nothing within reach qualifies.
     */
    java.util.Optional<BlockCell> mountAt(BlockTypeId type, BlockFacing facing, int a, int b, String what) {
        for (int[] o : SPIRAL) {
            java.util.Optional<BlockCell> cell = surface(facing, a + o[0], b + o[1]);
            if (cell.isEmpty()) {
                continue;
            }
            BlockCell c = cell.get();
            int bx = c.x() - facing.stepX();
            int by = c.y() - facing.stepY();
            int bz = c.z() - facing.stepZ();
            if (depth(bx, by, bz) < 2 || !free(new BlockCell(bx, by, bz))) {
                continue;
            }
            fit(c, type, facing, what, true);
            return cell;
        }
        return java.util.Optional.empty();
    }

    /** {@link #mountAt}, answering whether it placed the mount. */
    boolean mount(BlockTypeId type, BlockFacing facing, int a, int b, String what) {
        return mountAt(type, facing, a, b, what).isPresent();
    }

    /**
     * Equipment on a deck: the cell just above {@code floor} at {@code (x, z)}, or the nearest such cell round it that
     * is interior, off every walkway and free, cleared of whatever partition stood there.
     */
    java.util.Optional<BlockCell> equipAt(BlockTypeId type, BlockFacing facing, int x, int floor, int z, String what) {
        for (int[] o : SPIRAL) {
            int ex = x + o[0];
            int ez = z + o[1];
            BlockCell cell = new BlockCell(ex, floor + 1, ez);
            if (!interior(ex, floor + 1, ez) || clearAt(ex, floor + 1, ez) || !free(cell)) {
                continue;
            }
            ship.clear(cell);
            fit(cell, type, facing, what, true);
            return java.util.Optional.of(cell);
        }
        return java.util.Optional.empty();
    }

    /** {@link #equipAt}, answering whether it placed the equipment. */
    boolean equip(BlockTypeId type, BlockFacing facing, int x, int floor, int z, String what) {
        return equipAt(type, facing, x, floor, z, what).isPresent();
    }

    /** A generator of a named plant, on a deck. */
    boolean generator(BlockTypeId core, String plant, int x, int floor, int z) {
        java.util.Optional<BlockCell> placed = equipAt(core, null, x, floor, z, "reactor core (" + plant + ")");
        placed.ifPresent(cell -> plants.computeIfAbsent(plant, ignored -> new ArrayList<>()).add(cell));
        return placed.isPresent();
    }

    // ------------------------------------------------------------------ power

    /** What the router did. */
    record Report(int conduits, List<BlockCell> unreached) {
    }

    /**
     * Ring mains: on every deck, the floor cells either side of the corridor become trunk, with a riser between decks
     * at every stair flight's foot and head. Where a corridor turns back inside the hull its two sides meet; where it
     * runs out through the hull they do not, so the mains alone can be fragments. {@link #route} stitches every
     * fragment into one network afterwards.
     */
    int ringMains(BlockTypeId trunk, CorridorPlan corridor, List<int[]> risers) {
        int laid = 0;
        for (int floor : floors) {
            for (int x = x0; x < x0 + nx; x++) {
                for (int z = z0; z < z0 + nz; z++) {
                    if (corridor.besideWalk(x, z) && interior(x, floor, z) && DECK.equals(at(x, floor, z))
                            && free(new BlockCell(x, floor, z))) {
                        set(x, floor, z, trunk);
                        mains.add(new BlockCell(x, floor, z));
                        laid++;
                    }
                }
            }
        }
        for (int[] riser : risers) {
            for (int y = floors[0]; y <= floors[floors.length - 1]; y++) {
                BlockCell cell = new BlockCell(riser[0], y, riser[1]);
                if (interior(riser[0], y, riser[1]) && free(cell) && !clearAt(riser[0], y, riser[1])) {
                    set(riser[0], y, riser[1], trunk);
                    mains.add(cell);
                    laid++;
                }
            }
        }
        return laid;
    }

    /**
     * Joins every powered fitting to the grid by a cheapest path, nearest the grid first. A conduit may replace deck
     * plating, ribs, wall panels, bulkheads, liner and the armour behind the skin, or open interior air no walkway
     * needs; it never replaces a fitting, a walkway, a window or the skin.
     */
    Report route(BlockTypeId trunk, Set<BlockTypeId> routable) {
        return route(trunk, routable, cell -> true, powered, false);
    }

    /** Route a physically separated grid without borrowing cells or fittings from another bus. */
    Report route(BlockTypeId trunk, Set<BlockTypeId> routable,
            java.util.function.Predicate<BlockCell> region, List<BlockCell> loads, boolean reactorIndependent) {
        int n = nx * ny * nz;
        byte[] state = new byte[n]; // 0 blocked, 1 structure, 2 air, 3 grid
        boolean[] grid = new boolean[n];
        for (int x = x0; x < x0 + nx; x++) {
            for (int y = y0; y < y0 + ny; y++) {
                for (int z = z0; z < z0 + nz; z++) {
                    int i = index(x, y, z);
                    int d = depth[i];
                    BlockCell cell = new BlockCell(x, y, z);
                    if (d < 2 || keepClear[i] || !region.test(cell) || fitted.containsKey(cell)) {
                        continue;
                    }
                    BlockTypeId type = at(x, y, z);
                    if (trunk.equals(type)) {
                        state[i] = 3;
                        grid[i] = true;
                    } else if (type == null) {
                        state[i] = d >= interiorDepth ? (byte) 2 : 0;
                    } else if (routable.contains(type)) {
                        state[i] = 1;
                    }
                }
            }
        }
        // Generators are nodes of the grid they touch: seed from every one.
        for (List<BlockCell> cores : plants.values()) {
            for (BlockCell core : cores) {
                if (!region.test(core)) {
                    continue;
                }
                for (int[] f : FACES) {
                    int x = core.x() + f[0];
                    int y = core.y() + f[1];
                    int z = core.z() + f[2];
                    if (inGrid(x, y, z) && (state[index(x, y, z)] == 1 || state[index(x, y, z)] == 2)) {
                        lay(trunk, index(x, y, z), state, grid);
                        break;
                    }
                }
            }
        }
        int conduits = 0;
        List<BlockCell> unreached = new ArrayList<>();
        int[] dist = new int[n];
        int[] prev = new int[n];
        int[] stamp = new int[n];
        int epoch = 0;
        final int ring = 4;
        @SuppressWarnings("unchecked")
        List<Integer>[] buckets = new List[ring];
        for (BlockCell target : loads) {
            if (touches(target, grid)) {
                continue;
            }
            epoch++;
            for (int b = 0; b < ring; b++) {
                buckets[b] = new ArrayList<>();
            }
            for (int[] f : FACES) {
                int x = target.x() + f[0];
                int y = target.y() + f[1];
                int z = target.z() + f[2];
                if (!inGrid(x, y, z)) {
                    continue;
                }
                int i = index(x, y, z);
                if (state[i] == 1 || state[i] == 2) {
                    int c = state[i] == 1 ? 1 : 3;
                    if (stamp[i] != epoch || dist[i] > c) {
                        stamp[i] = epoch;
                        dist[i] = c;
                        prev[i] = -1;
                        buckets[c % ring].add(i);
                    }
                }
            }
            int found = -1;
            int current = 0;
            int empty = 0;
            while (found < 0 && empty < ring) {
                List<Integer> bucket = buckets[current % ring];
                if (bucket.isEmpty()) {
                    empty++;
                    current++;
                    continue;
                }
                empty = 0;
                buckets[current % ring] = new ArrayList<>();
                for (int i : bucket) {
                    if (dist[i] != current || stamp[i] != epoch) {
                        continue;
                    }
                    if (adjacentGrid(i, grid)) {
                        found = i;
                        break;
                    }
                    int x = i / (ny * nz) + x0;
                    int y = (i / nz) % ny + y0;
                    int z = i % nz + z0;
                    for (int[] f : FACES) {
                        int ax = x + f[0];
                        int ay = y + f[1];
                        int az = z + f[2];
                        if (!inGrid(ax, ay, az)) {
                            continue;
                        }
                        int j = index(ax, ay, az);
                        if (state[j] != 1 && state[j] != 2) {
                            continue;
                        }
                        int nd = current + (state[j] == 1 ? 1 : 3);
                        if (stamp[j] != epoch || nd < dist[j]) {
                            stamp[j] = epoch;
                            dist[j] = nd;
                            prev[j] = i;
                            buckets[nd % ring].add(j);
                        }
                    }
                }
                if (found < 0) {
                    current++;
                }
            }
            if (found < 0) {
                unreached.add(target);
                continue;
            }
            for (int i = found; i >= 0; i = prev[i]) {
                conduits += lay(trunk, i, state, grid);
            }
        }
        conduits += stitch(trunk, state, grid, region, loads, reactorIndependent);
        return new Report(conduits, List.copyOf(unreached));
    }

    /**
     * Joins the grid into one network as the power engine sees it: face-adjacent trunk cells, reactor cores and
     * storage banks are one network, and a load is fed by the network of a node beside it. The ring mains and the
     * routed feeders can leave fragments (a plant's seed conduit, a deck's main where its corridor runs out through
     * the hull), so a load beside a fragment with no plant on it would be shed. One Prim-style pass grows outward from
     * the fragment holding the most cores through the same routable cells {@link #route} uses, and every time it
     * reaches another fragment lays the cheapest path to it and adopts it: linear in the hull, one search in all.
     *
     * @return conduit cells laid
     */
    private int stitch(BlockTypeId trunk, byte[] state, boolean[] grid,
            java.util.function.Predicate<BlockCell> region, List<BlockCell> targets, boolean reactorIndependent) {
        int n = nx * ny * nz;
        boolean[] node = grid.clone();
        // Every trunk block is a node, including one the router never saw (a main laid in a cell kept clear later).
        for (int x = x0; x < x0 + nx; x++) {
            for (int y = y0; y < y0 + ny; y++) {
                for (int z = z0; z < z0 + nz; z++) {
                    if (trunk.equals(at(x, y, z)) && region.test(new BlockCell(x, y, z))) {
                        node[index(x, y, z)] = true;
                    }
                }
            }
        }
        java.util.Set<Integer> cores = new java.util.HashSet<>();
        for (List<BlockCell> plant : plants.values()) {
            for (BlockCell core : plant) {
                if (inGrid(core.x(), core.y(), core.z()) && region.test(core)) {
                    // On a redundant ship, a failed generator must not sever its own bus.
                    // Stitch the trunk and storage network without using reactor cells as bridges.
                    if (!reactorIndependent) {
                        node[index(core.x(), core.y(), core.z())] = true;
                    }
                    cores.add(index(core.x(), core.y(), core.z()));
                }
            }
        }
        for (Map.Entry<BlockCell, String> fitting : fitted.entrySet()) {
            BlockCell c = fitting.getKey();
            if (fitting.getValue().startsWith("storage") && inGrid(c.x(), c.y(), c.z()) && region.test(c)) {
                node[index(c.x(), c.y(), c.z())] = true;
            }
        }
        // Label the fragments.
        int[] label = new int[n];
        java.util.Arrays.fill(label, -1);
        List<List<Integer>> members = new ArrayList<>();
        java.util.ArrayDeque<Integer> queue = new java.util.ArrayDeque<>();
        for (int i = 0; i < n; i++) {
            if (!node[i] || label[i] >= 0) {
                continue;
            }
            int id = members.size();
            List<Integer> cells = new ArrayList<>();
            label[i] = id;
            queue.add(i);
            while (!queue.isEmpty()) {
                int c = queue.poll();
                cells.add(c);
                forEachFace(c, j -> {
                    if (node[j] && label[j] < 0) {
                        label[j] = id;
                        queue.add(j);
                    }
                });
            }
            members.add(cells);
        }
        if (members.size() <= 1) {
            return 0;
        }
        int main = 0;
        int best = -1;
        for (int id = 0; id < members.size(); id++) {
            int held = 0;
            for (int c : members.get(id)) {
                if (cores.contains(c)) {
                    held++;
                }
            }
            int score = held * 1_000_000 + members.get(id).size();
            if (score > best) {
                best = score;
                main = id;
            }
        }
        boolean[] joined = new boolean[members.size()];
        joined[main] = true;
        int remaining = members.size() - 1;
        int[] dist = new int[n];
        int[] prev = new int[n];
        java.util.Arrays.fill(dist, Integer.MAX_VALUE);
        final int ring = 4;
        @SuppressWarnings("unchecked")
        List<Integer>[] buckets = new List[ring];
        for (int b = 0; b < ring; b++) {
            buckets[b] = new ArrayList<>();
        }
        int[] current = {0};
        java.util.function.IntConsumer seed = c -> forEachFace(c, j -> {
            if ((state[j] == 1 || state[j] == 2) && !node[j]) {
                int nd = current[0] + (state[j] == 1 ? 1 : 3);
                if (nd < dist[j]) {
                    dist[j] = nd;
                    prev[j] = -1;
                    buckets[nd % ring].add(j);
                }
            }
        });
        members.get(main).forEach(seed::accept);
        int laid = 0;
        int empty = 0;
        while (remaining > 0 && empty < ring) {
            List<Integer> bucket = buckets[current[0] % ring];
            if (bucket.isEmpty()) {
                empty++;
                current[0]++;
                continue;
            }
            empty = 0;
            buckets[current[0] % ring] = new ArrayList<>();
            for (int i : bucket) {
                if (dist[i] != current[0] || node[i]) {
                    continue;
                }
                int[] reached = {-1};
                forEachFace(i, j -> {
                    if (reached[0] < 0 && node[j] && !joined[label[j]]) {
                        reached[0] = label[j];
                    }
                });
                if (reached[0] >= 0) {
                    // Lay the path back to the grown network, then adopt the fragment it reached.
                    for (int c = i; c >= 0; c = prev[c]) {
                        laid += lay(trunk, c, state, grid);
                        node[c] = true;
                        label[c] = main;
                        seed.accept(c);
                    }
                    joined[reached[0]] = true;
                    remaining--;
                    for (int c : members.get(reached[0])) {
                        label[c] = main;
                        seed.accept(c);
                    }
                    if (remaining == 0) {
                        break;
                    }
                    continue;
                }
                forEachFace(i, j -> {
                    if ((state[j] == 1 || state[j] == 2) && !node[j]) {
                        int nd = current[0] + (state[j] == 1 ? 1 : 3);
                        if (nd < dist[j]) {
                            dist[j] = nd;
                            prev[j] = i;
                            buckets[nd % ring].add(j);
                        }
                    }
                });
            }
            current[0]++;
        }
        // A fragment no routable cell reaches (a main boxed in by stairs and kept-clear space) and that feeds nothing
        // is plating, not a network: it goes back to deck. One that holds a core or storage, or touches a fitting,
        // stays, so the network test still names it.
        java.util.Set<Integer> loads = new java.util.HashSet<>();
        for (BlockCell fitting : targets) {
            if (inGrid(fitting.x(), fitting.y(), fitting.z())) {
                loads.add(index(fitting.x(), fitting.y(), fitting.z()));
            }
        }
        java.util.Set<Integer> floorYs = new java.util.HashSet<>();
        for (int floor : floors) {
            floorYs.add(floor);
        }
        for (int id = 0; id < members.size(); id++) {
            if (joined[id]) {
                continue;
            }
            boolean feeds = false;
            for (int c : members.get(id)) {
                boolean[] touching = {cores.contains(c) || !trunk.equals(at(c / (ny * nz) + x0, (c / nz) % ny + y0,
                        c % nz + z0))};
                forEachFace(c, j -> touching[0] |= loads.contains(j));
                feeds |= touching[0];
            }
            if (feeds) {
                continue;
            }
            for (int c : members.get(id)) {
                int x = c / (ny * nz) + x0;
                int y = (c / nz) % ny + y0;
                int z = c % nz + z0;
                BlockCell cell = new BlockCell(x, y, z);
                mains.remove(cell);
                if (floorYs.contains(y)) {
                    set(x, y, z, DECK);
                } else {
                    ship.clear(cell);
                }
                grid[c] = false;
                state[c] = 1;
                laid--;
            }
        }
        return laid;
    }

    private void forEachFace(int i, java.util.function.IntConsumer action) {
        int x = i / (ny * nz) + x0;
        int y = (i / nz) % ny + y0;
        int z = i % nz + z0;
        for (int[] f : FACES) {
            int ax = x + f[0];
            int ay = y + f[1];
            int az = z + f[2];
            if (inGrid(ax, ay, az)) {
                action.accept(index(ax, ay, az));
            }
        }
    }

    private int lay(BlockTypeId trunk, int i, byte[] state, boolean[] grid) {
        if (state[i] == 3) {
            return 0;
        }
        int x = i / (ny * nz) + x0;
        int y = (i / nz) % ny + y0;
        int z = i % nz + z0;
        set(x, y, z, trunk);
        state[i] = 3;
        grid[i] = true;
        return 1;
    }

    private boolean touches(BlockCell target, boolean[] grid) {
        for (int[] f : FACES) {
            int x = target.x() + f[0];
            int y = target.y() + f[1];
            int z = target.z() + f[2];
            if (inGrid(x, y, z) && grid[index(x, y, z)]) {
                return true;
            }
        }
        return false;
    }

    private boolean adjacentGrid(int i, boolean[] grid) {
        int x = i / (ny * nz) + x0;
        int y = (i / nz) % ny + y0;
        int z = i % nz + z0;
        for (int[] f : FACES) {
            int ax = x + f[0];
            int ay = y + f[1];
            int az = z + f[2];
            if (inGrid(ax, ay, az) && grid[index(ax, ay, az)]) {
                return true;
            }
        }
        return false;
    }

    /** Swaps plain deck or wall cells for lamps after routing, so no path changes. */
    void relight(int x, int y, int z) {
        BlockTypeId here = at(x, y, z);
        if (DECK.equals(here) || WALL_PANEL.equals(here)) {
            set(x, y, z, LIGHT);
        }
    }

    /** Counts every placed block of a type. */
    long count(BlockTypeId type) {
        return ship.blocks().values().stream().filter(p -> p.type().equals(type)).count();
    }
}
