package dev.voidcraft.application.computer;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.computer.ComputerStatus;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationRole;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Who is asking the ship's computer, resolved by the server from the authenticated sender alone (ADR-0136 D4).
 *
 * <p>Nothing here comes from a packet: the actor is the transport's authenticated player, the ship is the one their
 * live station session is on or the one Valkyrien Skies says carries them, and the seat is their own live physical
 * session. A caller is resolved afresh for every call, so a seat given up, a lease lost or a core destroyed takes
 * effect on the next one.
 *
 * @param actor the authenticated player
 * @param name their player name, for an announcement's speaker
 * @param ship the ship they are on, empty when the server places them on none
 * @param computer that ship's computer, {@link ComputerStatus#NO_CORE} when on none
 * @param seat their live station session, empty when they hold none
 */
public record LumenCaller(ActorKey actor, String name, Optional<ShipKey> ship, ComputerStatus computer,
        Optional<Seat> seat) {

    public LumenCaller {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(computer, "computer");
        Objects.requireNonNull(seat, "seat");
        if (seat.isPresent() && ship.isEmpty()) {
            throw new IllegalArgumentException("a seated caller is on the ship their seat is on");
        }
    }

    /**
     * A player the server places on no ship.
     *
     * @param actor the player
     * @param name their name
     * @return the caller
     */
    public static LumenCaller notAboard(ActorKey actor, String name) {
        return new LumenCaller(actor, name, Optional.empty(), ComputerStatus.NO_CORE, Optional.empty());
    }

    /**
     * The domains the caller's seat holds now, by role and by the Captain's claims.
     *
     * @return the domains, empty when not seated
     */
    public Set<CommandDomain> domains() {
        return seat.map(Seat::domains).orElse(Set.of());
    }

    /**
     * One live station session.
     *
     * @param session the player's physical session
     * @param station the station it is bound to
     * @param role that station's role
     * @param domains what the role grants plus what the session holds by claim (ADR-0132)
     */
    public record Seat(SessionKey session, StationId station, StationRole role, Set<CommandDomain> domains) {

        public Seat {
            Objects.requireNonNull(session, "session");
            Objects.requireNonNull(station, "station");
            Objects.requireNonNull(role, "role");
            Objects.requireNonNull(domains, "domains");
            domains = domains.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(domains));
        }
    }
}
