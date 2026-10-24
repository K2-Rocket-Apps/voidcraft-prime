package dev.voidcraft.application.computer;

import dev.voidcraft.application.station.PhysicalStationHost;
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
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * The shipboard computer link (ADR-0137 D5): a player aboard a ship who holds no seat may hold a {@code REMOTE} session
 * at one of her Computer Stations, so they can command her through the computer from anywhere aboard.
 *
 * <p>A link is an ordinary station session: stage 7 admits it only because the operator's policy lists the computer
 * role as remote-capable, and every command it sends is decided by stages 5 to 10 against the computer role, its
 * claims and its lease, exactly as a command from the station itself. It holds nothing the Computer Station does not.
 *
 * <p><b>Only aboard.</b> The protocol does not know what "aboard" means, so this watchdog closes a link within
 * {@link #WATCH_INTERVAL_TICKS} of its player leaving the ship, sitting down at a console, dying, the station being
 * destroyed or unbound, or the computer going offline; and {@link #submit} checks aboard before every command, so a
 * link is never used from outside the hull even inside that second.
 *
 * <p><b>Bounded.</b> At most {@link #MAX_LINKS} links, one per player, each touched once a watch interval. Each holds
 * its own command sequence, because no console submits under its session.
 */
@CalledOn(ThreadRole.GAME)
public final class ComputerLinks {

    /** The links' session ids, clear of every automation's seats and of every player's. */
    public static final long SESSION_BASE = Long.MAX_VALUE - (1L << 24);

    /** The most links a server holds at once. */
    public static final int MAX_LINKS = 1024;

    /** Ticks between watchdog passes and session renewals: one second. */
    public static final long WATCH_INTERVAL_TICKS = 20;

    /** What the link needs from the world beyond the station pipeline. */
    public interface Ports {

        /**
         * @param actor a player
         * @return the ship that carries them, alive and in the world; empty when none does
         */
        Optional<ShipHandle> carrying(ActorKey actor);

        /**
         * @param ship a ship
         * @return whether its computer is operational (ADR-0136 D2)
         */
        boolean computerOperational(ShipKey ship);
    }

    /** Why a link was refused or closed. */
    public enum Outcome {
        /** The link is open. */
        OPEN,
        /** The operator does not allow links. */
        DISABLED,
        /** The player is not aboard a ship. */
        NOT_ABOARD,
        /** The player sits at a console: that seat is theirs to use. */
        SEATED,
        /** The ship carries no Computer Station. */
        NO_STATION,
        /** The ship's computer is not operational. */
        COMPUTER_OFFLINE,
        /** The server holds as many links as it allows. */
        FULL,
        /** The station protocol refused the session or its lease. */
        REFUSED,
        /** The player asked to close it. */
        CLOSED_BY_PLAYER,
        /** The station was destroyed or unbound, or the session ended without the link. */
        STATION_LOST,
        /** The player logged out. */
        DISCONNECTED
    }

    /**
     * One open link.
     *
     * @param actor the player
     * @param session the link's session
     * @param ship the ship it is on
     * @param station the Computer Station it is held at
     * @param openedTick when it opened
     */
    public record Link(ActorKey actor, SessionKey session, ShipHandle ship, StationId station, long openedTick) {

        public Link {
            Objects.requireNonNull(actor, "actor");
            Objects.requireNonNull(session, "session");
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(station, "station");
        }
    }

    /**
     * What opening a link answered.
     *
     * @param outcome open, or why not
     * @param link the link, when open
     * @param fault the protocol's refusal, when it refused
     */
    public record Opened(Outcome outcome, Optional<Link> link, Optional<StationFaultCode> fault) {

        public Opened {
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(link, "link");
            Objects.requireNonNull(fault, "fault");
        }

        static Opened refused(Outcome outcome) {
            return new Opened(outcome, Optional.empty(), Optional.empty());
        }
    }

    /** Told when a link closes for any reason but the player's own request, so their client can be told. */
    @FunctionalInterface
    public interface ClosedListener {
        /**
         * @param link the closed link
         * @param why why it closed
         */
        void closed(Link link, Outcome why);
    }

    private final StationGateway gateway;
    private final Ports ports;
    private final BooleanSupplier allowed;
    private final Map<ActorKey, Held> links = new LinkedHashMap<>();
    private ClosedListener listener = (link, why) -> { };
    private final List<Consumer<Link>> ended = new ArrayList<>();
    private long nextSlot;
    private int nextIncarnation = 1;
    private long lastWatch = Long.MIN_VALUE;

    /**
     * @param gateway the station gateway
     * @param ports aboard and computer availability
     * @param allowed whether the operator allows links right now
     */
    public ComputerLinks(StationGateway gateway, Ports ports, BooleanSupplier allowed) {
        this.gateway = Objects.requireNonNull(gateway, "gateway");
        this.ports = Objects.requireNonNull(ports, "ports");
        this.allowed = Objects.requireNonNull(allowed, "allowed");
    }

    /**
     * Tells a listener about every link the watchdog closes, once, at composition.
     *
     * @param closed the listener
     */
    public void onClosed(ClosedListener closed) {
        this.listener = Objects.requireNonNull(closed, "closed");
    }

    /**
     * Tells a store keyed by a link's session about every link that ends, however it ends, so it can forget it: each
     * link has a session of its own, and nothing else would ever free what was kept for it.
     *
     * @param forget called once for each link as it closes
     */
    public void onEnded(Consumer<Link> forget) {
        ended.add(Objects.requireNonNull(forget, "forget"));
    }

    /**
     * Opens a link for a player, or answers the one they hold if it is still good.
     *
     * @param actor the player
     * @param tick the tick
     * @return the link, or why not
     */
    public Opened open(ActorKey actor, TickStamp tick) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(tick, "tick");
        if (!allowed.getAsBoolean()) {
            return Opened.refused(Outcome.DISABLED);
        }
        Optional<ShipHandle> aboard = ports.carrying(actor);
        if (aboard.isEmpty()) {
            return Opened.refused(Outcome.NOT_ABOARD);
        }
        if (seated(actor)) {
            return Opened.refused(Outcome.SEATED);
        }
        ShipHandle ship = aboard.orElseThrow();
        if (!ports.computerOperational(ship.ship())) {
            return Opened.refused(Outcome.COMPUTER_OFFLINE);
        }
        Held held = links.get(actor);
        if (held != null && held.link.ship().equals(ship) && good(held.link)) {
            return new Opened(Outcome.OPEN, Optional.of(held.link), Optional.empty());
        }
        if (held != null) {
            close(actor, tick, Outcome.STATION_LOST);
        }
        Optional<StationDescriptor> station = gateway.stationsOf(ship.ship()).stream()
                .filter(descriptor -> descriptor.role().equals(StationRoles.COMPUTER))
                .min(Comparator.comparingLong(descriptor -> descriptor.id().value()));
        if (station.isEmpty()) {
            return Opened.refused(Outcome.NO_STATION);
        }
        if (links.size() >= MAX_LINKS) {
            return Opened.refused(Outcome.FULL);
        }
        SessionKey session = new SessionKey(SESSION_BASE + nextSlot, nextIncarnation);
        nextSlot = (nextSlot + 1) % (1L << 22);
        nextIncarnation++;
        var opened = gateway.openSession(session, actor, ship, station.orElseThrow().id(), StationAccessMode.REMOTE,
                tick);
        if (!opened.isAvailable()) {
            return new Opened(Outcome.REFUSED, Optional.empty(), Optional.of(opened.fault().orElseThrow().code()));
        }
        var lease = gateway.acquire(session, tick);
        if (!lease.isAvailable()) {
            gateway.closeSession(session, tick);
            return new Opened(Outcome.REFUSED, Optional.empty(), Optional.of(lease.fault().orElseThrow().code()));
        }
        Link link = new Link(actor, session, ship, station.orElseThrow().id(), tick.tick());
        links.put(actor, new Held(link));
        lastWatch = Math.max(lastWatch, tick.tick());
        return new Opened(Outcome.OPEN, Optional.of(link), Optional.empty());
    }

    /**
     * Closes a player's link, if they hold one.
     *
     * @param actor the player
     * @param tick the tick
     * @param why why
     * @return whether one was closed
     */
    public boolean close(ActorKey actor, TickStamp tick, Outcome why) {
        Objects.requireNonNull(why, "why");
        Held held = links.remove(Objects.requireNonNull(actor, "actor"));
        if (held == null) {
            return false;
        }
        gateway.closeSession(held.link.session(), tick);
        for (Consumer<Link> forget : ended) {
            forget.accept(held.link);
        }
        if (why != Outcome.CLOSED_BY_PLAYER) {
            listener.closed(held.link, why);
        }
        return true;
    }

    /**
     * @param actor a player
     * @return their open link
     */
    public Optional<Link> linkOf(ActorKey actor) {
        Held held = links.get(Objects.requireNonNull(actor, "actor"));
        return held == null ? Optional.empty() : Optional.of(held.link);
    }

    /**
     * Whether a player's link is still good: they hold one and are still entitled to it. A link that is not is closed
     * here, as {@link #submit} would close it.
     *
     * @param actor the player
     * @param tick the tick
     * @return true when the link stands
     */
    public boolean stillGood(ActorKey actor, TickStamp tick) {
        Held held = links.get(Objects.requireNonNull(actor, "actor"));
        if (held == null) {
            return false;
        }
        Optional<Outcome> lost = check(held.link);
        if (lost.isPresent()) {
            close(actor, tick, lost.orElseThrow());
            return false;
        }
        return true;
    }

    /**
     * Submits one command under a player's link, after checking they are still aboard its ship. The pipeline decides
     * it as it decides any other session's command.
     *
     * @param actor the player
     * @param kind the command kind
     * @param target its target
     * @param payload its payload
     * @param tick the tick
     * @return the pipeline's answer, empty when the player holds no good link
     */
    public Optional<CommandAcknowledgement> submit(ActorKey actor, StationCommandKind kind, CommandTarget target,
            CommandPayload payload, TickStamp tick) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(payload, "payload");
        Held held = links.get(Objects.requireNonNull(actor, "actor"));
        if (held == null) {
            return Optional.empty();
        }
        Optional<Outcome> lost = check(held.link);
        if (lost.isPresent()) {
            close(actor, tick, lost.orElseThrow());
            return Optional.empty();
        }
        held.sequence++;
        return Optional.of(gateway.submit(new CommandEnvelope(held.link.session(), held.sequence, kind,
                held.link.ship(), held.link.station(), target, payload), tick));
    }

    /**
     * The watchdog: once a watch interval, closes every link whose player is no longer entitled to it and renews the
     * rest.
     *
     * @param tick the tick
     */
    public void tick(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        if (links.isEmpty() || lastWatch != Long.MIN_VALUE && tick.tick() - lastWatch < WATCH_INTERVAL_TICKS) {
            return;
        }
        lastWatch = tick.tick();
        for (Held held : List.copyOf(links.values())) {
            Optional<Outcome> lost = check(held.link);
            if (lost.isPresent()) {
                close(held.link.actor(), tick, lost.orElseThrow());
            } else {
                gateway.touch(held.link.session(), tick);
            }
        }
    }

    /**
     * Forgets a player who logged out.
     *
     * @param actor the player
     * @param tick the tick
     */
    public void disconnect(ActorKey actor, TickStamp tick) {
        close(actor, tick, Outcome.DISCONNECTED);
    }

    /** @return how many links are open, for boundedness checks */
    public int size() {
        return links.size();
    }

    private Optional<Outcome> check(Link link) {
        if (!allowed.getAsBoolean()) {
            return Optional.of(Outcome.DISABLED);
        }
        if (!ports.carrying(link.actor()).filter(link.ship()::equals).isPresent()) {
            return Optional.of(Outcome.NOT_ABOARD);
        }
        if (seated(link.actor())) {
            return Optional.of(Outcome.SEATED);
        }
        if (!ports.computerOperational(link.ship().ship())) {
            return Optional.of(Outcome.COMPUTER_OFFLINE);
        }
        if (!good(link)) {
            return Optional.of(Outcome.STATION_LOST);
        }
        return Optional.empty();
    }

    /** The station is still bound to the ship, and the session still holds its lease there. */
    private boolean good(Link link) {
        return gateway.descriptor(link.station()).filter(station -> station.ship().equals(link.ship().ship()))
                .isPresent()
                && gateway.leaseOf(link.session()).filter(lease -> lease.station().equals(link.station())).isPresent();
    }

    private boolean seated(ActorKey actor) {
        return gateway.stationOfSession(PhysicalStationHost.sessionKeyOf(actor)).isPresent();
    }

    private static final class Held {
        private final Link link;
        private long sequence;

        private Held(Link link) {
            this.link = link;
        }
    }
}
