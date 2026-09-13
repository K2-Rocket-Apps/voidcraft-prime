package dev.voidcraft.domain.station;

import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverDirectory;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.domain.targeting.TargetRefusal;
import dev.voidcraft.domain.targeting.TargetSelection;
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
import java.util.OptionalInt;

/**
 * Applies {@code voidcraft:targeting.select_target}: Tactical designating a contact and, when they
 * have earned it, one of its subsystems.
 *
 * <p>This is the command that makes subsystem targeting a knowledge question rather than a UI one.
 * The payload carries the observer's own opaque token and a disclosed subsystem index, and both are
 * resolved against the submitting observer — so a token or index copied from another client
 * resolves to nothing. A designation is only stored once it has produced a solution, which means
 * the standing selection a weapon reads is one the crew actually holds knowledge for.
 *
 * <p>Stage 9 answers "does the target exist and has the actor earned knowledge of it", which is
 * exactly the question {@code StationCommandHandler} documents it for. Both halves collapse into
 * {@link StationFaultCode#TARGET_UNAVAILABLE} for the contact, on the handler contract's own
 * reasoning: a distinct "no such contact" would be a sensor oracle. A subsystem the observer's
 * role does not disclose is reported as {@link StationFaultCode#NO_PERMISSION} instead, because
 * that is a fact about the asker's own entitlement — they can see which cells they hold — and
 * telling them saves an operator from silently aiming at the hull when they asked for an engine.
 */
@CalledOn(ThreadRole.GAME)
public final class TargetSelectionHandler implements StationCommandHandler {

    private final ObserverDirectory observers;
    private final TargetSolutionService solutions;
    private final TargetDesignationRegistry designations;

    /**
     * @param observers how a seated actor becomes an observer
     * @param solutions how a designation becomes a solution
     * @param designations where the standing selection is kept
     */
    public TargetSelectionHandler(
            ObserverDirectory observers,
            TargetSolutionService solutions,
            TargetDesignationRegistry designations) {
        this.observers = Objects.requireNonNull(observers, "observers");
        this.solutions = Objects.requireNonNull(solutions, "solutions");
        this.designations = Objects.requireNonNull(designations, "designations");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.TARGETING_SELECT;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.TargetSelectionPayload
                && target instanceof CommandTarget.None;
    }

    /**
     * Stage 9 asks the same question stage 10 will act on, and deliberately does not cache the
     * answer between them. The two stages are separated by the pipeline, not by a tick, and a
     * cached solution would be a second source of truth for something the ledger already answers
     * in a map lookup.
     */
    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        Optional<TargetSelection> selection = solve(command);
        if (selection.isEmpty()) {
            return Optional.of(unavailable(command));
        }
        return selection.get().resolved()
                ? Optional.empty()
                : Optional.of(faultFor(command, selection.get().refusal().orElseThrow()));
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        Optional<ObserverContext> observer = observers.observerFor(
                command.session().actor(), command.session().ship());
        if (observer.isEmpty()) {
            return Optional.of(unavailable(command));
        }
        TargetDesignation designation = designationOf(command);
        TargetSelection selection = solutions.solve(observer.get(), designation, command.tick());
        if (!selection.resolved()) {
            return Optional.of(faultFor(command, selection.refusal().orElseThrow()));
        }
        designations.designate(observer.get().id(), designation);
        return Optional.empty();
    }

    private Optional<TargetSelection> solve(AdmittedCommand command) {
        return observers.observerFor(command.session().actor(), command.session().ship())
                .map(observer -> solutions.solve(observer, designationOf(command), command.tick()));
    }

    private TargetDesignation designationOf(AdmittedCommand command) {
        CommandPayload.TargetSelectionPayload payload =
                (CommandPayload.TargetSelectionPayload) command.envelope().payload();
        ContactToken token = new ContactToken(payload.contactToken());
        OptionalInt index = payload.subsystemIndex();
        return index.isPresent()
                ? TargetDesignation.ofSubsystem(token, index.getAsInt(), command.tick())
                : TargetDesignation.ofHull(token, command.tick());
    }

    private StationFault faultFor(AdmittedCommand command, TargetRefusal refusal) {
        StationFaultCode code = switch (refusal) {
            case SUBSYSTEM_NOT_ENTITLED -> StationFaultCode.NO_PERMISSION;
            default -> StationFaultCode.TARGET_UNAVAILABLE;
        };
        return StationFault.of(code, command.session().ship(), command.session().station());
    }

    private StationFault unavailable(AdmittedCommand command) {
        return StationFault.of(
                StationFaultCode.TARGET_UNAVAILABLE,
                command.session().ship(),
                command.session().station());
    }
}
