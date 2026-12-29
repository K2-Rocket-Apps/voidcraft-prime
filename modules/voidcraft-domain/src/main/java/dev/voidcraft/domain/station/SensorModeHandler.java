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
 * Applies {@code voidcraft:sensor.set_mode} to one physical sensor array.
 *
 * <p>Science's control, and the only one this issue gives them over the hardware. A mode is the
 * trade between reach, coverage, heat, and how loudly the ship is announcing itself, so commanding
 * it is a real decision with a real cost — and it is per array, because a crew that wants one dish
 * surveying a bearing while another keeps watch is making exactly that trade.
 *
 * <p>The pipeline has already proved role, lease, rate, and context. What is left is stage 9 —
 * does this component exist, on this ship, and is it a sensor array — and stage 10, the mutation.
 * Stage 9 reports a missing component and a component that is not a sensor with the same
 * {@link StationFaultCode#TARGET_UNAVAILABLE}, because distinguishing them would let a client map
 * another ship's component layout by submitting commands at it.
 */
@CalledOn(ThreadRole.GAME)
public final class SensorModeHandler implements StationCommandHandler {

    private final ComponentRegistry registry;
    private final ComponentCommands commands;
    private final java.util.function.Consumer<ComponentKey> reclaim;

    /**
     * @param registry the authoritative component registry
     * @param commands the mutation surface, which refuses a CLIENT origin
     */
    public SensorModeHandler(ComponentRegistry registry, ComponentCommands commands) {
        this(registry, commands, array -> { });
    }

    /** Successful Science orders take priority over a temporary Tactical focus, even in the same mode. */
    public SensorModeHandler(ComponentRegistry registry, ComponentCommands commands,
            java.util.function.Consumer<ComponentKey> reclaim) {
        this.reclaim = Objects.requireNonNull(reclaim, "reclaim");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.commands = Objects.requireNonNull(commands, "commands");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.SENSOR_SET_MODE;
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
            reclaim.accept(array.key());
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
            reclaim.accept(array.key());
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
        // ADR-0192: a fire-control array's mode is Tactical's, through FireControlModeHandler; to Science it is not
        // an array this command can address, refused exactly as a component that is not a sensor is.
        return record.filter(found -> SensorTypes.tuningOf(found.typeId()).isPresent()
                && !SensorTypes.firesControl(found.typeId()));
    }
}
