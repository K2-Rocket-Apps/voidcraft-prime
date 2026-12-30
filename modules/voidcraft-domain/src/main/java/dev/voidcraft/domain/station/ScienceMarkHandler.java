package dev.voidcraft.domain.station;

import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverDirectory;
import dev.voidcraft.domain.targeting.TargetSolutionService;
import dev.voidcraft.model.sensor.ContactToken;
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
 * Applies {@code voidcraft:sensor.mark_subsystem}: Science marking one part of a contact for Tactical on the same
 * ship, or clearing the mark (plan 3.1, ADR-0191).
 *
 * <p>The token and index are resolved against the submitting seat's own contact and discovery, as a designation
 * is, and every failure is the one {@link StationFaultCode#TARGET_UNAVAILABLE}, for the reason
 * {@link TargetSelectionHandler} gives: a distinguishable refusal would count the target's parts. A mark is kept
 * by component, under the marking ship, so a Tactical seat aiming {@code SCIENCE_MARK} resolves it through its own
 * discovery and names nothing it was not told of.
 */
@CalledOn(ThreadRole.GAME)
public final class ScienceMarkHandler implements StationCommandHandler {

    private final ObserverDirectory observers;
    private final TargetSolutionService solutions;

    /**
     * @param observers how a seated actor becomes an observer
     * @param solutions where marks are kept and resolved
     */
    public ScienceMarkHandler(ObserverDirectory observers, TargetSolutionService solutions) {
        this.observers = Objects.requireNonNull(observers, "observers");
        this.solutions = Objects.requireNonNull(solutions, "solutions");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.SENSOR_MARK_SUBSYSTEM;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.SubsystemMarkPayload && target instanceof CommandTarget.None;
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        Optional<ObserverContext> observer = observers.observerFor(command.session());
        CommandPayload.SubsystemMarkPayload payload =
                (CommandPayload.SubsystemMarkPayload) command.envelope().payload();
        if (observer.isPresent() && solutions.mark(observer.get(), new ContactToken(payload.contactToken()),
                payload.subsystemIndex(), command.tick())) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(
                StationFaultCode.TARGET_UNAVAILABLE, command.session().ship(), command.session().station()));
    }
}
