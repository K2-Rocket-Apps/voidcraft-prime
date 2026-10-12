package dev.voidcraft.domain.station;

import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverDirectory;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Objects;
import java.util.Optional;

/**
 * Tactical letting go of its designation.
 *
 * <p>The counterpart the targeting surface was missing. Issue #35 gave a seat a way to designate
 * and to re-designate, and no way to stop: a crew that wanted to break a lock had to point their
 * fire control at something else, which is not the same thing and leaves them locked onto whatever
 * they picked instead.
 *
 * <p>Releasing does not break the lock itself. It stops feeding it, and the lock breaks as a lost
 * signal and is retained for its reacquisition window — which is what makes changing your mind
 * back cheap. That is a property of {@code LockSystem} rather than of this handler, and this
 * handler deliberately does not reach into the lock registry to short-circuit it: two paths to
 * "this lock is over" is two paths that can disagree about what the causal record says happened.
 *
 * <p>Releasing when nothing is designated is not a refusal. The desired state the operator asked
 * for — no designation — is the state they are in, and reporting a fault for it would make a
 * release button flash red at a crew who pressed it twice.
 */
@CalledOn(ThreadRole.GAME)
public final class TargetReleaseHandler implements StationCommandHandler {

    private final ObserverDirectory observers;
    private final TargetDesignationRegistry designations;
    private final StationCommandKind kind;

    /**
     * @param observers how a session becomes the seat that holds the designation
     * @param designations what each seat currently has designated
     */
    public TargetReleaseHandler(
            ObserverDirectory observers, TargetDesignationRegistry designations) {
        this(observers, designations, StationCommandKinds.TARGETING_RELEASE);
    }

    /**
     * The same handler for another release kind: {@link StationCommandKinds#TRACTOR_RELEASE_TARGET}, the
     * Operations seat letting go of its own designation (ADR-0119).
     *
     * @param observers how a seated actor becomes an observer
     * @param designations where the standing selection is kept
     * @param kind the kind this instance applies
     */
    public TargetReleaseHandler(
            ObserverDirectory observers, TargetDesignationRegistry designations, StationCommandKind kind) {
        this.observers = Objects.requireNonNull(observers, "observers");
        this.designations = Objects.requireNonNull(designations, "designations");
        this.kind = Objects.requireNonNull(kind, "kind");
    }

    @Override
    public StationCommandKind kind() {
        return kind;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.TargetReleasePayload
                && target instanceof CommandTarget.None;
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        Objects.requireNonNull(command, "command");
        Optional<ObserverContext> observer = observers.observerFor(command.session());
        if (observer.isEmpty()) {
            // No seat resolved from this session, so there is no designation of this seat's to
            // release. Reported as an unavailable target rather than as a distinct code, on the
            // same rule every other targeting refusal follows.
            return Optional.of(StationFault.of(
                    StationFaultCode.TARGET_UNAVAILABLE,
                    command.session().ship(),
                    command.session().station()));
        }
        designations.clear(observer.get().id());
        return Optional.empty();
    }
}
