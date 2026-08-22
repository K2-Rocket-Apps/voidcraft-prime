package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.sensor.ContactCause;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.KnowledgeRefusal;
import java.util.Objects;
import java.util.Optional;

/**
 * What the ledger did with one observation, or why it did nothing.
 *
 * <p>An outcome is always one or the other. A silent no-op would make "the sensor fired and the
 * contact did not update" indistinguishable from "the observation was refused because the set was
 * full", and those need different fixes.
 *
 * @param state the state the contact ended in, present when the observation was applied
 * @param cause the transition that was applied, present with {@code state}
 * @param refusal why nothing happened, present when {@code state} is absent
 */
public record KnowledgeOutcome(
        Optional<ContactState> state,
        Optional<ContactCause> cause,
        Optional<KnowledgeRefusal> refusal) {

    public KnowledgeOutcome {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(cause, "cause");
        Objects.requireNonNull(refusal, "refusal");
        if (state.isPresent() != cause.isPresent()) {
            throw new IllegalArgumentException("an applied outcome names both a state and a cause");
        }
        if (state.isPresent() == refusal.isPresent()) {
            throw new IllegalArgumentException(
                    "an outcome is either an applied transition or a refusal, never both or neither");
        }
    }

    /**
     * An applied observation.
     *
     * @param state the resulting state
     * @param cause the transition applied
     * @return the outcome
     */
    public static KnowledgeOutcome applied(ContactState state, ContactCause cause) {
        return new KnowledgeOutcome(Optional.of(state), Optional.of(cause), Optional.empty());
    }

    /**
     * A refused observation.
     *
     * @param refusal the reason
     * @return the outcome
     */
    public static KnowledgeOutcome refused(KnowledgeRefusal refusal) {
        return new KnowledgeOutcome(Optional.empty(), Optional.empty(), Optional.of(refusal));
    }

    /** @return true when the observation changed the ledger */
    public boolean accepted() {
        return state.isPresent();
    }
}
