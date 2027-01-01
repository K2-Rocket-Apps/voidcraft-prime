package dev.voidcraft.domain.station;

import dev.voidcraft.domain.component.ComponentCommandOrigin;
import dev.voidcraft.domain.component.ComponentCommands;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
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
 * Applies {@code voidcraft:sensor.set_fire_control_mode} to one fire-control array (ADR-0192, plan 3.9 R3).
 *
 * <p>The fire-control array serves the guns, so the trade its mode makes (reach against cone against heat and
 * noise) is Tactical's to make, as {@link SensorModeHandler} makes it Science's for every other array. Stage 9 refuses
 * anything that is not a fire-control array on the commanding ship with {@link StationFaultCode#TARGET_UNAVAILABLE},
 * the same answer a missing component gets, so a WEAPONS seat cannot run Science's arrays through this command and
 * cannot map another ship's components by submitting at them.
 */
@CalledOn(ThreadRole.GAME)
public final class FireControlModeHandler implements StationCommandHandler {

    private final ComponentRegistry registry;
    private final ComponentCommands commands;

    /**
     * @param registry the authoritative component registry
     * @param commands the mutation surface, which refuses a CLIENT origin
     */
    public FireControlModeHandler(ComponentRegistry registry, ComponentCommands commands) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.commands = Objects.requireNonNull(commands, "commands");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.SENSOR_SET_FIRE_CONTROL_MODE;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.SensorModePayload
                && target instanceof CommandTarget.OnComponent;
    }

    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        return array(command).isPresent()
                ? Optional.empty()
                : Optional.of(StationFault.of(
                        StationFaultCode.TARGET_UNAVAILABLE,
                        command.session().ship(),
                        command.session().station()));
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        Optional<ComponentRecord> resolved = array(command);
        if (resolved.isEmpty()) {
            return Optional.of(StationFault.of(
                    StationFaultCode.TARGET_UNAVAILABLE,
                    command.session().ship(),
                    command.session().station()));
        }
        ComponentRecord array = resolved.get();
        SensorMode mode = ((CommandPayload.SensorModePayload) command.envelope().payload()).mode();
        Optional<ComponentExtension> extension = array.extension();
        if (extension.isEmpty() || !(extension.get() instanceof SensorExtension sensor)) {
            return Optional.of(StationFault.of(
                    StationFaultCode.COMPONENT_UNAVAILABLE,
                    command.session().ship(),
                    command.session().station()));
        }
        if (sensor.mode() == mode) {
            // Already in the commanded mode. Returning empty would acknowledge APPLIED without a
            // mutation, which is honest here: the desired state the operator asked for is the
            // state the array is in, and bumping a revision to say so would dirty the ship for
            // nothing.
            return Optional.empty();
        }
        ComponentResult<ComponentRecord> updated = commands.update(
                ComponentCommandOrigin.SERVER,
                array.key(),
                array.ship(),
                array.revision(),
                array.health(),
                array.operatingState(),
                Optional.of(sensor.inMode(mode)),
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

    private Optional<ComponentRecord> array(AdmittedCommand command) {
        ComponentKey key = ((CommandTarget.OnComponent) command.envelope().target()).component();
        Optional<ComponentRecord> record = registry.get(key, command.session().ship()).value();
        return record.filter(found -> SensorTypes.firesControl(found.typeId()));
    }
}
