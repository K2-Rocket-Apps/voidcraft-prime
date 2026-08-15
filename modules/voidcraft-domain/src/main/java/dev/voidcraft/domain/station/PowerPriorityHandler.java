package dev.voidcraft.domain.station;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerAllocationCommands;
import dev.voidcraft.domain.power.PowerCommandOrigin;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.power.PowerResult;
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
 * Applies {@code voidcraft:power.set_priority} through the Issue #16 allocator.
 *
 * <p>This is Engineering's half of the migration, and it is the second real consumer that keeps
 * the shared pipeline honest: a protocol proved by one subsystem is a protocol shaped around that
 * subsystem.
 *
 * <p>Stage 9 resolves the component against the registry, and stage 10 lets the allocator decide
 * whether that component is a load. Both a component that does not exist and a component the
 * actor could not know about return {@link StationFaultCode#TARGET_UNAVAILABLE}, which is why
 * this handler never reports "no such component" distinctly.
 */
@CalledOn(ThreadRole.GAME)
public final class PowerPriorityHandler implements StationCommandHandler {

    private final ComponentRegistry components;
    private final PowerAllocationCommands allocation;

    /**
     * @param components the registry stage 9 resolves against
     * @param allocation the allocator's origin gate
     */
    public PowerPriorityHandler(ComponentRegistry components, PowerAllocationCommands allocation) {
        this.components = Objects.requireNonNull(components, "components");
        this.allocation = Objects.requireNonNull(allocation, "allocation");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.POWER_SET_PRIORITY;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.PowerPriorityPayload
                && target instanceof CommandTarget.OnComponent;
    }

    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        ComponentKey component =
                ((CommandTarget.OnComponent) command.envelope().target()).component();
        return components.get(component, command.session().ship()).isAvailable()
                ? Optional.empty()
                : Optional.of(StationFault.of(
                        StationFaultCode.TARGET_UNAVAILABLE,
                        command.session().ship(),
                        command.session().station()));
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        ComponentKey component =
                ((CommandTarget.OnComponent) command.envelope().target()).component();
        PowerPriority priority =
                ((CommandPayload.PowerPriorityPayload) command.envelope().payload()).priority();
        PowerResult<PowerPriority> result = allocation.setPriority(
                PowerCommandOrigin.SERVER,
                command.envelope().ship(),
                command.session().actor(),
                component,
                priority,
                command.envelope().sequence(),
                command.tick());
        if (result.isAvailable()) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(
                PowerFaultTranslation.translate(result.fault().orElseThrow().code()),
                command.session().ship(),
                command.session().station()));
    }
}
