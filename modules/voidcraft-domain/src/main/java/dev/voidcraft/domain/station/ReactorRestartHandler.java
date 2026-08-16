package dev.voidcraft.domain.station;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerCommandOrigin;
import dev.voidcraft.domain.power.ReactorCommands;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerResult;
import dev.voidcraft.model.power.ReactorMode;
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
 * Applies {@code voidcraft:reactor.restart} through the Issue #17 reactor.
 *
 * <p>{@link ReactorCommands#restart} refuses the request when thermal state has not cooled enough
 * to admit it; that refusal surfaces here as {@link StationFaultCode#COMPONENT_UNAVAILABLE} through
 * {@link PowerFaultTranslation}, so Engineering sees "not ready" rather than a silent no-op.
 */
@CalledOn(ThreadRole.GAME)
public final class ReactorRestartHandler implements StationCommandHandler {

    private final ComponentRegistry components;
    private final ReactorCommands reactor;

    /**
     * @param components the registry stage 9 resolves against
     * @param reactor the reactor's origin gate
     */
    public ReactorRestartHandler(ComponentRegistry components, ReactorCommands reactor) {
        this.components = Objects.requireNonNull(components, "components");
        this.reactor = Objects.requireNonNull(reactor, "reactor");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.REACTOR_RESTART;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.ReactorRestartPayload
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
        ComponentKey reactorComponent =
                ((CommandTarget.OnComponent) command.envelope().target()).component();
        PowerResult<ReactorMode> result = reactor.restart(
                PowerCommandOrigin.SERVER,
                command.envelope().ship(),
                command.session().actor(),
                reactorComponent,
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
