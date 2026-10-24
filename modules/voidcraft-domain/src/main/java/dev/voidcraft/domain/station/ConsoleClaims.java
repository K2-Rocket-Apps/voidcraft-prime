package dev.voidcraft.domain.station;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.LeaseEndReason;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationPermissions;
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
import java.util.function.Predicate;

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
 * <p><b>Two policies (ADR-0137 D1).</b> A takeover role's claim (the Captain's) is <i>preemptive</i>: it stands
 * until handed back, and the console's own operator is refused while it does. A computer role's claim is
 * <i>yielding</i>: it is made only on an unattended console ({@link ConsoleClaimHandler} checks), and it is returned
 * the moment any other session is granted a lease in a role that holds the domain, the moment a preemptive claim is
 * made on the domain, and the tick the ship's computer stops working ({@link #returnYieldingUnless}). A crew member
 * therefore never has to ask the computer for their console back.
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
     * @param yielding true for a computer role's claim, which gives way to the crew (ADR-0137 D1)
     */
    public record Claim(ShipKey ship, CommandDomain domain, SessionKey holder, long lease, StationRole console,
            long sinceTick, boolean yielding) {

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
    private final Map<ShipKey, ShipHandle> handles = new LinkedHashMap<>();
    private FlightHandover flight = FlightHandover.NONE;
    private StationPermissions permissions = StationPermissions.standard();
    private dev.voidcraft.domain.match.MatchSides sides = dev.voidcraft.domain.match.MatchSides.NONE;
    private ComputerClaimGate computer = ComputerClaimGate.NONE;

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
        return composeOn(protocol, bus, flight, sides, ComputerClaimGate.NONE);
    }

    /**
     * Composes console claims with the ship computer's yielding claims too (ADR-0137): the same as
     * {@link #composeOn(StationProtocol, StationCommandBus, FlightHandover, dev.voidcraft.domain.match.MatchSides)},
     * with the gate a computer role's claim is decided against.
     *
     * @param protocol the station protocol
     * @param bus the command bus, before its {@code start()}
     * @param flight the Helm bridge, whose token a FLIGHT claim moves
     * @param sides which ships a match owns
     * @param computer whether each ship's computer works, and which seats are automation that yields
     * @return the composed claims
     */
    public static ConsoleClaims composeOn(StationProtocol protocol, StationCommandBus bus, FlightHandover flight,
            dev.voidcraft.domain.match.MatchSides sides, ComputerClaimGate computer) {
        ConsoleClaims claims = new ConsoleClaims();
        claims.useFlightHandover(flight);
        claims.permissions = protocol.permissions();
        claims.sides = Objects.requireNonNull(sides, "sides");
        claims.computer = Objects.requireNonNull(computer, "computer");
        protocol.addLeaseListener(claims);
        bus.useClaims(claims);
        bus.register(new ConsoleClaimHandler(claims, protocol.permissions(), sides, protocol, computer));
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
     * Whether a computer role's yielding claim on these domains would stand for every reason but who sits at the
     * consoles (ADR-0137 D1): the ship is no match's, her computer works, and no other session holds a claim on any of
     * them. Automation is stood down for a claim only when this holds, so the computer never leaves a console with
     * nobody at it because of a refusal it could have seen first.
     *
     * @param ship the ship
     * @param claimant the computer role's session
     * @param domains the domains the claim would take
     * @return true when only attendance stands in the claim's way
     */
    public boolean yieldingClaimWouldStand(ShipKey ship, SessionKey claimant, Set<CommandDomain> domains) {
        Objects.requireNonNull(claimant, "claimant");
        if (domains.isEmpty() || sides.owns(Objects.requireNonNull(ship, "ship"))
                || !computer.computerOperational(ship)) {
            return false;
        }
        for (CommandDomain domain : domains) {
            if (claimedByOther(claimant, ship, domain)) {
                return false;
            }
        }
        return true;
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
        return claim(ship, domains, claimant, console, false, tick);
    }

    /**
     * Claims a set of domains for a lease, all or none, under either policy. A preemptive claim first returns any
     * yielding claim another session holds on its domains (ADR-0137 D1); a yielding claim takes nothing anybody
     * else holds.
     *
     * @param ship the ship
     * @param domains the domains
     * @param claimant the claiming lease
     * @param console the console role they are claimed for
     * @param yielding true for a computer role's claim
     * @param tick the tick
     * @return the domains another session holds and this claim may not take, empty when all were claimed
     */
    Set<CommandDomain> claim(ShipHandle ship, Set<CommandDomain> domains, ControlLease claimant, StationRole console,
            boolean yielding, TickStamp tick) {
        Set<CommandDomain> taken = EnumSet.noneOf(CommandDomain.class);
        List<Claim> preempted = new ArrayList<>();
        for (CommandDomain domain : domains) {
            Claim standing = claimOf(ship.ship(), domain).orElse(null);
            if (standing == null || standing.holder().equals(claimant.holder())) {
                continue;
            }
            if (!yielding && standing.yielding()) {
                preempted.add(standing);
            } else {
                taken.add(domain);
            }
        }
        if (!taken.isEmpty()) {
            return taken;
        }
        release(ship, preempted, tick);
        boolean flightNew = domains.contains(CommandDomain.FLIGHT)
                && !holds(claimant.holder(), ship.ship(), CommandDomain.FLIGHT);
        if (flightNew && !flight.claim(ship, claimant, tick)) {
            // The token could not move (no live Helm session to take it from is not this): refuse the whole claim
            // rather than admit flight commands the Helm handlers would refuse at apply.
            return EnumSet.of(CommandDomain.FLIGHT);
        }
        Map<CommandDomain, Claim> held = claims.computeIfAbsent(ship.ship(), key -> new EnumMap<>(CommandDomain.class));
        handles.put(ship.ship(), ship);
        for (CommandDomain domain : domains) {
            held.put(domain, new Claim(ship.ship(), domain, claimant.holder(), claimant.id(), console, tick.tick(),
                    yielding));
        }
        return Set.of();
    }

    /**
     * Returns every yielding claim on each ship that no longer keeps them: the computer went offline, or the ship
     * left (ADR-0137 D1). Called once a tick; it visits only ships that hold a yielding claim.
     *
     * @param keep whether a ship's yielding claims may stand
     * @param tick the tick
     * @return how many claims were returned
     */
    public int returnYieldingUnless(Predicate<ShipKey> keep, TickStamp tick) {
        Objects.requireNonNull(keep, "keep");
        int returned = 0;
        for (Map.Entry<ShipKey, Map<CommandDomain, Claim>> entry : List.copyOf(claims.entrySet())) {
            List<Claim> yielding = new ArrayList<>();
            for (Claim claim : entry.getValue().values()) {
                if (claim.yielding()) {
                    yielding.add(claim);
                }
            }
            if (yielding.isEmpty() || keep.test(entry.getKey())) {
                continue;
            }
            release(handles.get(entry.getKey()), yielding, tick);
            returned += yielding.size();
        }
        return returned;
    }

    /**
     * Manual override (ADR-0137 D1): a lease granted to any session but a claim's holder, in a role that holds a
     * domain a yielding claim stands on, returns that claim at once. A crew member who sits down at a console, or
     * presses one of its keys, has its controls.
     */
    @Override
    public void onLeaseGranted(ControlLease lease, ShipHandle ship, TickStamp tick) {
        Map<CommandDomain, Claim> held = claims.get(lease.ship());
        if (held == null) {
            return;
        }
        Set<CommandDomain> granted = permissions.commandRoles().getOrDefault(lease.role(), Set.of());
        List<Claim> returned = new ArrayList<>();
        for (Claim claim : held.values()) {
            if (claim.yielding() && !claim.holder().equals(lease.holder()) && granted.contains(claim.domain())) {
                returned.add(claim);
            }
        }
        release(ship, returned, tick);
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
            handles.remove(ship.ship());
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
