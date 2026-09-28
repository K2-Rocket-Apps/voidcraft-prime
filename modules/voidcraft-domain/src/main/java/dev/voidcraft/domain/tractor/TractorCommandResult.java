package dev.voidcraft.domain.tractor;

import dev.voidcraft.model.tractor.TractorFaultCode;
import java.util.Objects;
import java.util.Optional;

/**
 * What a tractor command did when it was ingested: took the desired state, or a named refusal.
 *
 * <p>Applied means the emitter now wants what was asked — not that anything latched. An engage is
 * resolved in P7, and its latch or refusal is committed in P8, journaled, and shown by
 * {@code inspect tractor}; that is the only honest place for it, because the line of fire, the lock
 * and the power it depends on do not exist yet when a P3 command is ingested.
 *
 * @param refusal the refusal, empty when applied
 * @param detail a short diagnostic phrase for the refusal, empty when applied
 */
public record TractorCommandResult(Optional<TractorFaultCode> refusal, String detail) {

    private static final TractorCommandResult APPLIED = new TractorCommandResult(Optional.empty(), "");

    public TractorCommandResult {
        Objects.requireNonNull(refusal, "refusal");
        Objects.requireNonNull(detail, "detail");
    }

    /** @return an applied result */
    public static TractorCommandResult applied() {
        return APPLIED;
    }

    /**
     * @param code the refusal
     * @param detail a short phrase
     * @return a refused result
     */
    public static TractorCommandResult refused(TractorFaultCode code, String detail) {
        return new TractorCommandResult(Optional.of(Objects.requireNonNull(code, "code")), detail);
    }

    /** @return whether the command was applied */
    public boolean isApplied() {
        return refusal.isEmpty();
    }
}
