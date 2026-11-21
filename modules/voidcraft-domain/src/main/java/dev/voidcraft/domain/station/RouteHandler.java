package dev.voidcraft.domain.station;

import dev.voidcraft.domain.navigation.NavigationService;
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
 * Applies {@code voidcraft:nav.set_route} (Issue #42, ADR-0169 D6): the Helm confirming its ship's route to one
 * charted destination, or clearing it.
 *
 * <p>Who may is the pipeline's, before this runs: the seat's own session on this ship, NAVIGATION, which the Helm
 * role holds, and the seat's own lease, so of two officers at two Helm consoles only the one holding the Helm can
 * set the route; both can browse and compare. What is left here is the route's own. The server plans it again
 * from the ship's own charts at submission and at drain: a destination that does not exist, is not charted or has
 * no route is {@link StationFaultCode#TARGET_UNAVAILABLE}, one merged code so a refusal reveals nothing the charts do
 * not; a catalog revision or route that changed since the pilot reviewed it is {@link StationFaultCode#SUPERSEDED}.
 * Clearing a route that is not there is not a refusal. A seat can only route its own ship.
 */
@CalledOn(ThreadRole.GAME)
public final class RouteHandler implements StationCommandHandler {

    private final NavigationService navigation;

    /**
     * @param navigation the server's navigation
     */
    public RouteHandler(NavigationService navigation) {
        this.navigation = Objects.requireNonNull(navigation, "navigation");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.NAV_SET_ROUTE;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.RoutePayload && target instanceof CommandTarget.None;
    }

    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        if (!command.envelope().ship().ship().equals(command.session().ship())) {
            return Optional.of(fault(command, StationFaultCode.TARGET_UNAVAILABLE));
        }
        Optional<NavigationService.Confirmation> verdict = verdict(command);
        if (verdict.isEmpty()) {
            return Optional.empty();
        }
        if (verdict.get().superseded()) {
            return Optional.of(fault(command, StationFaultCode.SUPERSEDED));
        }
        return verdict.get().plan().isEmpty() ? Optional.of(fault(command, StationFaultCode.TARGET_UNAVAILABLE))
                : Optional.empty();
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        CommandPayload.RoutePayload payload = (CommandPayload.RoutePayload) command.envelope().payload();
        if (payload.destination().isEmpty()) {
            navigation.plans().clear(command.session().ship());
            return Optional.empty();
        }
        NavigationService.Confirmation verdict = verdict(command).orElseThrow();
        if (verdict.superseded()) {
            return Optional.of(fault(command, StationFaultCode.SUPERSEDED));
        }
        if (verdict.plan().isEmpty()) {
            return Optional.of(fault(command, StationFaultCode.TARGET_UNAVAILABLE));
        }
        if (!navigation.plans().confirm(verdict.plan().get(), command.tick().tick(),
                navigation.knowledge().revision(command.session().ship()))) {
            return Optional.of(fault(command, StationFaultCode.INSUFFICIENT_RESOURCE));
        }
        return Optional.empty();
    }

    private Optional<NavigationService.Confirmation> verdict(AdmittedCommand command) {
        CommandPayload.RoutePayload payload = (CommandPayload.RoutePayload) command.envelope().payload();
        return payload.destination().map(destination -> navigation.confirmation(command.session().ship(),
                destination, payload.preference(), payload.catalogRevision(), payload.routeDigest()));
    }

    private static StationFault fault(AdmittedCommand command, StationFaultCode code) {
        return StationFault.of(code, command.session().ship(), command.session().station());
    }
}
