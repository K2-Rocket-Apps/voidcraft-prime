package dev.voidcraft.domain.damage;

import dev.voidcraft.domain.hullfield.HullFieldTypes;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.damage.SplitObservation;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Bounded 6-connected observation around planned removals. Never mints a ship identity.
 *
 * <p>The walk is <em>multi-source</em>: every occupied neighbour of the cut is a seed, and all
 * seeds advance together, one cell each per round, sharing the visit budget. A single-source walk
 * would have made the verdict depend on which seed happened to be first — start in a small severed
 * fragment and it exhausts and reports {@code DISCONNECTED}; start in the enormous other half and
 * the budget runs out and it reports {@code INCONCLUSIVE}, for the same geometry. Fair round-robin
 * removes that dependency: the answer is a function of the cut and the hull, not of iteration
 * order, and a small severed fragment is found however large the rest of the ship is.
 *
 * <p>The three outcomes are:
 *
 * <ul>
 *   <li>{@code CONNECTED} — every seed's region met another's, so the cut severed nothing.
 *   <li>{@code DISCONNECTED} — one seed's region was fully explored without meeting the others.
 *       That is conclusive: a closed component that does not contain the other seeds.
 *   <li>{@code INCONCLUSIVE} — the visit budget ran out first, or a neighbour was not resident.
 *       Nothing is claimed. This is the safe deferral, not a failure.
 * </ul>
 *
 * <p>A neighbour the server cannot see — an unloaded chunk — makes the observation
 * {@code INCONCLUSIVE} in the seed sweep and in the walk alike. It does not defer the interaction:
 * connectivity is an observation about a plan whose occupancy sampling already succeeded, and "I
 * could not tell" is exactly what that verdict means. The whole-interaction deferral in ADR-0020 D4
 * applies to the occupancy samples that build the mutation list, not to this read-only sweep.
 */
public final class StructuralPartition {

    private static final int[][] DIRS = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
    };

    static BlockCell neighbour(BlockCell cell, int face) {
        int[] dir = DIRS[face];
        return cell.offset(dir[0], dir[1], dir[2]);
    }

    private StructuralPartition() {
    }

    /** The ship API reports all placed blocks. An emergency seal cannot carry a structural load. */
    static boolean carriesLoad(BlockSample sample) {
        return sample.solid() && !sample.type().equals(HullFieldTypes.BREACH_FIELD_BLOCK);
    }

    /**
     * Observe connectivity of remnants adjacent to {@code removed}.
     *
     * @param occupancy the tick-local occupancy view the resolve used
     * @param removed cells the plan will empty
     * @param visitBudget visit ceiling, at least one
     * @return the observation; never a fault
     */
    public static DamageResult<SplitObservation> observe(
            CellOccupancy occupancy, Collection<BlockCell> removed, int visitBudget) {
        Objects.requireNonNull(occupancy, "occupancy");
        Objects.requireNonNull(removed, "removed");
        if (visitBudget < 1) {
            throw new IllegalArgumentException("visitBudget must be >= 1");
        }
        Set<BlockCell> cut = new LinkedHashSet<>(removed);
        LinkedHashSet<BlockCell> seeds = new LinkedHashSet<>();
        // The seed sweep spends the same budget the walk does. A large cut has 6*|cut| candidate
        // neighbours, so leaving the sweep unbounded would let the observation cost far more than
        // the configured ceiling however small that ceiling was set.
        int sampled = 0;
        for (BlockCell cell : cut) {
            for (int[] dir : DIRS) {
                BlockCell neighbor = cell.offset(dir[0], dir[1], dir[2]);
                if (cut.contains(neighbor) || seeds.contains(neighbor)) {
                    continue;
                }
                if (sampled >= visitBudget) {
                    return DamageResult.of(new SplitObservation(
                            PartitionVerdict.INCONCLUSIVE, Math.min(sampled, visitBudget), visitBudget));
                }
                DamageResult<Boolean> occupied = occupancy.occupied(neighbor);
                sampled++;
                if (!occupied.isAvailable()) {
                    return DamageResult.of(new SplitObservation(
                            PartitionVerdict.INCONCLUSIVE, Math.min(sampled, visitBudget), visitBudget));
                }
                if (Boolean.TRUE.equals(occupied.orElseThrow())) {
                    seeds.add(neighbor);
                }
            }
        }
        if (seeds.size() < 2) {
            // Nothing can be separated from anything: the cut had at most one occupied side.
            return DamageResult.of(new SplitObservation(
                    PartitionVerdict.CONNECTED, Math.min(seeds.size(), visitBudget), visitBudget));
        }
        return DamageResult.of(walk(occupancy, cut, List.copyOf(seeds), visitBudget));
    }

    private static SplitObservation walk(
            CellOccupancy occupancy, Set<BlockCell> cut, List<BlockCell> seeds, int visitBudget) {
        int sources = seeds.size();
        if (sources > visitBudget) {
            // The seeds alone do not fit the budget, so no walk can be afforded at all.
            return new SplitObservation(PartitionVerdict.INCONCLUSIVE, visitBudget, visitBudget);
        }
        List<Deque<BlockCell>> frontiers = new ArrayList<>(sources);
        // owner[cell] is the index of the root whose region reached it; roots are then merged as
        // regions meet, so "have all seeds met" is a single root-count question.
        java.util.Map<BlockCell, Integer> owner = new java.util.HashMap<>();
        int[] parent = new int[sources];
        for (int i = 0; i < sources; i++) {
            parent[i] = i;
            Deque<BlockCell> queue = new ArrayDeque<>();
            BlockCell seed = seeds.get(i);
            Integer existing = owner.putIfAbsent(seed, i);
            if (existing != null) {
                union(parent, existing, i);
            } else {
                queue.add(seed);
            }
            frontiers.add(queue);
        }
        int visited = owner.size();
        if (roots(parent) == 1) {
            return new SplitObservation(PartitionVerdict.CONNECTED, visited, visitBudget);
        }
        boolean truncated = false;
        boolean progress = true;
        while (progress && !truncated) {
            progress = false;
            for (int source = 0; source < sources; source++) {
                Deque<BlockCell> frontier = frontiers.get(source);
                if (frontier.isEmpty()) {
                    continue;
                }
                progress = true;
                BlockCell current = frontier.removeFirst();
                for (int[] dir : DIRS) {
                    BlockCell neighbor = current.offset(dir[0], dir[1], dir[2]);
                    if (cut.contains(neighbor)) {
                        continue;
                    }
                    Integer reachedBy = owner.get(neighbor);
                    if (reachedBy != null) {
                        union(parent, reachedBy, source);
                        continue;
                    }
                    DamageResult<Boolean> occupied = occupancy.occupied(neighbor);
                    if (!occupied.isAvailable()) {
                        return new SplitObservation(
                                PartitionVerdict.INCONCLUSIVE, visited, visitBudget);
                    }
                    if (!Boolean.TRUE.equals(occupied.orElseThrow())) {
                        continue;
                    }
                    if (visited >= visitBudget) {
                        truncated = true;
                        break;
                    }
                    owner.put(neighbor, source);
                    visited++;
                    frontier.addLast(neighbor);
                }
                if (roots(parent) == 1) {
                    return new SplitObservation(PartitionVerdict.CONNECTED, visited, visitBudget);
                }
                if (truncated) {
                    break;
                }
                if (componentExhausted(parent, frontiers, source)
                        && !mergedWithAll(parent, source)) {
                    // The whole merged component this source belongs to is closed, and it does not
                    // contain the other seeds. Conclusive, however large the rest of the ship is
                    // and whichever seed came first. Checking only this source's own frontier
                    // would be wrong: it can empty because a source it has already merged with
                    // owns the neighbours, while that source's frontier is still open.
                    return new SplitObservation(
                            PartitionVerdict.DISCONNECTED, visited, visitBudget);
                }
            }
        }
        if (roots(parent) == 1) {
            return new SplitObservation(PartitionVerdict.CONNECTED, visited, visitBudget);
        }
        if (truncated) {
            return new SplitObservation(PartitionVerdict.INCONCLUSIVE, visited, visitBudget);
        }
        // Every frontier emptied without merging: the regions really are separate.
        return new SplitObservation(PartitionVerdict.DISCONNECTED, visited, visitBudget);
    }

    /** Whether every source merged into {@code source}'s component has an empty frontier. */
    private static boolean componentExhausted(
            int[] parent, List<Deque<BlockCell>> frontiers, int source) {
        int root = find(parent, source);
        for (int i = 0; i < parent.length; i++) {
            if (find(parent, i) == root && !frontiers.get(i).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private static boolean mergedWithAll(int[] parent, int source) {
        int root = find(parent, source);
        for (int i = 0; i < parent.length; i++) {
            if (find(parent, i) != root) {
                return false;
            }
        }
        return true;
    }

    private static int roots(int[] parent) {
        int count = 0;
        for (int i = 0; i < parent.length; i++) {
            if (find(parent, i) == i) {
                count++;
            }
        }
        return count;
    }

    private static int find(int[] parent, int node) {
        int root = node;
        while (parent[root] != root) {
            root = parent[root];
        }
        int walk = node;
        while (parent[walk] != root) {
            int next = parent[walk];
            parent[walk] = root;
            walk = next;
        }
        return root;
    }

    private static void union(int[] parent, int left, int right) {
        int a = find(parent, left);
        int b = find(parent, right);
        if (a == b) {
            return;
        }
        if (a < b) {
            parent[b] = a;
        } else {
            parent[a] = b;
        }
    }
}
