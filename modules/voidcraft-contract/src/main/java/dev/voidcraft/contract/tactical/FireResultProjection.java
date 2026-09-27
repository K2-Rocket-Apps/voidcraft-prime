package dev.voidcraft.contract.tactical;

import dev.voidcraft.model.firecontrol.FireResult;
import java.util.List;
import java.util.Objects;

/**
 * One Tactical seat's latest fire and launch results for the ship it stands on (ADR-0064).
 *
 * <p>Seat-scoped, unlike {@link TacticalReadinessProjection}: readiness is the same for every seat on
 * a hull, and a result belongs to the one seat that pressed the key. The list is ordered by when
 * each result last changed, newest last, so a round launched before a beam shot and resolved after
 * it comes last — the console shows the answer that arrived most recently.
 *
 * @param results the results, at most {@link #MAXIMUM_RESULTS}, newest last
 */
public record FireResultProjection(List<FireResult> results) {

    /** How many results one delivery carries. */
    public static final int MAXIMUM_RESULTS = 4;

    public FireResultProjection {
        Objects.requireNonNull(results, "results");
        results = List.copyOf(results);
        if (results.size() > MAXIMUM_RESULTS) {
            throw new IllegalArgumentException(
                    "a projection carries at most " + MAXIMUM_RESULTS + " results, got " + results.size());
        }
    }

    /** @return the most recently changed result, if any */
    public java.util.Optional<FireResult> latest() {
        return results.isEmpty() ? java.util.Optional.empty() : java.util.Optional.of(results.get(results.size() - 1));
    }
}
