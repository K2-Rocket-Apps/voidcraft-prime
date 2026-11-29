package dev.voidcraft.model.power;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Bounded supervisory search over surviving, open physical cross-ties (issue #976).
 *
 * <p>The caller supplies only ties whose endpoints were resolved from the current authoritative
 * topology, and a side-effect-free counterfactual allocation using the production allocator.
 * This class never invents a conductor, changes a component, or assumes an unmetered pool.
 * The returned proposal must be revalidated against the live topology before each operation.
 */
public final class EmergencyPowerPlanner {

    /** The maximum number of counterfactual allocations in one decision. */
    public static final int MAX_EVALUATIONS = 512;

    /** The maximum length of a candidate physical path in one decision. */
    public static final int MAX_PATH_LENGTH = 4;

    private EmergencyPowerPlanner() {
    }

    /** One available physical breaker and the two distinct conducting islands it can join. */
    public record Tie(PowerNodeId breaker, PowerNetworkId a, PowerNetworkId b) {
        public Tie {
            Objects.requireNonNull(breaker, "breaker");
            Objects.requireNonNull(a, "a");
            Objects.requireNonNull(b, "b");
            if (a.equals(b)) {
                throw new IllegalArgumentException("a tie must join distinct islands");
            }
        }

        private PowerNetworkId other(PowerNetworkId end) {
            if (a.equals(end)) {
                return b;
            }
            return b.equals(end) ? a : null;
        }
    }

    /**
     * A proposal is not a committed operation. An exhausted search may have missed a better path.
     * The topology version belongs to the original published view, not a speculative view.
     */
    public record Decision(long topologyVersion, List<PowerNodeId> breakers, int evaluations, boolean exhausted) {
        public Decision {
            breakers = List.copyOf(breakers);
        }
    }

    /**
     * Search in increasing operation count. Within that count prefer the largest improvement in
     * served watts by existing priority, then restored zero-demand loads, then stable breaker order.
     *
     * <p>Counterfactual allocation is mandatory: an unavailable or degraded result is not evidence
     * of recovery. Critical loads may not regress individually, even if aggregate service improves.
     * A path can traverse an otherwise empty intermediate island. Only paths of up to four ties
     * are considered, and the caller may lower the evaluation budget to spread work across ticks.
     *
     * @param baseline latest committed allocation
     * @param ties currently available physical cross-ties (excluding manual overrides)
     * @param evaluate side-effect-free evaluation of the listed breaker closures
     * @param budget maximum evaluations, between zero and MAX_EVALUATIONS
     * @return the best useful proposal found, or an empty proposal
     */
    public static Decision plan(
            PowerAllocationView baseline,
            List<Tie> ties,
            Function<List<PowerNodeId>, Optional<PowerAllocationView>> evaluate,
            int budget) {
        Objects.requireNonNull(baseline, "baseline");
        Objects.requireNonNull(ties, "ties");
        Objects.requireNonNull(evaluate, "evaluate");
        if (budget < 0 || budget > MAX_EVALUATIONS) {
            throw new IllegalArgumentException("invalid evaluation budget: " + budget);
        }
        if (!baseline.solvable()) {
            return new Decision(baseline.topologyVersion(), List.of(), 0, false);
        }
        List<Tie> ordered = new ArrayList<>();
        Set<PowerNodeId> unique = new HashSet<>();
        for (Tie tie : ties) {
            if (!unique.add(tie.breaker())) {
                throw new IllegalArgumentException("duplicate breaker: " + tie.breaker());
            }
            if (baseline.flows().containsKey(tie.a()) && baseline.flows().containsKey(tie.b())) {
                ordered.add(tie);
            }
        }
        ordered.sort(Comparator.comparingLong(tie -> tie.breaker().value()));
        Search search = new Search(baseline, ordered, evaluate, budget);
        for (int length = 1; length <= MAX_PATH_LENGTH; length++) {
            for (Tie tie : ordered) {
                search.walk(List.of(tie.breaker()), Set.of(tie.a(), tie.b()), tie.b(), length);
                if (length > 1 && !search.exhausted) {
                    search.walk(List.of(tie.breaker()), Set.of(tie.a(), tie.b()), tie.a(), length);
                }
                if (search.exhausted) {
                    break;
                }
            }
            if (!search.best.isEmpty() || search.exhausted) {
                break;
            }
        }
        return new Decision(baseline.topologyVersion(), search.best, search.evaluations, search.exhausted);
    }

    private static final class Search {
        private final PowerAllocationView baseline;
        private final List<Tie> ties;
        private final Function<List<PowerNodeId>, Optional<PowerAllocationView>> evaluate;
        private final int budget;
        private final long[] original;
        private final Set<List<PowerNodeId>> seen = new HashSet<>();
        private List<PowerNodeId> best = List.of();
        private long[] bestScore;
        private int evaluations;
        private int expansions;
        private boolean exhausted;

        private Search(PowerAllocationView baseline, List<Tie> ties,
                Function<List<PowerNodeId>, Optional<PowerAllocationView>> evaluate, int budget) {
            this.baseline = baseline;
            this.ties = ties;
            this.evaluate = evaluate;
            this.budget = budget;
            this.original = score(baseline);
            this.bestScore = original;
        }

        private void walk(List<PowerNodeId> path, Set<PowerNetworkId> visited, PowerNetworkId end, int length) {
            if (exhausted) {
                return;
            }
            // Bound enumeration as well as allocator calls, even when most candidate paths duplicate.
            if (++expansions > MAX_EVALUATIONS * MAX_PATH_LENGTH * 4) {
                exhausted = true;
                return;
            }
            if (path.size() == length) {
                List<PowerNodeId> key = path.stream().sorted(Comparator.comparingLong(PowerNodeId::value)).toList();
                if (!seen.add(key)) {
                    return;
                }
                if (evaluations == budget) {
                    exhausted = true;
                    return;
                }
                evaluations++;
                Optional<PowerAllocationView> result = evaluate.apply(key);
                if (result.isEmpty()) {
                    return;
                }
                PowerAllocationView candidate = result.orElseThrow();
                if (!candidate.solvable() || !candidate.ship().equals(baseline.ship())
                        || !preservesCritical(baseline, candidate)) {
                    return;
                }
                long[] value = score(candidate);
                if (compare(value, original) > 0
                        && (compare(value, bestScore) > 0
                        || (compare(value, bestScore) == 0 && earlier(key, best)))) {
                    best = key;
                    bestScore = value;
                }
                return;
            }
            for (Tie tie : ties) {
                PowerNetworkId next = tie.other(end);
                if (next == null || visited.contains(next)) {
                    continue;
                }
                List<PowerNodeId> extended = new ArrayList<>(path);
                extended.add(tie.breaker());
                Set<PowerNetworkId> reached = new HashSet<>(visited);
                reached.add(next);
                walk(extended, reached, next, length);
                if (exhausted) {
                    return;
                }
            }
        }
    }

    private static boolean earlier(List<PowerNodeId> left, List<PowerNodeId> right) {
        for (int i = 0; i < left.size(); i++) {
            int c = Long.compare(left.get(i).value(), right.get(i).value());
            if (c != 0) {
                return c < 0;
            }
        }
        return false;
    }

    private static boolean preservesCritical(PowerAllocationView baseline, PowerAllocationView candidate) {
        return baseline.consumers().entrySet().stream().allMatch(entry ->
                preserves(entry.getValue(), candidate.consumers().get(entry.getKey())))
                && baseline.attached().entrySet().stream().allMatch(entry ->
                preserves(entry.getValue(), candidate.attached().get(entry.getKey())));
    }

    private static boolean preserves(PowerConsumerShare before, PowerConsumerShare after) {
        return before.priority() != PowerPriority.CRITICAL
                || before.fraction() == 0.0
                || (after != null && after.served() >= before.served() && after.fraction() >= before.fraction());
    }

    private static long[] score(PowerAllocationView view) {
        long[] result = new long[PowerPriority.values().length * 2];
        for (PowerConsumerShare share : view.consumers().values()) {
            add(result, share);
        }
        for (PowerConsumerShare share : view.attached().values()) {
            add(result, share);
        }
        return result;
    }

    private static void add(long[] score, PowerConsumerShare share) {
        int index = share.priority().ordinal() * 2;
        score[index] += share.served();
        if (share.demand() == 0 && share.fraction() == 1.0) {
            score[index + 1]++;
        }
    }

    private static int compare(long[] left, long[] right) {
        for (int i = 0; i < left.length; i++) {
            int c = Long.compare(left[i], right[i]);
            if (c != 0) {
                return c;
            }
        }
        return 0;
    }
}
