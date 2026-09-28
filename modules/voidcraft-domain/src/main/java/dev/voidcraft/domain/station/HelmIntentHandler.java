package dev.voidcraft.domain.station;

import dev.voidcraft.domain.helm.HelmCommandOrigin;
import dev.voidcraft.domain.helm.HelmCommands;
import dev.voidcraft.model.helm.HelmFaultCode;
import dev.voidcraft.model.helm.HelmResult;
import dev.voidcraft.model.helm.HelmIntent;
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
 * Applies {@code voidcraft:helm.set_intent} through the existing Issue #13 Helm session.
 *
 * <p>The handler does not re-validate identity, lease, or rate: the shared pipeline did all of
 * that, and duplicating it here is how two answers to the same question start to diverge. What it
 * does own is the subsystem's own refusals — an unloaded ship, a superseded epoch, an intent the
 * flight surface will not take — mapped onto the ADR-0002 taxonomy so the operator gets one
 * vocabulary rather than two.
 *
 * <p>The origin passed downstream is {@code SERVER} because the request has, by this point,
 * already come through the authoritative station pipeline. That is a statement about the path,
 * not about the operator: exactly the same path carries an automation actor's intent.
 */
@CalledOn(ThreadRole.GAME)
public final class HelmIntentHandler implements StationCommandHandler {

    private final HelmCommands helm;

    /**
     * @param helm the Helm origin gate
     */
    public HelmIntentHandler(HelmCommands helm) {
        this.helm = Objects.requireNonNull(helm, "helm");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.HELM_SET_INTENT;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.HelmIntentPayload
                && target instanceof CommandTarget.None;
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        HelmIntent intent = ((CommandPayload.HelmIntentPayload) command.envelope().payload()).intent();
        HelmResult<HelmIntent> result = helm.submitIntent(
                HelmCommandOrigin.SERVER,
                command.envelope().ship(),
                command.session().actor(),
                command.lease().id(),
                command.envelope().sequence(),
                intent,
                command.tick());
        if (result.isAvailable()) {
            return Optional.empty();
        }
        HelmFaultCode code = result.fault().orElseThrow().code();
        return Optional.of(StationFault.of(
                HelmFaultTranslation.translate(code), command.session().ship(), command.session().station()));
    }
}
