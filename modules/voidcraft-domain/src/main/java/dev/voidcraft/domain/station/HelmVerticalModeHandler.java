package dev.voidcraft.domain.station;

import dev.voidcraft.domain.helm.HelmCommandOrigin;
import dev.voidcraft.domain.helm.HelmCommands;
import dev.voidcraft.model.helm.HelmResult;
import dev.voidcraft.model.helm.HoverVertical;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Objects;
import java.util.Optional;

/**
 * Applies {@code voidcraft:helm.set_vertical_mode}: whether hover's Up and Down fly at FULL power or the FINE
 * 10 m/s hover (ADR-0064 Amendment 1).
 *
 * <p>As {@link HelmThrottleHandler} does, it re-validates nothing the pipeline already decided, and the Helm session
 * checks the lease is the one flight control is bound to. A toggle is applied against the mode as it stands when the
 * command drains.
 */
@CalledOn(ThreadRole.GAME)
public final class HelmVerticalModeHandler implements StationCommandHandler {

    private final HelmCommands helm;

    /**
     * @param helm the Helm origin gate
     */
    public HelmVerticalModeHandler(HelmCommands helm) {
        this.helm = Objects.requireNonNull(helm, "helm");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.HELM_SET_VERTICAL_MODE;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.HelmVerticalPayload && target instanceof CommandTarget.None;
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        CommandPayload.HelmVerticalPayload payload =
                (CommandPayload.HelmVerticalPayload) command.envelope().payload();
        HoverVertical next = payload.mode()
                .orElseGet(() -> helm.verticalOf(command.envelope().ship().ship()).toggled());
        HelmResult<HoverVertical> result = helm.setVertical(
                HelmCommandOrigin.SERVER,
                command.envelope().ship(),
                command.session().actor(),
                command.lease().id(),
                next,
                command.tick());
        if (result.isAvailable()) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(
                HelmFaultTranslation.translate(result.fault().orElseThrow().code()),
                command.session().ship(),
                command.session().station()));
    }
}
