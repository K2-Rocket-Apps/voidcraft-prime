package dev.voidcraft.domain.station;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.firecontrol.SeatAim;
import dev.voidcraft.domain.launcher.LauncherCommandOrigin;
import dev.voidcraft.domain.launcher.LauncherSystem;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.launcher.LauncherResult;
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
 * Applies {@code voidcraft:launcher.request_launch}. Validates and commits the launch's resource
 * cost synchronously; the actual projectile spawn happens later this tick in
 * {@link LauncherSystem#resolveLaunches}, using the freshest ship frame.
 *
 * <p>Mirrors {@link WeaponFireHandler} exactly: stage 9 resolves the mount against the registry
 * the same way, and stage 10 lets {@link LauncherSystem} decide whether that mount can actually
 * launch.
 */
@CalledOn(ThreadRole.GAME)
public final class LauncherFireHandler implements StationCommandHandler {

    private final ComponentRegistry components;
    private final LauncherSystem launchers;
    private final FireCommandObserver observer;
    private final SeatAim aim;

    /**
     * @param components the registry stage 9 resolves against
     * @param launchers the authoritative launcher system
     */
    public LauncherFireHandler(ComponentRegistry components, LauncherSystem launchers) {
        this(components, launchers, FireCommandObserver.NONE);
    }

    /**
     * @param components the registry stage 9 resolves against
     * @param launchers the authoritative launcher system
     * @param observer told the launcher system's own answer to every command, with its detail
     */
    public LauncherFireHandler(
            ComponentRegistry components, LauncherSystem launchers, FireCommandObserver observer) {
        this(components, launchers, observer, SeatAim.NONE);
    }

    /** The same server solution as bank fire, restricted to the seat and target of this press. */
    public LauncherFireHandler(ComponentRegistry components, LauncherSystem launchers,
            FireCommandObserver observer, SeatAim aim) {
        this.aim = Objects.requireNonNull(aim, "aim");
        this.components = Objects.requireNonNull(components, "components");
        this.launchers = Objects.requireNonNull(launchers, "launchers");
        this.observer = Objects.requireNonNull(observer, "observer");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.LAUNCHER_REQUEST_LAUNCH;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.LauncherFireRequestPayload
                && target instanceof CommandTarget.OnComponent;
    }

    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        ComponentKey launcher = ((CommandTarget.OnComponent) command.envelope().target()).component();
        return components.get(launcher, command.session().ship()).isAvailable()
                ? Optional.empty()
                : Optional.of(StationFault.of(
                        StationFaultCode.TARGET_UNAVAILABLE,
                        command.session().ship(),
                        command.session().station()));
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        ComponentKey launcher = ((CommandTarget.OnComponent) command.envelope().target()).component();
        var payload = (CommandPayload.LauncherFireRequestPayload) command.envelope().payload();
        Optional<SeatAim.Target> selected = payload.target().flatMap(target -> aim.designated(
                        command.session(), command.envelope().ship(), command.tick())
                .filter(held -> held.ship().equals(target.ship())));
        if (selected.isEmpty() && aim.requiresSolution(command.session(), command.envelope().ship())) {
            return Optional.of(StationFault.of(StationFaultCode.TARGET_UNAVAILABLE,
                    command.session().ship(), command.session().station()));
        }
        LauncherResult<Void> result = launchers.requestLaunch(
                LauncherCommandOrigin.SERVER, command.envelope().ship(), launcher,
                payload.target(), payload.aimDirectionModel(), selected.flatMap(SeatAim.Target::guidanceAim),
                StationAttackPrincipal.from(command),
                command.envelope().sequence(),
                command.tick());
        observer.onLaunchCommand(command.session().key(), command.envelope().sequence(),
                command.envelope().ship().ship(), launcher, payload.target(), result.fault(), command.tick());
        if (result.isAvailable()) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(
                LauncherFaultTranslation.translate(result.fault().orElseThrow().code()),
                command.session().ship(),
                command.session().station()));
    }
}
