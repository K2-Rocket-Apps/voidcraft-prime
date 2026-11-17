package dev.voidcraft.domain.station;

import dev.voidcraft.domain.automation.EngagementOrders;
import dev.voidcraft.model.ship.ShipKey;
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
 * Applies {@code voidcraft:weapon.set_engage_all} (ADR-0087): records the seat's ENGAGE ALL order for
 * the engagement automation to act on after this drain.
 *
 * <p>Everything that decides whether a seat may order it is the pipeline's, before this runs: the
 * seat's own session on this ship (stage 1), WEAPONS permission, which only Tactical holds (stage 6),
 * and the seat's own control lease (stage 6). What is left here is that the order names the seat's own
 * ship and no other: a seat can never engage, or disengage, somebody else's hull. The order carries the
 * seat and its actor, so the automation takes this seat's lease and acts in its name.
 */
@CalledOn(ThreadRole.GAME)
public final class EngageAllHandler implements StationCommandHandler {

    private final EngagementOrders orders;

    /**
     * @param orders where applied orders wait for the automation
     */
    public EngageAllHandler(EngagementOrders orders) {
        this.orders = Objects.requireNonNull(orders, "orders");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.WEAPON_SET_ENGAGE_ALL;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return (payload instanceof CommandPayload.EngageAllPayload
                || payload instanceof CommandPayload.EngageAllNullstarTogglePayload)
                && target instanceof CommandTarget.OnShip;
    }

    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        ShipKey named = ((CommandTarget.OnShip) command.envelope().target()).ship();
        return named.equals(command.session().ship()) && named.equals(command.envelope().ship().ship())
                ? Optional.empty()
                : Optional.of(unavailable(command));
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        CommandPayload.EngageAllPayload payload = (CommandPayload.EngageAllPayload) command.envelope().payload();
        boolean recorded = orders.submit(new EngagementOrders.EngagementOrder(
                command.envelope().ship(),
                payload.engage(),
                payload.rules(),
                command.session().actor(),
                Optional.of(command.session().key()),
                Optional.of(command.session().station()),
                command.tick()));
        return recorded
                ? Optional.empty()
                : Optional.of(StationFault.of(StationFaultCode.RATE_LIMITED,
                        command.session().ship(), command.session().station()));
    }

    /** Whether ENGAGE ALL currently holds the Tactical role for this ship. */
    boolean acceptsWatcher(ShipKey ship) {
        return orders.engaging(ship);
    }

    /** Apply the narrowly scoped opt-in from an authenticated, authorized watching seat. */
    Optional<StationFault> toggleNullstar(dev.voidcraft.model.station.CommandEnvelope envelope,
            dev.voidcraft.model.station.StationSession session) {
        ShipKey named = ((CommandTarget.OnShip) envelope.target()).ship();
        if (!named.equals(session.ship()) || !named.equals(envelope.ship().ship())) {
            return Optional.of(StationFault.of(StationFaultCode.TARGET_UNAVAILABLE, session.ship(), session.station()));
        }
        return orders.toggleNullstar(named) ? Optional.empty()
                : Optional.of(StationFault.of(StationFaultCode.RATE_LIMITED, session.ship(), session.station()));
    }

    private static StationFault unavailable(AdmittedCommand command) {
        return StationFault.of(
                StationFaultCode.TARGET_UNAVAILABLE, command.session().ship(), command.session().station());
    }
}
