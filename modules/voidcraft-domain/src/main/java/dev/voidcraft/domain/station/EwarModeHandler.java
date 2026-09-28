package dev.voidcraft.domain.station;

import dev.voidcraft.domain.component.ComponentCommandOrigin;
import dev.voidcraft.domain.component.ComponentCommands;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.ewar.EwarTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.ewar.EwarExtension;
import dev.voidcraft.model.ewar.EwarMode;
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
 * Applies {@code voidcraft:ewar.set_mode} to one electronic-warfare emitter.
 *
 * <p>Science's control over the ship's electronic warfare, on the same domain and for the same
 * reason as the sensor arrays beside it: {@code VISION.md} puts scanning, knowledge, discovery and
 * electronic warfare on one console, and the trade between them is the trade that console exists to
 * make. Running a barrage jammer hides this hull and heats the emitter; running a targeted beam
 * spoils one enemy's locks and does nothing for anybody else. Both cost power a sensor array would
 * otherwise have had.
 *
 * <p>It is per emitter rather than per ship, exactly as {@link SensorModeHandler} is per array: a
 * crew running one emitter in barrage while another burns a single contact is making the decision
 * two emitters exist to allow, and a ship-wide mode would take it away.
 *
 * <p>The pipeline has already proved role, lease, rate, and context. What is left is stage 9 — does
 * this component exist, on this ship, and is it an emitter — and stage 10, the mutation. Stage 9
 * reports a missing component and a component that is not an emitter with the same
 * {@link StationFaultCode#TARGET_UNAVAILABLE}, because distinguishing them would let a client map
 * a hull's component layout by submitting commands at it.
 */
@CalledOn(ThreadRole.GAME)
public final class EwarModeHandler implements StationCommandHandler {

    private final ComponentRegistry registry;
    private final ComponentCommands commands;

    /**
     * @param registry where the emitter is looked up
     * @param commands the origin-gated mutation surface
     */
    public EwarModeHandler(ComponentRegistry registry, ComponentCommands commands) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.commands = Objects.requireNonNull(commands, "commands");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.EWAR_SET_MODE;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.EwarModePayload
                && target instanceof CommandTarget.OnComponent;
    }

    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        return emitter(command).isPresent()
                ? Optional.empty()
                : Optional.of(unavailable(command));
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        Optional<ComponentRecord> resolved = emitter(command);
        if (resolved.isEmpty()) {
            return Optional.of(unavailable(command));
        }
        ComponentRecord emitter = resolved.get();
        EwarMode mode = ((CommandPayload.EwarModePayload) command.envelope().payload()).mode();
        Optional<ComponentExtension> extension = emitter.extension();
        if (extension.isEmpty() || !(extension.get() instanceof EwarExtension ewar)) {
            return Optional.of(StationFault.of(
                    StationFaultCode.COMPONENT_UNAVAILABLE,
                    command.session().ship(),
                    command.session().station()));
        }
        if (!EwarTypes.modeSupported(emitter.typeId(), emitter.grade(), mode)) {
            // A light jammer is a noise jammer (Issue #271): it has no TARGETED mode. The emitter
            // exists and can still be set to a mode it has, so this is the component refusing, not
            // the target being unknown.
            return Optional.of(StationFault.of(
                    StationFaultCode.COMPONENT_UNAVAILABLE,
                    command.session().ship(),
                    command.session().station()));
        }
        if (ewar.mode() == mode) {
            // Already in the commanded mode. Acknowledging APPLIED without a mutation is honest
            // here: the desired state the operator asked for is the state the emitter is in, and
            // bumping a revision to say so would dirty the ship for nothing.
            return Optional.empty();
        }
        ComponentResult<ComponentRecord> updated = commands.update(
                ComponentCommandOrigin.SERVER,
                emitter.key(),
                emitter.ship(),
                emitter.revision(),
                emitter.health(),
                emitter.operatingState(),
                Optional.of(ewar.inMode(mode)),
                ComponentCause.EXPLICIT_MUTATION,
                command.tick());
        if (updated.isAvailable()) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(
                StationFaultCode.COMPONENT_UNAVAILABLE,
                command.session().ship(),
                command.session().station()));
    }

    private Optional<ComponentRecord> emitter(AdmittedCommand command) {
        ComponentKey key = ((CommandTarget.OnComponent) command.envelope().target()).component();
        Optional<ComponentRecord> record = registry.get(key, command.session().ship()).value();
        return record.filter(found -> EwarTypes.tuningOf(found.typeId()).isPresent());
    }

    private static StationFault unavailable(AdmittedCommand command) {
        return StationFault.of(
                StationFaultCode.TARGET_UNAVAILABLE,
                command.session().ship(),
                command.session().station());
    }
}
