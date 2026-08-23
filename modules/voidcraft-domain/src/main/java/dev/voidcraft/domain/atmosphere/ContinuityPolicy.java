package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.CompartmentChecksum;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The one identity-continuity rule every engine applies after a converged update.
 *
 * <p>Split: among the new groups overlapping one old id, the group with the largest overlap
 * volume keeps it, ties broken by anchor order. Merge: a group holding several old ids keeps the
 * one with the largest overlap, ties broken by the smaller id. Groups with no surviving old id
 * mint fresh ids in anchor order, and old ids no group won are retired. The rule is a plain
 * deterministic function so both engines and their tests share one implementation.
 */
final class ContinuityPolicy {

    private ContinuityPolicy() {
    }

    /**
     * One converged group awaiting an identity.
     *
     * @param anchor the group's minimum member cell in canonical order
     * @param overlap old id value to overlapping cell count; zero and negative ids are refused
     */
    record Group(BlockCell anchor, Map<Long, Long> overlap) {
    }

    /**
     * Assign ids to groups.
     *
     * @param groups the converged groups
     * @param mint yields the next fresh id value on each call
     * @return one assigned id value per group, aligned with {@code groups}
     */
    static long[] assign(List<Group> groups, java.util.function.LongSupplier mint) {
        // Winner per old id: the group with the largest overlap, ties to the earlier anchor.
        Map<Long, Integer> winnerOf = new HashMap<>();
        for (Long oldId : collectOldIds(groups)) {
            int winner = -1;
            long winnerOverlap = -1L;
            for (int i = 0; i < groups.size(); i++) {
                long overlap = groups.get(i).overlap().getOrDefault(oldId, 0L);
                if (overlap <= 0L) {
                    continue;
                }
                if (overlap > winnerOverlap
                        || (overlap == winnerOverlap && anchorBefore(groups, i, winner))) {
                    winner = i;
                    winnerOverlap = overlap;
                }
            }
            if (winner >= 0) {
                winnerOf.put(oldId, winner);
            }
        }

        // Each group keeps its largest-overlap won id, ties to the smaller id; the rest retire.
        long[] assigned = new long[groups.size()];
        Map<Integer, List<Long>> wonBy = new LinkedHashMap<>();
        for (Map.Entry<Long, Integer> entry : winnerOf.entrySet()) {
            wonBy.computeIfAbsent(entry.getValue(), unused -> new ArrayList<>())
                    .add(entry.getKey());
        }
        for (Map.Entry<Integer, List<Long>> entry : wonBy.entrySet()) {
            int group = entry.getKey();
            long keep = 0L;
            long keepOverlap = -1L;
            for (Long oldId : entry.getValue()) {
                long overlap = groups.get(group).overlap().getOrDefault(oldId, 0L);
                if (overlap > keepOverlap || (overlap == keepOverlap && oldId < keep)) {
                    keep = oldId;
                    keepOverlap = overlap;
                }
            }
            assigned[group] = keep;
        }

        // Fresh ids mint in anchor order so results are deterministic.
        List<Integer> unassigned = new ArrayList<>();
        for (int i = 0; i < groups.size(); i++) {
            if (assigned[i] == 0L) {
                unassigned.add(i);
            }
        }
        unassigned.sort(Comparator.comparing(
                i -> groups.get(i).anchor(), CompartmentChecksum.CELL_ORDER));
        for (int index : unassigned) {
            assigned[index] = mint.getAsLong();
        }
        return assigned;
    }

    private static List<Long> collectOldIds(List<Group> groups) {
        List<Long> oldIds = new ArrayList<>();
        for (Group group : groups) {
            for (Long oldId : group.overlap().keySet()) {
                if (oldId <= 0L) {
                    throw new IllegalArgumentException("old id must be positive, got " + oldId);
                }
                if (!oldIds.contains(oldId)) {
                    oldIds.add(oldId);
                }
            }
        }
        oldIds.sort(Comparator.naturalOrder());
        return oldIds;
    }

    private static boolean anchorBefore(List<Group> groups, int candidate, int incumbent) {
        return CompartmentChecksum.CELL_ORDER.compare(
                groups.get(candidate).anchor(), groups.get(incumbent).anchor()) < 0;
    }
}
