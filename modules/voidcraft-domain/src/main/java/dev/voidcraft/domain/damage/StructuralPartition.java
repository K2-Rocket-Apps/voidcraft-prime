package dev.voidcraft.domain.damage;

import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.damage.SplitObservation;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Bounded 6-connected observation around planned removals. Never mints a ship identity.
 */
public final class StructuralPartition {

    private static final int[][] DIRS = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
    };

    private StructuralPartition() {
    }

    /**
     * Observe connectivity of remnants adjacent to {@code removed}.
     *
     * @param hull occupancy
     * @param removed cells the plan will empty
     * @param visitBudget visit ceiling, at least one
     * @return the observation, or a hull fault if a seed sample is not resident
     */
    public static DamageResult<SplitObservation> observe(
            DamageHull hull, Collection<BlockCell> removed, int visitBudget) {
        Objects.requireNonNull(hull, "hull");
        Objects.requireNonNull(removed, "removed");
        if (visitBudget < 1) {
            throw new IllegalArgumentException("visitBudget must be >= 1");
        }
        Set<BlockCell> cut = Set.copyOf(removed);
        LinkedHashSet<BlockCell> seeds = new LinkedHashSet<>();
        for (BlockCell cell : cut) {
            for (int[] dir : DIRS) {
                BlockCell neighbor = cell.offset(dir[0], dir[1], dir[2]);
                if (cut.contains(neighbor)) {
                    continue;
                }
                DamageResult<Boolean> occupied = hull.occupied(neighbor);
                if (!occupied.isAvailable()) {
                    return occupied.map(ignored -> new SplitObservation(
                            PartitionVerdict.INCONCLUSIVE, 0, visitBudget));
                }
                if (Boolean.TRUE.equals(occupied.orElseThrow())) {
                    seeds.add(neighbor);
                }
            }
        }
        if (seeds.size() < 2) {
            return DamageResult.of(new SplitObservation(PartitionVerdict.CONNECTED, seeds.size(), visitBudget));
        }
        BlockCell start = seeds.iterator().next();
        Set<BlockCell> visited = new LinkedHashSet<>();
        Deque<BlockCell> queue = new ArrayDeque<>();
        queue.add(start);
        visited.add(start);
        while (!queue.isEmpty() && visited.size() < visitBudget) {
            BlockCell current = queue.removeFirst();
            for (int[] dir : DIRS) {
                BlockCell neighbor = current.offset(dir[0], dir[1], dir[2]);
                if (cut.contains(neighbor) || visited.contains(neighbor)) {
                    continue;
                }
                DamageResult<Boolean> occupied = hull.occupied(neighbor);
                if (!occupied.isAvailable()) {
                    return DamageResult.of(
                            new SplitObservation(PartitionVerdict.INCONCLUSIVE, visited.size(), visitBudget));
                }
                if (!Boolean.TRUE.equals(occupied.orElseThrow())) {
                    continue;
                }
                visited.add(neighbor);
                queue.add(neighbor);
                if (visited.size() >= visitBudget) {
                    break;
                }
            }
        }
        boolean allSeedsReached = visited.containsAll(seeds);
        if (allSeedsReached) {
            return DamageResult.of(
                    new SplitObservation(PartitionVerdict.CONNECTED, visited.size(), visitBudget));
        }
        if (visited.size() >= visitBudget && !queue.isEmpty()) {
            return DamageResult.of(
                    new SplitObservation(PartitionVerdict.INCONCLUSIVE, visited.size(), visitBudget));
        }
        if (visited.size() >= visitBudget) {
            return DamageResult.of(
                    new SplitObservation(PartitionVerdict.INCONCLUSIVE, visited.size(), visitBudget));
        }
        return DamageResult.of(
                new SplitObservation(PartitionVerdict.DISCONNECTED, visited.size(), visitBudget));
    }
}
