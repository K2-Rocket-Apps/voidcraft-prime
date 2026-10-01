package dev.voidcraft.domain.station;

import dev.voidcraft.domain.helm.HelmCommandOrigin;
import dev.voidcraft.domain.helm.HelmCommands;
import dev.voidcraft.model.helm.HelmResult;
import dev.voidcraft.model.power.PowerDistribution;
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
 * Applies {@code voidcraft:helm.set_power_distribution}: one family set and the other two rebalanced, or every
 * family put back to balanced (task #35, ADR-0098).
 *
 * <p>As {@link HelmThrottleHandler} does, it re-validates nothing the pipeline already decided; the Helm session
 * still checks that the lease the command was admitted under is the one flight control is bound to. The new
 * distribution is worked out from the one in force when the command drains, which is why the kind is an action:
 * two moves in one tick are both applied, in the order they were made.
 */
@CalledOn(ThreadRole.GAME)
public final class HelmPowerDistributionHandler implements StationCommandHandler {

    private final HelmCommands helm;

    /**
     * @param helm the Helm origin gate
     */
    public HelmPowerDistributionHandler(HelmCommands helm) {
        this.helm = Objects.requireNonNull(helm, "helm");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.HELM_SET_POWER_DISTRIBUTION;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.PowerDistributionPayload && target instanceof CommandTarget.None;
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        CommandPayload.PowerDistributionPayload payload =
                (CommandPayload.PowerDistributionPayload) command.envelope().payload();
        PowerDistribution next = payload.family()
                .map(family -> helm.distributionOf(command.envelope().ship().ship()).with(family, payload.pips()))
                .orElse(PowerDistribution.BALANCED);
        HelmResult<PowerDistribution> result = helm.setPowerDistribution(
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
