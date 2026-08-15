package dev.voidcraft.domain.station;

import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationFault;
import java.util.Optional;

/**
 * The subsystem end of one command kind: stage 9's target check and stage 10's application.
 *
 * <p>The split exists because those two stages are the only ones a subsystem can answer.
 * Everything before them — identity, membership, rate, replay, payload shape, lifecycle,
 * permission, lease, and station context — is the pipeline's, and a handler is never asked to
 * repeat it.
 *
 * <p>A returned {@link StationFault} is a refusal; an empty result means the stage passed.
 * {@link #apply} returning empty is what makes an acknowledgement {@code APPLIED}, so a handler
 * that has not actually changed authoritative state must return a fault rather than nothing.
 */
public interface StationCommandHandler {

    /**
     * The kind this handler applies.
     *
     * @return the kind
     */
    StationCommandKind kind();

    /**
     * Stage 2: is this the payload and target <i>shape</i> this kind takes?
     *
     * <p>Shape only. This runs with authoritative-state reads closed, so it may test which
     * variant arrived and what ranges it carries, and it may not ask whether the named component
     * exists — that is stage 9's question and answering it here would make a malformed-payload
     * refusal into an existence oracle.
     *
     * @param payload the submitted arguments
     * @param target the submitted target
     * @return true when the shape is this kind's
     */
    boolean accepts(CommandPayload payload, CommandTarget target);

    /**
     * Stage 9: does the target exist, and has the actor earned knowledge of it?
     *
     * <p>The two questions are answered together on purpose. Returning a different fault for
     * "no such component" than for "you have not discovered it" would be a sensor oracle, so this
     * method has only {@link dev.voidcraft.model.station.StationFaultCode#TARGET_UNAVAILABLE} to
     * report either with.
     *
     * @param command the admitted command
     * @return a refusal, or empty when the target resolves
     */
    default Optional<StationFault> resolveTarget(AdmittedCommand command) {
        return Optional.empty();
    }

    /**
     * Stage 10 and the application itself: resources, component state, and the mutation.
     *
     * @param command the admitted command
     * @return a refusal, or empty when authoritative state took the request
     */
    Optional<StationFault> apply(AdmittedCommand command);
}
