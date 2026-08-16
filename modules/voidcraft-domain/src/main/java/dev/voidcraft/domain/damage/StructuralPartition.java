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
     * <p>A neighbour the server cannot see — an unloaded chunk — makes the observation
     * {@link PartitionVerdict#INCONCLUSIVE}, in the seed sweep and in the walk alike. It does not
     * defer the interaction: connectivity is an observation about a plan whose occupancy sampling
     * already succeeded, and "I could not tell" is exactly what {@code INCONCLUSIVE} means. The
     * whole-interaction deferral in ADR-0019 D4 applies to the occupancy samples that build the
     * mutation list, not to this read-only sweep around it.
     *
     * @param occupancy the tick-local occupancy view the resolve used
     * @param removed cells the plan will empty; iteration order must be deterministic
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
        // Set.copyOf returns a SALT-randomised immutable set whose iteration order changes between
        // JVM runs. Seeding the walk from that order made the verdict non-deterministic on
        // asymmetric hulls, which Issue #23 forbids outright. The caller's order is preserved.
        Set<BlockCell> cut = new LinkedHashSet<>(removed);
        LinkedHashSet<BlockCell> seeds = new LinkedHashSet<>();
        for (BlockCell cell : cut) {
            for (int[] dir : DIRS) {
                BlockCell neighbor = cell.offset(dir[0], dir[1], dir[2]);
                if (cut.contains(neighbor)) {
                    continue;
                }
                DamageResult<Boolean> occupied = occupancy.occupied(neighbor);
                if (!occupied.isAvailable()) {
                    return DamageResult.of(
                            new SplitObservation(PartitionVerdict.INCONCLUSIVE, seeds.size(), visitBudget));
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
        Set<BlockCell> unreached = new LinkedHashSet<>(seeds);
        Deque<BlockCell> queue = new ArrayDeque<>();
        queue.add(start);
        visited.add(start);
        unreached.remove(start);
        boolean truncated = false;
        // The walk stops the moment every seed has been reached. Proving "still connected" then
        // costs the distance between the seeds rather than the size of the whole component, which
        // is what keeps the common case off the visit budget.
        while (!queue.isEmpty() && !unreached.isEmpty() && !truncated) {
            BlockCell current = queue.removeFirst();
            for (int[] dir : DIRS) {
                if (unreached.isEmpty()) {
                    break;
                }
                BlockCell neighbor = current.offset(dir[0], dir[1], dir[2]);
                if (cut.contains(neighbor) || visited.contains(neighbor)) {
                    continue;
                }
                DamageResult<Boolean> occupied = occupancy.occupied(neighbor);
                if (!occupied.isAvailable()) {
                    return DamageResult.of(
                            new SplitObservation(PartitionVerdict.INCONCLUSIVE, visited.size(), visitBudget));
                }
                if (!Boolean.TRUE.equals(occupied.orElseThrow())) {
                    continue;
                }
                if (visited.size() >= visitBudget) {
                    truncated = true;
                    break;
                }
                visited.add(neighbor);
                unreached.remove(neighbor);
                queue.add(neighbor);
            }
        }
        if (unreached.isEmpty()) {
            return DamageResult.of(
                    new SplitObservation(PartitionVerdict.CONNECTED, visited.size(), visitBudget));
        }
        // A seed was not reached. That is evidence of a severed hull only when the walk exhausted
        // the component it could see; a walk cut off by the visit budget proves nothing and must
        // never be reported as a split.
        if (truncated) {
            return DamageResult.of(
                    new SplitObservation(PartitionVerdict.INCONCLUSIVE, visited.size(), visitBudget));
        }
        return DamageResult.of(
                new SplitObservation(PartitionVerdict.DISCONNECTED, visited.size(), visitBudget));
    }
}
