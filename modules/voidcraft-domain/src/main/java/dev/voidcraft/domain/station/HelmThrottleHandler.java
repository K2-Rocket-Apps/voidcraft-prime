package dev.voidcraft.domain.station;

import dev.voidcraft.domain.helm.HelmCommandOrigin;
import dev.voidcraft.domain.helm.HelmCommands;
import dev.voidcraft.model.helm.HelmResult;
import dev.voidcraft.model.helm.HelmThrottle;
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
 * Applies {@code voidcraft:helm.set_throttle}: the Helm's throttle lever, set outright or stepped
 * (Issue #283, ADR-0077).
 *
 * <p>Like {@link HelmIntentHandler} it re-validates nothing the pipeline already decided; the
 * Helm session still checks that the lease the command was admitted under is the one flight control
 * is bound to, so a second Helm console on the hull cannot move a lever it does not hold. A step is
 * applied against the lever as it stands when the command drains, which is why the kind is an
 * action: two steps in one tick are both applied, in the order they were pressed.
 */
@CalledOn(ThreadRole.GAME)
public final class HelmThrottleHandler implements StationCommandHandler {

    private final HelmCommands helm;

    /**
     * @param helm the Helm origin gate
     */
    public HelmThrottleHandler(HelmCommands helm) {
        this.helm = Objects.requireNonNull(helm, "helm");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.HELM_SET_THROTTLE;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.HelmThrottlePayload && target instanceof CommandTarget.None;
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        CommandPayload.HelmThrottlePayload payload =
                (CommandPayload.HelmThrottlePayload) command.envelope().payload();
        HelmThrottle next = payload.relative()
                ? helm.throttleOf(command.envelope().ship().ship()).stepped(payload.permille())
                : new HelmThrottle(payload.permille());
        HelmResult<HelmThrottle> result = helm.setThrottle(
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
