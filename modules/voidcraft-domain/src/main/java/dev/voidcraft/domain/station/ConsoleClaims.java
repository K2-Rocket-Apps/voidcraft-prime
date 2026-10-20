package dev.voidcraft.domain.station;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.LeaseEndReason;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The Captain's claims on consoles' controls, per ship (ADR-0132).
 *
 * <p>A claim names one command domain on one ship and the lease that holds it. While it stands, stage 6 admits a
 * command in that domain from the claiming session even though its role does not grant the domain, and refuses the
 * same domain to every other session on the ship ({@code DOMAIN_CLAIMED}): one pair of hands on each control.
 *
 * <p>Claims are made and returned only through {@code voidcraft:command.claim_console} (a {@link ConsoleClaimHandler}),
 * so each one is an audited command. They also end, all of them at once, when the lease holding them ends: the
 * Captain stood up, logged out, was taken over or lost the ship. No claim outlives its holder.
 *
 * <p>A FLIGHT claim also moves the Helm's flight token to the claiming lease, through the {@link FlightHandover}
 * {@link HelmLeaseBridge} gives it, and its end gives the token back. Without that, the Helm handlers would refuse the
 * Captain's flight commands at apply, because they accept only the token holder's lease.
 *
 * <p>Bounded: at most one claim per command domain per ship.
 */
@CalledOn(ThreadRole.GAME)
public final class ConsoleClaims implements StationLeaseListener {

    /**
     * One standing claim.
     *
     * @param ship the ship
     * @param domain the claimed domain
     * @param holder the claiming session
     * @param lease the claiming lease
     * @param console the console role the claim was made for
     * @param sinceTick when it was made
     */
    public record Claim(ShipKey ship, CommandDomain domain, SessionKey holder, long lease, StationRole console,
            long sinceTick) {

        public Claim {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(domain, "domain");
            Objects.requireNonNull(holder, "holder");
            Objects.requireNonNull(console, "console");
        }
    }

    /** Moves the flight token with a FLIGHT claim. */
    public interface FlightHandover {

        /**
         * Gives the flight token to the claiming lease.
         *
         * @param ship the ship
         * @param claimant the claiming lease
         * @param tick the tick
         * @return whether it now holds the token
         */
        boolean claim(ShipHandle ship, ControlLease claimant, TickStamp tick);

        /**
         * Takes the token back from the claiming lease, and gives it to the flight station's lease if there still is
         * one.
         *
         * @param ship the ship
         * @param claimant the claiming lease's id
         * @param tick the tick
         */
        void giveBack(ShipHandle ship, long claimant, TickStamp tick);

        /** No flight token to move: for a ship with no Helm session, and for tests of the claims alone. */
        FlightHandover NONE = new FlightHandover() {
            @Override
            public boolean claim(ShipHandle ship, ControlLease claimant, TickStamp tick) {
                return true;
            }

            @Override
            public void giveBack(ShipHandle ship, long claimant, TickStamp tick) {
            }
        };
    }

    private final Map<ShipKey, Map<CommandDomain, Claim>> claims = new LinkedHashMap<>();
    private FlightHandover flight = FlightHandover.NONE;

    /**
     * Composes the Captain's console claims on a server's station pipeline (ADR-0132): the claims listen for lease
     * ends, stage 6 reads them, the flight token moves through {@code flight}, and the claim command has its handler.
     * One call, so every rig composes them the same way.
     *
     * @param protocol the station protocol
     * @param bus the command bus, before its {@code start()}
     * @param flight the Helm bridge, whose token a FLIGHT claim moves
     * @param sides which ships a match owns
     * @return the composed claims
     */
    public static ConsoleClaims composeOn(StationProtocol protocol, StationCommandBus bus, FlightHandover flight,
            dev.voidcraft.domain.match.MatchSides sides) {
        ConsoleClaims claims = new ConsoleClaims();
        claims.useFlightHandover(flight);
        protocol.addLeaseListener(claims);
        bus.useClaims(claims);
        bus.register(new ConsoleClaimHandler(claims, protocol.permissions(), sides));
        return claims;
    }

    /**
     * Uses a flight handover, once, at composition.
     *
     * @param handover the Helm bridge's handover
     */
    public void useFlightHandover(FlightHandover handover) {
        this.flight = Objects.requireNonNull(handover, "handover");
    }

    /**
     * Whether a session may use a domain on a ship by a claim it holds.
     *
     * @param session the session
     * @param ship the ship
     * @param domain the domain
     * @return true when the session holds a claim on it
     */
    public boolean holds(SessionKey session, ShipKey ship, CommandDomain domain) {
        Claim claim = claimOf(ship, domain).orElse(null);
        return claim != null && claim.holder().equals(session);
    }

    /**
     * Whether a domain on a ship is held by somebody other than a session.
     *
     * @param session the session asking
     * @param ship the ship
     * @param domain the domain
     * @return true when another session's claim holds it
     */
    public boolean claimedByOther(SessionKey session, ShipKey ship, CommandDomain domain) {
        Claim claim = claimOf(ship, domain).orElse(null);
        return claim != null && !claim.holder().equals(session);
    }

    /**
     * @param ship the ship
     * @param domain the domain
     * @return the claim on it, if one stands
     */
    public Optional<Claim> claimOf(ShipKey ship, CommandDomain domain) {
        Map<CommandDomain, Claim> held = claims.get(Objects.requireNonNull(ship, "ship"));
        Objects.requireNonNull(domain, "domain");
        return held == null ? Optional.empty() : Optional.ofNullable(held.get(domain));
    }

    /**
     * @param ship the ship
     * @return every claim standing on it, in domain order
     */
    public List<Claim> claimsOn(ShipKey ship) {
        Map<CommandDomain, Claim> held = claims.get(Objects.requireNonNull(ship, "ship"));
        return held == null ? List.of() : List.copyOf(held.values());
    }

    /**
     * Claims a set of domains for a lease, all or none.
     *
     * @param ship the ship
     * @param domains the domains
     * @param claimant the claiming lease
     * @param console the console role they are claimed for
     * @param tick the tick
     * @return the domains another session already holds, empty when all were claimed
     */
    Set<CommandDomain> claim(ShipHandle ship, Set<CommandDomain> domains, ControlLease claimant, StationRole console,
            TickStamp tick) {
        Set<CommandDomain> taken = EnumSet.noneOf(CommandDomain.class);
        for (CommandDomain domain : domains) {
            if (claimedByOther(claimant.holder(), ship.ship(), domain)) {
                taken.add(domain);
            }
        }
        if (!taken.isEmpty()) {
            return taken;
        }
        boolean flightNew = domains.contains(CommandDomain.FLIGHT)
                && !holds(claimant.holder(), ship.ship(), CommandDomain.FLIGHT);
        if (flightNew && !flight.claim(ship, claimant, tick)) {
            // The token could not move (no live Helm session to take it from is not this): refuse the whole claim
            // rather than admit flight commands the Helm handlers would refuse at apply.
            return EnumSet.of(CommandDomain.FLIGHT);
        }
        Map<CommandDomain, Claim> held = claims.computeIfAbsent(ship.ship(), key -> new EnumMap<>(CommandDomain.class));
        for (CommandDomain domain : domains) {
            held.put(domain, new Claim(ship.ship(), domain, claimant.holder(), claimant.id(), console, tick.tick()));
        }
        return Set.of();
    }

    /**
     * Hands back every domain a lease claimed for one console role.
     *
     * @param ship the ship
     * @param holder the claiming session
     * @param console the console role
     * @param tick the tick
     * @return how many claims were returned
     */
    int giveBack(ShipHandle ship, SessionKey holder, StationRole console, TickStamp tick) {
        Map<CommandDomain, Claim> held = claims.get(ship.ship());
        if (held == null) {
            return 0;
        }
        List<Claim> returned = new ArrayList<>();
        for (Claim claim : held.values()) {
            if (claim.holder().equals(holder) && claim.console().equals(console)) {
                returned.add(claim);
            }
        }
        release(ship, returned, tick);
        return returned.size();
    }

    @Override
    public void onLeaseEnded(ControlLease lease, LeaseEndReason reason, ShipHandle ship, TickStamp tick) {
        Map<CommandDomain, Claim> held = claims.get(lease.ship());
        if (held == null) {
            return;
        }
        List<Claim> ended = new ArrayList<>();
        for (Claim claim : held.values()) {
            if (claim.lease() == lease.id()) {
                ended.add(claim);
            }
        }
        release(ship, ended, tick);
    }

    private void release(ShipHandle ship, List<Claim> returned, TickStamp tick) {
        if (returned.isEmpty()) {
            return;
        }
        Map<CommandDomain, Claim> held = claims.get(ship.ship());
        boolean flightReturned = false;
        long flightLease = 0L;
        for (Claim claim : returned) {
            held.remove(claim.domain());
            if (claim.domain() == CommandDomain.FLIGHT) {
                flightReturned = true;
                flightLease = claim.lease();
            }
        }
        if (held.isEmpty()) {
            claims.remove(ship.ship());
        }
        if (flightReturned) {
            flight.giveBack(ship, flightLease, tick);
        }
    }

    /** @return how many claims stand on every ship, for boundedness checks */
    public int size() {
        int total = 0;
        for (Map<CommandDomain, Claim> held : claims.values()) {
            total += held.size();
        }
        return total;
    }
}
