package dev.voidcraft.contract.tactical;

import dev.voidcraft.model.firecontrol.FireOutcome;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.firecontrol.WeaponBank;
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
 * @param bankImpact the last contact hit by one of that seat's bank shots, when space permits
 */
public record FireResultProjection(List<FireResult> results, Optional<SalvoResult> salvo,
        Optional<FireResult> bankImpact) {

    /** How many results one delivery carries. */
    public static final int MAXIMUM_RESULTS = 4;

    public FireResultProjection {
        Objects.requireNonNull(results, "results");
        Objects.requireNonNull(salvo, "salvo");
        results = List.copyOf(results);
        Objects.requireNonNull(bankImpact, "bankImpact");
        bankImpact.ifPresent(hit -> {
            if (hit.contact().isEmpty() || hit.outcome() != FireOutcome.HIT_SHIELD
                    && hit.outcome() != FireOutcome.HIT_HULL) {
                throw new IllegalArgumentException("bank impact must name a contact strike");
            }
        });
        if (bankImpact.isPresent() && !fitsImpact(results.size(), salvo)) {
            throw new IllegalArgumentException("bank impact outside frame");
        }
        if (results.size() > MAXIMUM_RESULTS) {
            throw new IllegalArgumentException(
                    "a projection carries at most " + MAXIMUM_RESULTS + " results, got " + results.size());
        }
    }

    /** The optional impact uses only spare space under the existing maximum frame size. */
    public static boolean fitsImpact(int count, Optional<SalvoResult> salvo) {
        return salvo.isPresent() && (count < MAXIMUM_RESULTS || (WeaponBank.COUNT - salvo.get().banks().size())
                * FireResultCodec.SALVO_ROW_BYTES >= FireResultCodec.RESULT_BYTES);
    }

    public FireResultProjection(List<FireResult> results, Optional<SalvoResult> salvo) {
        this(results, salvo, Optional.empty());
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
