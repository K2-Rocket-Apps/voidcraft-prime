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
 * exactly the question {@code StationCommandHandler} documents it for. Every failure collapses into
 * {@link StationFaultCode#TARGET_UNAVAILABLE}, on the handler contract's own reasoning: a distinct
 * "no such contact" would be a sensor oracle, and so — less obviously, and this was wrong once — is
 * a distinct "that subsystem is not yours". The latter reads as a courtesy to the operator and is
 * a probe: walking the index space with it counts the target's subsystems, which is an
 * analysis-tier, {@code SENSORS}-gated quantity that Tactical never earns.
 *
 * <p>The observer is resolved from the session, not from the actor and ship. One player may hold
 * two seats; resolving by the pair evaluated a Tactical command against whichever of their seats
 * the ledger iterated first.
 */
@CalledOn(ThreadRole.GAME)
public final class TargetSelectionHandler implements StationCommandHandler {

    private final ObserverDirectory observers;
    private final TargetSolutionService solutions;
    private final TargetDesignationRegistry designations;
    private final StationCommandKind kind;

    /**
     * @param observers how a seated actor becomes an observer
     * @param solutions how a designation becomes a solution
     * @param designations where the standing selection is kept
     */
    public TargetSelectionHandler(
            ObserverDirectory observers,
            TargetSolutionService solutions,
            TargetDesignationRegistry designations) {
        this(observers, solutions, designations, StationCommandKinds.TARGETING_SELECT);
    }

    /**
     * The same handler for another designation kind: {@link StationCommandKinds#TRACTOR_SELECT_TARGET}, the
     * Operations seat's own designation (ADR-0119), which the domain table admits without WEAPONS.
     *
     * @param observers how a seated actor becomes an observer
     * @param solutions how a designation becomes a solution
     * @param designations where the standing selection is kept
     * @param kind the kind this instance applies
     */
    public TargetSelectionHandler(
            ObserverDirectory observers,
            TargetSolutionService solutions,
            TargetDesignationRegistry designations,
            StationCommandKind kind) {
        this.observers = Objects.requireNonNull(observers, "observers");
        this.solutions = Objects.requireNonNull(solutions, "solutions");
        this.designations = Objects.requireNonNull(designations, "designations");
        this.kind = Objects.requireNonNull(kind, "kind");
    }

    @Override
    public StationCommandKind kind() {
        return kind;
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
        Optional<ObserverContext> observer = observers.observerFor(command.session());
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
        return observers.observerFor(command.session())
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
        // Every refusal reports the same code. An operator loses the distinction between "not
        // yours" and "not there", and that is the price: a distinguishable entitlement refusal is
        // a probe an observer can walk the index space with, and what it counts is a quantity the
        // disclosure matrix gates behind an analysis and a role.
        return StationFault.of(
                StationFaultCode.TARGET_UNAVAILABLE,
                command.session().ship(),
                command.session().station());
    }

    private StationFault unavailable(AdmittedCommand command) {
        return StationFault.of(
                StationFaultCode.TARGET_UNAVAILABLE,
                command.session().ship(),
                command.session().station());
    }
}
