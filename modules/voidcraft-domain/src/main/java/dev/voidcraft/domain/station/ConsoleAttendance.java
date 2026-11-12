package dev.voidcraft.domain.station;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Who sits at the consoles a claim would take (ADR-0137 D1): one rule, read by the claim handler that refuses a
 * yielding claim on an attended console, by the gateway that stands automation down for one, and by the readers that
 * tell the crew which consoles the computer could take.
 *
 * <p>A console is attended when any other session on the ship sits in a role holding one of the claimed domains: open,
 * or holding a lease. A crew member watching ENGAGE ALL fight (open, no lease) attends; so does a Conn pilot, whose
 * role holds every domain.
 *
 * <p><b>Cost.</b> One pass over the ship's sessions, which the protocol bounds.
 */
@CalledOn(ThreadRole.GAME)
public final class ConsoleAttendance {

    private ConsoleAttendance() {
    }

    /**
     * The domains a claim on a console takes: the console role's, less the claimant role's own.
     *
     * @param table the permissions
     * @param claimant the claiming role
     * @param console the console role
     * @return the domains, empty when there is nothing to claim
     */
    public static Set<CommandDomain> claimable(StationPermissions table, StationRole claimant, StationRole console) {
        Objects.requireNonNull(table, "table");
        Objects.requireNonNull(claimant, "claimant");
        Objects.requireNonNull(console, "console");
        Set<CommandDomain> domains = EnumSet.noneOf(CommandDomain.class);
        for (CommandDomain domain : table.commandRoles().getOrDefault(console, Set.of())) {
            if (!table.allows(claimant, domain)) {
                domains.add(domain);
            }
        }
        return domains;
    }

    /**
     * Every other session on a ship that sits at a console whose role holds one of the domains.
     *
     * @param protocol the station protocol
     * @param ship the ship
     * @param claimant the claiming session, never counted
     * @param domains the domains the claim would take
     * @return the attending sessions, in session order
     */
    public static List<StationSession> attending(StationProtocol protocol, ShipKey ship, SessionKey claimant,
            Set<CommandDomain> domains) {
        Objects.requireNonNull(protocol, "protocol");
        Objects.requireNonNull(claimant, "claimant");
        Objects.requireNonNull(domains, "domains");
        StationPermissions table = protocol.permissions();
        List<StationSession> attending = new ArrayList<>();
        for (StationSession seat : protocol.sessionsOf(ship)) {
            if (seat.key().equals(claimant)) {
                continue;
            }
            if (seat.state() != SessionState.OPEN && protocol.leaseOf(seat.key()).isEmpty()) {
                continue;
            }
            for (CommandDomain domain : table.commandRoles().getOrDefault(seat.role(), Set.of())) {
                if (domains.contains(domain)) {
                    attending.add(seat);
                    break;
                }
            }
        }
        return List.copyOf(attending);
    }
}
