package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;
import java.util.Set;

/**
 * The USS Bastion's power grid: real {@code power_conduit}, routed once at blueprint time (plan R4.3).
 *
 * <p>ADR-0016 attaches a load to a network by face adjacency, so a thing is powered exactly when a conduit or a
 * generator touches one of its faces. This router grows one ship-wide tree outward from her reactor citadels: for
 * every powered fitting, nearest the reactors first, a cheapest path (Dial's algorithm) from a free face of the fitting
 * to the existing grid. A conduit may only replace structure behind her skin (plate, belt, liner), deck plating,
 * bulkheads and ribs, or take open air that no walkway needs; air costs more than structure so the grid runs in the
 * armour and decks wherever it can. Her outer skin it takes only as a last resort (it costs most), and it never
 * replaces a fitting, a window or a
 * walkway cell.
 *
 * <p>One network, not the plan's four buses: four isolated buses need a guarantee that no bus lays conduit beside a
 * thing another bus feeds (the Cosco's router enforces that), and nothing in the Bastion's mechanics rewards the split
 * — {@link dev.voidcraft.model.power.OverloadMath} rates a network by its own conduit and breaker count, so one network
 * carries the sum of what four would. Plan §19 records the change.
 */
final class BastionPower {

    /** What a conduit may replace. */
    static final Set<BlockTypeId> ROUTABLE = Set.of(BastionHull.CAPITAL_PLATE, BastionHull.BELT, BastionHull.SPALL,
            BastionHull.REACTIVE, BastionHull.CAPITAL_ARMOR, BastionHull.DECK, BastionHull.RIB, BastionHull.BULKHEAD,
            BastionHull.WALL_PANEL, BastionHull.LIGHT);
    static final int STRUCTURE_COST = 1;
    static final int AIR_COST = 3;
    /** Her outer skin, taken only where nothing else reaches (a stern-edge mount, a tube backed by its magazine). */
    static final int SKIN_COST = 8;
    static final int RING = SKIN_COST + 1;
    static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    /**
     * What the router did.
     *
     * @param conduits conduit blocks placed
     * @param unreached powered fittings no path reached; empty when her grid is whole
     */
    record Report(int conduits, List<BlockCell> unreached) {
    }

    private BastionPower() {
    }

    static BlockCell protectedBattery(BlockCell breaker) {
        return breaker.offset(0, -1, 0);
    }

    static Report route(BastionHull.Build build) {
        int n = BastionHull.NX * BastionHull.NY * BastionHull.NZ;
        byte[] state = new byte[n]; // 0 blocked, 1 structure, 2 air, 3 grid, 4 skin
        for (int x = BastionHull.X_MIN; x <= BastionHull.X_MAX; x++) {
            for (int y = BastionHull.Y_MIN; y <= BastionHull.Y_MAX; y++) {
                for (int z = BastionHull.Z_MIN; z <= BastionHull.Z_MAX; z++) {
                    int i = BastionHull.index(x, y, z);
                    int d = BastionHull.depth(x, y, z);
                    if (d < 1 || build.keepClear[i]) {
                        continue;
                    }
                    BlockCell cell = new BlockCell(x, y, z);
                    if (build.fitted.containsKey(cell)) {
                        continue;
                    }
                    BlockTypeId type = build.at(x, y, z);
                    if (type == null) {
                        state[i] = d >= BastionHull.INTERIOR_DEPTH ? (byte) 2 : 0;
                    } else if (d == 1) {
                        state[i] = type.equals(BastionHull.ABLATIVE) ? (byte) 4 : 0;
                    } else if (ROUTABLE.contains(type)) {
                        state[i] = 1;
                    }
                }
            }
        }
        // The protected side of a breaker consists of its battery alone. Keep the normal router from building
        // against any other face of the battery, so the closed breaker remains the only electrical path.
        Set<BlockCell> switched = new HashSet<>();
        for (BlockCell breaker : BastionHull.BREAKERS) {
            BlockCell battery = protectedBattery(breaker);
            switched.add(battery);
            for (int[] face : FACES) {
                BlockCell beside = battery.offset(face[0], face[1], face[2]);
                if (BastionHull.inGrid(beside.x(), beside.y(), beside.z())) {
                    state[BastionHull.index(beside.x(), beside.y(), beside.z())] = 0;
                }
            }
        }
        // Grid seeds: every generator is a node of the network it touches; start at the first reactor's floor.
        List<BlockCell> targets = new ArrayList<>(build.powered);
        targets.removeAll(switched);
        BlockCell centre = new BlockCell(0, 7, -72);
        targets.sort((a, b) -> Integer.compare(dist2(a, centre), dist2(b, centre)));
        boolean[] gridCell = new boolean[n];
        int conduits = 0;
        List<BlockCell> unreached = new ArrayList<>();
        int[] dist = new int[n];
        int[] prev = new int[n];
        int[] stamp = new int[n];
        int epoch = 0;
        boolean seeded = false;
        @SuppressWarnings("unchecked")
        List<Integer>[] buckets = new List[RING];
        for (BlockCell target : targets) {
            if (touchesGrid(target, gridCell, build)) {
                continue;
            }
            if (!seeded) {
                int seed = firstFace(target, state);
                if (seed < 0) {
                    unreached.add(target);
                    continue;
                }
                conduits += lay(build, seed, state, gridCell);
                seeded = true;
                continue;
            }
            epoch++;
            // Dial's algorithm with a ring of buckets.
            for (int b = 0; b < RING; b++) {
                buckets[b] = new ArrayList<>();
            }
            int found = -1;
            for (int[] f : FACES) {
                int x = target.x() + f[0];
                int y = target.y() + f[1];
                int z = target.z() + f[2];
                if (!BastionHull.inGrid(x, y, z)) {
                    continue;
                }
                int i = BastionHull.index(x, y, z);
                if (routable(state[i])) {
                    int c = cost(state[i]);
                    if (stamp[i] != epoch || dist[i] > c) {
                        stamp[i] = epoch;
                        dist[i] = c;
                        prev[i] = -1;
                        buckets[c % RING].add(i);
                    }
                }
            }
            int current = 0;
            int empty = 0;
            while (found < 0 && empty < RING) {
                List<Integer> bucket = buckets[current % RING];
                if (bucket.isEmpty()) {
                    empty++;
                    current++;
                    continue;
                }
                empty = 0;
                List<Integer> work = bucket;
                buckets[current % RING] = new ArrayList<>();
                for (int i : work) {
                    if (dist[i] != current || stamp[i] != epoch) {
                        continue;
                    }
                    if (adjacentGrid(i, gridCell)) {
                        found = i;
                        break;
                    }
                    int x = i / (BastionHull.NY * BastionHull.NZ) + BastionHull.X_MIN;
                    int y = (i / BastionHull.NZ) % BastionHull.NY + BastionHull.Y_MIN;
                    int z = i % BastionHull.NZ + BastionHull.Z_MIN;
                    for (int[] f : FACES) {
                        int nx = x + f[0];
                        int ny = y + f[1];
                        int nz = z + f[2];
                        if (!BastionHull.inGrid(nx, ny, nz)) {
                            continue;
                        }
                        int j = BastionHull.index(nx, ny, nz);
                        if (!routable(state[j])) {
                            continue;
                        }
                        int nd = current + cost(state[j]);
                        if (stamp[j] != epoch || nd < dist[j]) {
                            stamp[j] = epoch;
                            dist[j] = nd;
                            prev[j] = i;
                            buckets[nd % RING].add(j);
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
                conduits += lay(build, i, state, gridCell);
            }
        }
        return new Report(conduits, List.copyOf(unreached));
    }

    private static int lay(BastionHull.Build build, int i, byte[] state, boolean[] gridCell) {
        if (state[i] == 3) {
            return 0;
        }
        int x = i / (BastionHull.NY * BastionHull.NZ) + BastionHull.X_MIN;
        int y = (i / BastionHull.NZ) % BastionHull.NY + BastionHull.Y_MIN;
        int z = i % BastionHull.NZ + BastionHull.Z_MIN;
        build.ship.set(new BlockCell(x, y, z), PowerTypes.CONDUIT_BLOCK);
        state[i] = 3;
        gridCell[i] = true;
        return 1;
    }

    private static int firstFace(BlockCell target, byte[] state) {
        for (int[] f : FACES) {
            int x = target.x() + f[0];
            int y = target.y() + f[1];
            int z = target.z() + f[2];
            if (BastionHull.inGrid(x, y, z)) {
                int i = BastionHull.index(x, y, z);
                if (routable(state[i])) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static boolean routable(byte state) {
        return state == 1 || state == 2 || state == 4;
    }

    private static int cost(byte state) {
        return state == 1 ? STRUCTURE_COST : state == 2 ? AIR_COST : SKIN_COST;
    }

    private static boolean touchesGrid(BlockCell target, boolean[] gridCell, BastionHull.Build build) {
        for (int[] f : FACES) {
            int x = target.x() + f[0];
            int y = target.y() + f[1];
            int z = target.z() + f[2];
            if (BastionHull.inGrid(x, y, z) && gridCell[BastionHull.index(x, y, z)]) {
                return true;
            }
        }
        return false;
    }

    private static boolean adjacentGrid(int i, boolean[] gridCell) {
        int x = i / (BastionHull.NY * BastionHull.NZ) + BastionHull.X_MIN;
        int y = (i / BastionHull.NZ) % BastionHull.NY + BastionHull.Y_MIN;
        int z = i % BastionHull.NZ + BastionHull.Z_MIN;
        for (int[] f : FACES) {
            int nx = x + f[0];
            int ny = y + f[1];
            int nz = z + f[2];
            if (BastionHull.inGrid(nx, ny, nz) && gridCell[BastionHull.index(nx, ny, nz)]) {
                return true;
            }
        }
        return false;
    }

    private static int dist2(BlockCell a, BlockCell b) {
        int dx = a.x() - b.x();
        int dy = a.y() - b.y();
        int dz = a.z() - b.z();
        return dx * dx + dy * dy + dz * dz;
    }
}
