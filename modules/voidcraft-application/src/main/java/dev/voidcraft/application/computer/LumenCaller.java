package dev.voidcraft.application.computer;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.computer.ComputerStatus;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationRole;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Who is asking the ship's computer, resolved by the server from the authenticated sender alone (ADR-0136 D4,
 * ADR-0141).
 *
 * <p>Nothing here comes from a packet: the actor is the transport's authenticated player, the ship is the one Valkyrien
 * Skies says carries them, {@code seat} is that ship's own computer seat — the session the computer reads and acts
 * through — and {@code own} is the console or chair the speaker sits at aboard her, if any, whose controls are theirs.
 * A caller is resolved afresh for every call, so a ship left, a console handed back or a core destroyed takes effect
 * on the next one.
 *
 * @param actor the authenticated player
 * @param name their player name, for an announcement's speaker
 * @param ship the ship they are on, empty when the server places them on none
 * @param computer that ship's computer, {@link ComputerStatus#NO_CORE} when on none
 * @param seat the seat the computer reads and acts through: the ship's computer seat, or, on a ship whose computer has
 *     no station to sit at, the speaker's own seat; empty when there is neither
 * @param own the speaker's own station session aboard this ship, empty when they sit at none
 * @param reachable every domain the computer can use for this speaker now: its seat's, its claims', those of the
 *     consoles it may take without displacing anybody, and the speaker's own seat's
 * @param unreachable for a domain the computer cannot use now, why not, in words for the speaker
 * @param computerId which ship's computer this is (ADR-0141 D4), zero when on none
 * @param shipName the ship's name as her crew reads it, empty when on none
 * @param seatless when there is no seat for the computer to act from, why not, in words for the speaker; empty
 *     otherwise
 */
public record LumenCaller(ActorKey actor, String name, Optional<ShipKey> ship, ComputerStatus computer,
        Optional<Seat> seat, Optional<Seat> own, Set<CommandDomain> reachable,
        Map<CommandDomain, String> unreachable, long computerId, String shipName, String seatless) {

    public LumenCaller {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(computer, "computer");
        Objects.requireNonNull(seat, "seat");
        Objects.requireNonNull(own, "own");
        Objects.requireNonNull(reachable, "reachable");
        Objects.requireNonNull(unreachable, "unreachable");
        Objects.requireNonNull(shipName, "shipName");
        Objects.requireNonNull(seatless, "seatless");
        if ((seat.isPresent() || own.isPresent()) && ship.isEmpty()) {
            throw new IllegalArgumentException("a seated caller is on the ship their seat is on");
        }
        if (ship.isPresent() != computerId > 0) {
            throw new IllegalArgumentException("a computer is named exactly when the caller is aboard");
        }
        reachable = reachable.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(reachable));
        unreachable = unreachable.isEmpty() ? Map.of() : Map.copyOf(new EnumMap<>(unreachable));
    }

    /**
     * A caller seated at one station of their own, with nothing else to reach: the shape ADR-0136 resolved before
     * ship computer seats, kept for tests and for a ship whose computer acts only through the speaker's own seat.
     *
     * @param actor the player
     * @param name their name
     * @param ship their ship
     * @param computer her computer
     * @param seat their seat
     */
    public LumenCaller(ActorKey actor, String name, Optional<ShipKey> ship, ComputerStatus computer,
            Optional<Seat> seat) {
        this(actor, name, ship, computer, seat, seat, seat.map(Seat::domains).orElse(Set.of()), Map.of(),
                ship.map(LumenCaller::computerIdOf).orElse(0L), "", "");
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
     * A player a Fleet Battle holds (ADR-0142): aboard a match ship, or crew of one wherever they stand. Lumen is off
     * for them, so the caller has no seat and reaches nothing.
     *
     * @param actor the player
     * @param name their name
     * @param ship the ship carrying them, if any, so their client still names her
     * @param shipName her name, empty when on none
     * @return the caller
     */
    public static LumenCaller inMatch(ActorKey actor, String name, Optional<ShipKey> ship, String shipName) {
        return new LumenCaller(actor, name, ship, ComputerStatus.MATCH, Optional.empty(), Optional.empty(), Set.of(),
                Map.of(), ship.map(LumenCaller::computerIdOf).orElse(0L), ship.isPresent() ? shipName : "", "");
    }

    /**
     * The opaque number a client keeps a ship's conversation under (ADR-0141 D4): the same for every player and every
     * visit, positive, and not the ship's key, which is not a client-facing identifier.
     *
     * @param ship the ship
     * @return her computer's number
     */
    public static long computerIdOf(ShipKey ship) {
        long mixed = ship.value() * 0x9E3779B97F4A7C15L + 0x632BE59BD9B4E019L;
        mixed = (mixed ^ (mixed >>> 30)) * 0xBF58476D1CE4E5B9L;
        mixed = (mixed ^ (mixed >>> 27)) * 0x94D049BB133111EBL;
        mixed ^= mixed >>> 31;
        long positive = mixed & Long.MAX_VALUE;
        return positive == 0 ? 1 : positive;
    }

    /**
     * The domains the computer can use for this caller now.
     *
     * @return the domains, empty when it can use none
     */
    public Set<CommandDomain> domains() {
        return reachable;
    }

    /**
     * One live station session.
     *
     * @param session the session
     * @param station the station it is bound to
     * @param role that station's role
     * @param domains what the role grants plus what the session holds by claim (ADR-0132, ADR-0137)
     * @param operator whose readouts the session is sent under: the player at a console, or the ship computer's actor
     */
    public record Seat(SessionKey session, StationId station, StationRole role, Set<CommandDomain> domains,
            ActorKey operator) {

        public Seat {
            Objects.requireNonNull(session, "session");
            Objects.requireNonNull(station, "station");
            Objects.requireNonNull(role, "role");
            Objects.requireNonNull(domains, "domains");
            Objects.requireNonNull(operator, "operator");
            domains = domains.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(domains));
        }
    }
}
