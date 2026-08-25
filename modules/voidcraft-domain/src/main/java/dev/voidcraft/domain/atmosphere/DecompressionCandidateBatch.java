package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.DecompressionEntitySnapshot;
import java.util.List;
import java.util.Objects;

/** One bounded spatial query and whether additional candidates were deliberately omitted. */
public record DecompressionCandidateBatch(
        List<DecompressionEntitySnapshot> candidates, boolean budgetExhausted) {

    public DecompressionCandidateBatch {
        Objects.requireNonNull(candidates, "candidates");
        candidates = List.copyOf(candidates);
    }
}
