package dev.voidcraft.application.computer;

import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Each ship's own computer seat (ADR-0140): one server session at her Computer Station, under an actor that is the
 * ship's and nobody's else, through which her computer reads and acts.
 *
 * <p>The seat is an ordinary station session in {@link StationAccessMode#SERVER} mode, like a kept course's
 * (ADR-0091): stage 7 waives only that no operator stands at the console, and every command it sends is decided by
 * stages 5 to 10 against the computer role, the claims its lease holds and that lease, exactly as a command from the
 * Computer Station itself. It holds nothing the Computer Station does not; what it adds is that it belongs to the ship,
 * so a crew member who gave an order can stand up, walk away or leave the ship and the order goes on.
 *
 * <p><b>When it exists.</b> It is opened when a crew member aboard uses the computer, and closed when her computer
 * stops working, her Computer Station is lost, she leaves the active set, or it has held no console's controls and been
 * unused for {@link #IDLE_TICKS}. Closing it ends its lease, and with it every console it held: the stage 6 claims are
 * keyed by that lease (ADR-0137 D1), so a course it was flying ends and a crew member at that console has it back.
 *
 * <p><b>Bounded.</b> At most {@link #MAX_SEATS} seats, one per ship, each renewed once a watch interval; no scan.
 */
@CalledOn(ThreadRole.GAME)
public final class ShipComputerSeats {

    /** The seats' session ids, clear of every automation's, the links' and every player's. */
    public static final long SESSION_BASE = Long.MAX_VALUE - (1L << 25);

    /** The ship computers' actors, one per ship, clear of the scenario crews', the keepers' and every player's. */
    public static final long ACTOR_BASE = 8_000_000_000_000_000_000L;

    /** The most ship computer seats a server holds at once. */
    public static final int MAX_SEATS = 256;

    /** Ticks between watchdog passes and session renewals: one second. */
    public static final long WATCH_INTERVAL_TICKS = 20;

    /** How long a seat that holds no console and is not used is kept: five minutes. */
    public static final long IDLE_TICKS = 6_000;

    /** What the seats need from the world beyond the station pipeline. */
    public interface Ports {

        /**
         * @param ship a ship
         * @return her current incarnation, when she is in the active set; empty otherwise
         */
        Optional<ShipHandle> active(ShipKey ship);

        /**
         * @param ship a ship
         * @return whether her computer is operational (ADR-0136 D2)
         */
        boolean computerOperational(ShipKey ship);
    }

    /** Why a seat could not be opened, or was closed. */
    public enum Outcome {
        /** The seat is open. */
        OPEN,
        /** The ship is not in the active set. */
        NOT_ACTIVE,
        /** The ship carries no Computer Station. */
        NO_STATION,
        /** The ship's computer is not operational. */
        COMPUTER_OFFLINE,
        /** The server holds as many seats as it allows. */
        FULL,
        /** The station protocol refused the session or its lease. */
        REFUSED,
        /** The station was destroyed or unbound, or the seat's lease ended. */
        STATION_LOST,
        /** It held nothing and was not used for {@link #IDLE_TICKS}. */
        IDLE
    }

    /**
     * One open seat.
     *
     * @param ship the ship it belongs to
     * @param actor the ship computer's actor
     * @param session its session
     * @param station the Computer Station it sits at
     * @param openedTick when it opened
     */
    public record Seat(ShipHandle ship, ActorKey actor, SessionKey session, StationId station, long openedTick) {

        public Seat {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(actor, "actor");
            Objects.requireNonNull(session, "session");
            Objects.requireNonNull(station, "station");
        }
    }

    /**
     * What asking for a ship's seat answered.
     *
     * @param outcome open, or why not
     * @param seat the seat, when open
     * @param fault the protocol's refusal, when it refused
     */
    public record Opened(Outcome outcome, Optional<Seat> seat, Optional<StationFaultCode> fault) {

        public Opened {
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(seat, "seat");
            Objects.requireNonNull(fault, "fault");
        }

        static Opened refused(Outcome outcome) {
            return new Opened(outcome, Optional.empty(), Optional.empty());
        }
    }

    private final StationGateway gateway;
    private final Ports ports;
    private final Map<ShipKey, Held> seats = new LinkedHashMap<>();
    // The replication hooks ask these once per session and observer on every publish: kept beside the seats.
    private final java.util.Set<SessionKey> sessions = new java.util.HashSet<>();
    private final java.util.Set<Long> observers = new java.util.HashSet<>();
    private final java.util.Set<ActorKey> actors = new java.util.HashSet<>();
    private final List<Consumer<Seat>> ended = new ArrayList<>();
    private long nextSlot;
    private int nextIncarnation = 1;
    private long lastWatch = Long.MIN_VALUE;

    /**
     * @param gateway the station gateway
     * @param ports which ships are active and whose computer works
     */
    public ShipComputerSeats(StationGateway gateway, Ports ports) {
        this.gateway = Objects.requireNonNull(gateway, "gateway");
        this.ports = Objects.requireNonNull(ports, "ports");
    }

    /**
     * The actor a ship's computer acts under: the ship's own, so no player's departure takes an order with it.
     *
     * @param ship the ship
     * @return her computer's actor
     */
    public static ActorKey actorOf(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        return new ActorKey(ACTOR_BASE + Math.floorMod(ship.value(), 1_000_000_000_000_000_000L));
    }

    /**
     * Tells a store keyed by a seat's session or actor about every seat that ends, so it can forget it.
     *
     * @param forget called once for each seat as it closes
     */
    public void onEnded(Consumer<Seat> forget) {
        ended.add(Objects.requireNonNull(forget, "forget"));
    }

    /**
     * Opens a ship's seat, or answers the one she has if it is still good.
     *
     * @param ship the ship
     * @param tick the tick
     * @return the seat, or why not
     */
    public Opened open(ShipKey ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        Optional<ShipHandle> active = ports.active(ship);
        if (active.isEmpty()) {
            return Opened.refused(Outcome.NOT_ACTIVE);
        }
        if (!ports.computerOperational(ship)) {
            return Opened.refused(Outcome.COMPUTER_OFFLINE);
        }
        Held held = seats.get(ship);
        if (held != null && held.seat.ship().equals(active.orElseThrow()) && good(held.seat)) {
            held.lastUsed = tick.tick();
            return new Opened(Outcome.OPEN, Optional.of(held.seat), Optional.empty());
        }
        if (held != null) {
            close(ship, tick, Outcome.STATION_LOST);
        }
        Optional<StationDescriptor> station = gateway.stationsOf(ship).stream()
                .filter(descriptor -> descriptor.role().equals(StationRoles.COMPUTER))
                .min(Comparator.comparingLong(descriptor -> descriptor.id().value()));
        if (station.isEmpty()) {
            return Opened.refused(Outcome.NO_STATION);
        }
        if (seats.size() >= MAX_SEATS && !evictIdlest(tick)) {
            return Opened.refused(Outcome.FULL);
        }
        SessionKey session = new SessionKey(SESSION_BASE + nextSlot, nextIncarnation);
        nextSlot = (nextSlot + 1) % (1L << 23);
        nextIncarnation++;
        ActorKey actor = actorOf(ship);
        var opened = gateway.openSession(session, actor, active.orElseThrow(), station.orElseThrow().id(),
                StationAccessMode.SERVER, tick);
        if (!opened.isAvailable()) {
            return new Opened(Outcome.REFUSED, Optional.empty(), Optional.of(opened.fault().orElseThrow().code()));
        }
        var lease = gateway.acquire(session, tick);
        if (!lease.isAvailable()) {
            gateway.closeSession(session, tick);
            return new Opened(Outcome.REFUSED, Optional.empty(), Optional.of(lease.fault().orElseThrow().code()));
        }
        Seat seat = new Seat(active.orElseThrow(), actor, session, station.orElseThrow().id(), tick.tick());
        Held now = new Held(seat);
        now.lastUsed = tick.tick();
        seats.put(ship, now);
        sessions.add(session);
        observers.add(session.session());
        actors.add(actor);
        return new Opened(Outcome.OPEN, Optional.of(seat), Optional.empty());
    }

    /** At the cap: the seat used longest ago that holds no console gives way, so a crew member asking is served. */
    private boolean evictIdlest(TickStamp tick) {
        Held idlest = null;
        for (Held held : seats.values()) {
            if (gateway.claimsOf(held.seat.session(), held.seat.ship().ship()).isEmpty()
                    && (idlest == null || held.lastUsed < idlest.lastUsed)) {
                idlest = held;
            }
        }
        return idlest != null && close(idlest.seat.ship().ship(), tick, Outcome.IDLE);
    }

    /**
     * A ship's open seat, without opening one.
     *
     * @param ship the ship
     * @return her seat, empty when she has none open
     */
    public Optional<Seat> seatOf(ShipKey ship) {
        Held held = seats.get(Objects.requireNonNull(ship, "ship"));
        return held == null ? Optional.empty() : Optional.of(held.seat);
    }

    /**
     * Whether a session is a ship computer's seat.
     *
     * @param session the session
     * @return true for a seat this class opened and still holds
     */
    public boolean ownsSession(SessionKey session) {
        return sessions.contains(Objects.requireNonNull(session, "session"));
    }

    /**
     * Whether a sensor observer is a ship computer's seat: the sensor ledger keys a seat's picture by its session's id.
     *
     * @param sessionId a session's id
     * @return true for a seat this class holds now
     */
    public boolean ownsObserver(long sessionId) {
        return observers.contains(sessionId);
    }

    /**
     * Whether an actor is a ship computer's.
     *
     * @param actor the actor
     * @return true for an actor of a seat this class holds now
     */
    public boolean ownsActor(ActorKey actor) {
        return actors.contains(Objects.requireNonNull(actor, "actor"));
    }

    /**
     * Submits one command under a ship's seat, opening it first if needed. The pipeline decides it as it decides any
     * other session's command.
     *
     * @param ship the ship
     * @param kind the command kind
     * @param target its target
     * @param payload its payload
     * @param tick the tick
     * @return the pipeline's answer, empty when the ship has no seat and cannot open one
     */
    public Optional<CommandAcknowledgement> submit(ShipKey ship, StationCommandKind kind, CommandTarget target,
            CommandPayload payload, TickStamp tick) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(payload, "payload");
        Opened opened = open(ship, tick);
        if (opened.seat().isEmpty()) {
            return Optional.empty();
        }
        Held held = seats.get(ship);
        held.sequence++;
        held.lastUsed = tick.tick();
        Seat seat = held.seat;
        return Optional.of(gateway.submit(new CommandEnvelope(seat.session(), held.sequence, kind, seat.ship(),
                seat.station(), target, payload), tick));
    }

    /**
     * Closes a ship's seat, if she has one: its lease ends, and with it every console it held.
     *
     * @param ship the ship
     * @param tick the tick
     * @param why why
     * @return whether one was closed
     */
    public boolean close(ShipKey ship, TickStamp tick, Outcome why) {
        Objects.requireNonNull(why, "why");
        Held held = seats.remove(Objects.requireNonNull(ship, "ship"));
        if (held == null) {
            return false;
        }
        sessions.remove(held.seat.session());
        observers.remove(held.seat.session().session());
        actors.remove(held.seat.actor());
        gateway.release(held.seat.session(), tick);
        gateway.closeSession(held.seat.session(), tick);
        for (Consumer<Seat> forget : ended) {
            forget.accept(held.seat);
        }
        return true;
    }

    /**
     * The watchdog: once a watch interval, closes every seat whose ship no longer supports it, or that has held
     * nothing and been unused for {@link #IDLE_TICKS}, and renews the rest.
     *
     * @param tick the tick
     */
    public void tick(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        if (seats.isEmpty() || lastWatch != Long.MIN_VALUE && tick.tick() - lastWatch < WATCH_INTERVAL_TICKS) {
            return;
        }
        lastWatch = tick.tick();
        for (Held held : List.copyOf(seats.values())) {
            ShipKey ship = held.seat.ship().ship();
            Optional<Outcome> lost = check(held);
            if (lost.isEmpty() && gateway.claimsOf(held.seat.session(), ship).isEmpty()
                    && tick.tick() - held.lastUsed >= IDLE_TICKS) {
                lost = Optional.of(Outcome.IDLE);
            }
            if (lost.isPresent()) {
                close(ship, tick, lost.orElseThrow());
            } else {
                gateway.touch(held.seat.session(), tick);
            }
        }
    }

    /** @return how many seats are open, for boundedness checks */
    public int size() {
        return seats.size();
    }

    private Optional<Outcome> check(Held held) {
        ShipKey ship = held.seat.ship().ship();
        if (ports.active(ship).filter(held.seat.ship()::equals).isEmpty()) {
            return Optional.of(Outcome.NOT_ACTIVE);
        }
        if (!ports.computerOperational(ship)) {
            return Optional.of(Outcome.COMPUTER_OFFLINE);
        }
        if (!good(held.seat)) {
            return Optional.of(Outcome.STATION_LOST);
        }
        return Optional.empty();
    }

    /** The station is still bound to the ship, and the session still holds its lease there. */
    private boolean good(Seat seat) {
        return gateway.descriptor(seat.station()).filter(station -> station.ship().equals(seat.ship().ship()))
                .isPresent()
                && gateway.leaseOf(seat.session()).filter(lease -> lease.station().equals(seat.station())).isPresent();
    }

    private static final class Held {
        private final Seat seat;
        private long sequence;
        private long lastUsed;

        private Held(Seat seat) {
            this.seat = seat;
        }
    }
}
