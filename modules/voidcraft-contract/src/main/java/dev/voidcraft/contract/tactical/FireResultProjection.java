package dev.voidcraft.contract.tactical;

import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.firecontrol.SalvoResult;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * One Tactical seat's latest fire and launch results for the ship it stands on (ADR-0067), and its
 * last bank fire (Issue #272, ADR-0071).
 *
 * <p>Seat-scoped, unlike {@link TacticalReadinessProjection}'s hull rows: a result belongs to the
 * one seat that pressed the key. The list is ordered by when each result last changed, newest last,
 * so a round launched before a beam shot and resolved after it comes last — the console shows the
 * answer that arrived most recently. A bank fire is answered once, counted per bank, beside the
 * list rather than in it, so a sixty-mount salvo never pushes a single press's answer off.
 *
 * @param results the results, at most {@link #MAXIMUM_RESULTS}, newest last
 * @param salvo the seat's last bank fire, empty when it has fired none
 */
public record FireResultProjection(List<FireResult> results, Optional<SalvoResult> salvo) {

    /** How many results one delivery carries. */
    public static final int MAXIMUM_RESULTS = 4;

    public FireResultProjection {
        Objects.requireNonNull(results, "results");
        Objects.requireNonNull(salvo, "salvo");
        results = List.copyOf(results);
        if (results.size() > MAXIMUM_RESULTS) {
            throw new IllegalArgumentException(
                    "a projection carries at most " + MAXIMUM_RESULTS + " results, got " + results.size());
        }
    }

    /**
     * Results with no bank fire.
     *
     * @param results the results, newest last
     */
    public FireResultProjection(List<FireResult> results) {
        this(results, Optional.empty());
    }

    /** @return the most recently changed result, if any */
    public Optional<FireResult> latest() {
        return results.isEmpty() ? Optional.empty() : Optional.of(results.get(results.size() - 1));
    }
}
