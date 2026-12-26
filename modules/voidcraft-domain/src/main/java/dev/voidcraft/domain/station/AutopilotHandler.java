package dev.voidcraft.domain.station;

import dev.voidcraft.domain.helm.HelmCommandOrigin;
import dev.voidcraft.domain.helm.HelmCommands;
import dev.voidcraft.domain.navigation.NavigableContacts;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.ObserverDirectory;
import dev.voidcraft.model.helm.AutopilotOrder;
import dev.voidcraft.model.helm.AutopilotTarget;
import dev.voidcraft.model.helm.HelmResult;
import dev.voidcraft.model.sensor.ContactToken;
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
 * Applies {@code voidcraft:nav.set_autopilot}: off, hold, go to a waypoint, approach or follow
 * (Issue #283, ADR-0077).
 *
 * <p>The first NAVIGATION kind, and the Helm already holds that domain, so stage 6 needs nothing new;
 * the Helm session then checks that the lease is the one flight control is bound to, exactly as it
 * does for the stick. An autopilot is only ever engaged by the Helm's own leaseholder.
 *
 * <p>{@code APPROACH} and {@code FOLLOW} fly relative to the <i>submitting seat's</i> navigation
 * target, which stage 9 resolves from that seat's own knowledge: a seat with nothing selected, or
 * a selection it can no longer navigate by, is refused {@link StationFaultCode#TARGET_UNAVAILABLE}
 * — the same merged answer every targeting refusal gives, so it probes nothing. The order carries
 * no target of its own; the handler pairs the seat with its token, and the autopilot asks that seat
 * every tick.
 */
@CalledOn(ThreadRole.GAME)
public final class AutopilotHandler implements StationCommandHandler {

    private final HelmCommands helm;
    private final ObserverDirectory observers;
    private final NavigableContacts contacts;

    /**
     * @param helm the Helm origin gate
     * @param observers how a seated session becomes the seat whose knowledge it holds
     * @param contacts which of a seat's contacts it can navigate by, and its selection
     */
    public AutopilotHandler(HelmCommands helm, ObserverDirectory observers, NavigableContacts contacts) {
        this.helm = Objects.requireNonNull(helm, "helm");
        this.observers = Objects.requireNonNull(observers, "observers");
        this.contacts = Objects.requireNonNull(contacts, "contacts");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.NAV_SET_AUTOPILOT;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.AutopilotPayload && target instanceof CommandTarget.None;
    }

    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        if (!orderOf(command).mode().needsTarget()) {
            return Optional.empty();
        }
        return targetOf(command).isPresent() ? Optional.empty() : Optional.of(unavailable(command));
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        AutopilotOrder order = orderOf(command);
        if (order.mode() == dev.voidcraft.model.helm.AutopilotMode.INTERCEPT) {
            // ADR-0181: an interception flies the aim an accepted orbit entry solved; on its own it has nothing to fly.
            return Optional.of(StationFault.of(
                    StationFaultCode.WRONG_CONTEXT, command.session().ship(), command.session().station()));
        }
        Optional<AutopilotTarget> target = Optional.empty();
        if (order.mode().needsTarget()) {
            target = targetOf(command);
            if (target.isEmpty()) {
                return Optional.of(unavailable(command));
            }
        }
        HelmResult<AutopilotOrder> result = helm.orderAutopilot(
                HelmCommandOrigin.SERVER,
                command.envelope().ship(),
                command.session().actor(),
                command.lease().id(),
                order,
                target,
                command.tick());
        if (result.isAvailable()) {
            return Optional.empty();
        }
        return Optional.of(StationFault.of(
                HelmFaultTranslation.translate(result.fault().orElseThrow().code()),
                command.session().ship(),
                command.session().station()));
    }

    private static AutopilotOrder orderOf(AdmittedCommand command) {
        return ((CommandPayload.AutopilotPayload) command.envelope().payload()).order();
    }

    private Optional<AutopilotTarget> targetOf(AdmittedCommand command) {
        Optional<ObserverContext> seat = observers.observerFor(command.session());
        if (seat.isEmpty()) {
            return Optional.empty();
        }
        Optional<ContactToken> selected = contacts.selected(seat.get().id())
                .filter(token -> contacts.resolve(seat.get().id(), token).isPresent());
        return selected.map(token -> new AutopilotTarget(seat.get().id(), token));
    }

    private static StationFault unavailable(AdmittedCommand command) {
        return StationFault.of(
                StationFaultCode.TARGET_UNAVAILABLE, command.session().ship(), command.session().station());
    }
}
