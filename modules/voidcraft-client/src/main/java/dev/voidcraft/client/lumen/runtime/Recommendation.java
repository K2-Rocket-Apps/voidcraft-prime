package dev.voidcraft.client.lumen.runtime;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Which local model the settings screen suggests for this machine, and why (ADR-0136 D10). It is advice and never a
 * gate: the player may download any tier, or use a cloud provider, whatever it says. {@link ModelCatalog#recommend}
 * documents the rules.
 *
 * @param verdict whether local inference is advised
 * @param model the suggested language model, when one is
 * @param build the suggested {@code llama-server} build, when the platform has one
 * @param threads the threads {@code llama-server} would be started with, leaving the game its share
 * @param reasons the reasoning, one plain sentence each, in the order it was decided
 */
public record Recommendation(Verdict verdict, Optional<ModelCatalog.ModelEntry> model,
        Optional<ModelCatalog.RuntimeBuild> build, int threads, List<String> reasons) {

    /** The recommendation's headline. */
    public enum Verdict {
        /** A tier fits beside the game. */
        RECOMMENDED,
        /** No tier fits comfortably; the player may still try one. */
        NOT_ADVISED,
        /** No official build exists for this platform. */
        NO_BUILD_FOR_PLATFORM
    }

    public Recommendation {
        Objects.requireNonNull(verdict, "verdict");
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(build, "build");
        reasons = List.copyOf(reasons);
        if ((verdict == Verdict.RECOMMENDED) != model.isPresent()) {
            throw new IllegalArgumentException("a recommendation names a model exactly when it recommends one");
        }
    }

    /** @return one line for the settings screen's heading */
    public String headline() {
        return switch (verdict) {
            case RECOMMENDED -> "Suggested: " + model.orElseThrow().name() + " on " + threads
                    + (threads == 1 ? " thread" : " threads");
            case NOT_ADVISED -> "Local inference is not advised on this machine; you can still try it.";
            case NO_BUILD_FOR_PLATFORM -> "No local runtime is published for this platform.";
        };
    }
}
