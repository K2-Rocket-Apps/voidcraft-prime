package dev.voidcraft.domain.station;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerCommandOrigin;
import dev.voidcraft.domain.power.PowerCommands;
import dev.voidcraft.model.component.ComponentKey;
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
 * Applies {@code voidcraft:power.request_breaker} through the Issue #15 network.
 *
 * <p>This is the pipeline's action kind. A breaker throw does not coalesce: two throws in one
 * tick are two distinct requests about two distinct intentions, and collapsing them would lose
 * the one that mattered. That property lives on the kind, so nothing here has to enforce it.
 */
@CalledOn(ThreadRole.GAME)
public final class PowerBreakerHandler implements StationCommandHandler {

    private final ComponentRegistry components;
    private final PowerCommands power;

    /**
     * @param components the registry stage 9 resolves against
     * @param power the network's origin gate
     */
    public PowerBreakerHandler(ComponentRegistry components, PowerCommands power) {
        this.components = Objects.requireNonNull(components, "components");
        this.power = Objects.requireNonNull(power, "power");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.POWER_REQUEST_BREAKER;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.BreakerPayload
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
        ComponentKey breaker =
                ((CommandTarget.OnComponent) command.envelope().target()).component();
        boolean closed = ((CommandPayload.BreakerPayload) command.envelope().payload()).closed();
        PowerResult<Integer> result = power.setBreaker(
                PowerCommandOrigin.SERVER,
                command.envelope().ship(),
                command.session().actor(),
                breaker,
                closed,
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
