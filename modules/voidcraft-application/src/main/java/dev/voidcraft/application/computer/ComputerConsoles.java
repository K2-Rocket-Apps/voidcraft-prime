package dev.voidcraft.application.computer;

import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.domain.station.ConsoleAttendance;
import dev.voidcraft.domain.station.ConsoleClaims;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Which consoles a computer role's session could take, and who has each one (ADR-0137 D3): what the Computer Station's
 * panel shows beside its take and hand-back keys, and what Lumen reads before it asks to take one. It reads the same
 * facts the claim handler decides on — the role table, the claims and who sits where — and decides nothing itself.
 */
@CalledOn(ThreadRole.GAME)
public final class ComputerConsoles {

    /**
     * The console roles offered, in the order a crew reads them. The Transporter, Defense and Automation consoles
     * hold domains no bridge console does, so without them the computer could carry out none of their orders from
     * its own seat.
     */
    public static final List<StationRole> OFFERED = List.of(StationRoles.HELM, StationRoles.TACTICAL,
            StationRoles.OPERATIONS, StationRoles.ENGINEERING, StationRoles.SCIENCE, StationRoles.DAMAGE_CONTROL,
            StationRoles.TRANSPORTER, StationRoles.DEFENSE, StationRoles.AUTOMATION);

    /** Who has a console's controls. */
    public enum State {
        /** Nobody: the computer may take it. */
        FREE,
        /** A crew member sits at a console holding its domains: ask them. */
        CREWED,
        /** Automation (ENGAGE ALL, a kept course) holds it; taking it stands that automation down. */
        AUTOMATION,
        /** This session holds it. */
        YOURS,
        /** The Captain has claimed it. */
        CAPTAIN,
        /** Another Computer Station or link holds it. */
        ANOTHER_COMPUTER
    }

    /**
     * One console role as the claimant sees it.
     *
     * @param role the console role
     * @param domains the domains a claim on it would take
     * @param state who has them
     * @param consoles how many consoles of that role the ship carries (a claim does not need one)
     */
    public record Console(StationRole role, Set<CommandDomain> domains, State state, int consoles) {

        public Console {
            Objects.requireNonNull(role, "role");
            domains = Set.copyOf(domains);
            Objects.requireNonNull(state, "state");
        }
    }

    private final StationGateway gateway;

    /**
     * @param gateway the station gateway
     */
    public ComputerConsoles(StationGateway gateway) {
        this.gateway = Objects.requireNonNull(gateway, "gateway");
    }

    /**
     * Every offered console role, for a session of a computer role.
     *
     * @param claimant the session
     * @return the consoles, empty when the session is not live or its role is not a computer role
     */
    public List<Console> of(SessionKey claimant) {
        Objects.requireNonNull(claimant, "claimant");
        Optional<StationSession> session = gateway.session(claimant);
        if (session.isEmpty()) {
            return List.of();
        }
        StationPermissions table = gateway.permissions();
        StationRole role = session.orElseThrow().role();
        if (!table.claimsUnattended(role)) {
            return List.of();
        }
        ShipKey ship = session.orElseThrow().ship();
        List<ConsoleClaims.Claim> claims = gateway.claimsOn(ship);
        List<StationDescriptor> stations = gateway.stationsOf(ship);
        List<Console> consoles = new ArrayList<>();
        for (StationRole console : OFFERED) {
            Set<CommandDomain> domains = ConsoleAttendance.claimable(table, role, console);
            if (domains.isEmpty()) {
                continue;
            }
            int count = (int) stations.stream().filter(station -> station.role().equals(console)).count();
            consoles.add(new Console(console, domains, stateOf(ship, claimant, domains, claims), count));
        }
        return List.copyOf(consoles);
    }

    private State stateOf(ShipKey ship, SessionKey claimant, Set<CommandDomain> domains,
            List<ConsoleClaims.Claim> claims) {
        Set<CommandDomain> mine = EnumSet.noneOf(CommandDomain.class);
        for (ConsoleClaims.Claim claim : claims) {
            if (!domains.contains(claim.domain())) {
                continue;
            }
            if (claim.holder().equals(claimant)) {
                mine.add(claim.domain());
            } else {
                return claim.yielding() ? State.ANOTHER_COMPUTER : State.CAPTAIN;
            }
        }
        if (!mine.isEmpty()) {
            return State.YOURS;
        }
        boolean automation = false;
        for (StationSession seat : gateway.attending(ship, claimant, domains)) {
            if (!gateway.yieldingSeat(seat.key())) {
                return State.CREWED;
            }
            automation = true;
        }
        return automation ? State.AUTOMATION : State.FREE;
    }
}
