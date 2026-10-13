package dev.voidcraft.domain.station;

import dev.voidcraft.domain.power.PowerSwitchAuthority;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationSession;
import java.util.Objects;
import java.util.Optional;

/**
 * Answers the Issue #14 power-switch entitlement from real crew state.
 *
 * <p>{@link PowerSwitchAuthority} said of itself: "Issue #18 owns the real crew/station model;
 * until then the composition root supplies this predicate." This is that replacement. An actor
 * may switch a ship's breakers when they hold an open session on that ship, in a role the
 * permission table grants {@link CommandDomain#POWER}, with a live lease at that station.
 *
 * <p>It exists for callers that still reach {@code PowerCommands} directly with a CLIENT origin.
 * The station pipeline itself does not consult it — by the time a handler runs, the same three
 * facts have already been established by stages 1, 6, and 7 — so this is a backstop for the
 * un-migrated path rather than a second copy of the pipeline.
 */
public final class StationSwitchAuthority implements PowerSwitchAuthority {

    private final StationProtocol protocol;

    /**
     * @param protocol the session and lease authority
     */
    public StationSwitchAuthority(StationProtocol protocol) {
        this.protocol = Objects.requireNonNull(protocol, "protocol");
    }

    @Override
    public boolean maySwitch(ActorKey actor, ShipKey ship) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(ship, "ship");
        for (StationSession session : protocol.sessionsOf(ship)) {
            if (session.state() != SessionState.OPEN
                    || !session.actor().equals(actor)
                    || !protocol.permissions().allows(session.role(), CommandDomain.POWER)
                    || !protocol.admitted(session)) {
                continue;
            }
            Optional<ControlLease> lease = protocol.leaseOf(session.key());
            if (lease.isPresent() && lease.get().station().equals(session.station())) {
                return true;
            }
        }
        return false;
    }
}
