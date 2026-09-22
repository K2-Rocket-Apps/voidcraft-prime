package dev.voidcraft.domain.station;

import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationFault;
import java.util.Optional;

/**
 * The subsystem end of one command kind: stage 2's shape check, stage 9's target check, stage 10's
 * application, and — for a kind whose authority depends on what it is asking — the target-dependent
 * half of stage 6.
 *
 * <p>The split exists because those are the only questions a subsystem can answer. Identity,
 * membership, rate, replay, lifecycle, the kind's own domain permission, the control lease and the
 * station context are the pipeline's, and a handler is never asked to repeat any of them.
 * {@link #authorize} is not an exception to that: it answers an entitlement the kind's domain
 * cannot express, never the domain itself, and it defaults to entitling everything so a kind with
 * no second authority is untouched.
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
     * Stage 6, second half: does this role hold the entitlement <em>this particular request</em>
     * needs, over and above its domain?
     *
     * <p>Stage 6's ordinary question is decided by the kind alone — a role either may ask this
     * domain for things or it may not — and that is the right shape for almost every command. It
     * is not the right shape for one whose authority depends on what it is asking: cycling an
     * airlock inward is routine door work, and cycling the same lock outward is opening the hull to
     * space, and no amount of domain granularity distinguishes two payloads of the same kind.
     *
     * <p>So this runs immediately after the lease check, still inside stage 6, and reports
     * {@link dev.voidcraft.model.station.StationFaultCode#NO_PERMISSION} like the rest of that
     * stage. It sees the admitted envelope and nothing else: it must not read authoritative ship
     * state, because stage 7's context and stage 9's target resolution have not run and a
     * permission answer that depended on them would be answering a different question. The default
     * entitles everything, so a kind that has no second authority is unaffected.
     *
     * @param command the admitted command
     * @param permissions the server's role table
     * @return a refusal, or empty when the request is entitled
     */
    default Optional<StationFault> authorize(
            AdmittedCommand command, StationPermissions permissions) {
        return Optional.empty();
    }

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
