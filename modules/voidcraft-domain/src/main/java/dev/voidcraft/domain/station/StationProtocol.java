package dev.voidcraft.domain.station;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.match.MatchSides;
import dev.voidcraft.domain.ship.ProximityQuery;
import dev.voidcraft.domain.ship.ProximityVerdict;
import dev.voidcraft.domain.ship.ShipProximityPort;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.LeaseEndReason;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationResult;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.telemetry.CausalConsumer;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.telemetry.CausalOutcome;
import dev.voidcraft.model.telemetry.CausalSeverity;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Authoritative station sessions and control leases.
 *
 * <p>This is the identity half of Issue #18's protocol; {@link StationCommandBus} is the command
 * half and reads its answers from here. Three rules from ADR-0002 Decision D5 shape the whole
 * class.
 *
 * <p><b>A lease belongs to a session incarnation, not to an account.</b> Reconnecting mints a new
 * incarnation, and opening it closes the previous one and revokes everything it held. The record
 * names the defect this prevents: a closed session's lease left held against every live client.
 *
 * <p><b>A lease is scoped to {@code (ship, station)}.</b> Closing one of an actor's two sessions
 * leaves the other's lease alone, and a lease on one ship's helm grants nothing anywhere else.
 *
 * <p><b>A lease grants permission to request, never authority over outcomes.</b> Nothing here
 * reserves power, promises a thruster answers, or writes subsystem state; it decides who may ask.
 *
 * <p>Every index is a map keyed by session, ship, actor, or station, so admission, lookup, and
 * revocation are all bounded by live crew rather than by ship size. The one iteration that is not
 * a direct lookup — {@link #expire} — walks live sessions and live leases, both bounded by
 * {@link StationPolicy#maxSessionsPerShip} times the loaded ships, and never touches a block.
 */
@CalledOn(ThreadRole.GAME)
public final class StationProtocol implements StationBindingListener {

    private final StationRegistry stations;
    private final StationPolicy policy;
    private final StationPermissions permissions;
    private final ShipProximityPort proximity;
    private final Optional<BoundedCausalJournal> journal;
    private final MatchSides crew;
    private OwnedConsoles ownedConsoles = (ship, actor, role) -> true;

    private final Map<SessionKey, StationSession> sessions = new LinkedHashMap<>();
    private final Map<Long, SessionKey> liveIncarnation = new LinkedHashMap<>();
    private final Map<ShipKey, Set<SessionKey>> sessionsByShip = new LinkedHashMap<>();
    private final Map<ActorKey, Set<SessionKey>> sessionsByActor = new LinkedHashMap<>();
    private final Map<StationId, List<ControlLease>> leasesByStation = new LinkedHashMap<>();
    private final Map<SessionKey, Set<StationId>> leasesBySession = new LinkedHashMap<>();
    private final Map<ShipKey, ShipHandle> liveHandles = new LinkedHashMap<>();
    private final Map<ShipKey, ShipLifecycleState> lifecycle = new LinkedHashMap<>();
    private final List<StationLeaseListener> listeners = new ArrayList<>();
    private final Map<ShipKey, Long> journalSequence = new LinkedHashMap<>();
    private long nextLeaseId = 1L;

    /**
     * @param stations the physical station index
     * @param policy server policy for timeouts, bounds, and remote access
     * @param permissions the role table
     * @param proximity the Ship API's stage-7 proximity port
     */
    public StationProtocol(
            StationRegistry stations,
            StationPolicy policy,
            StationPermissions permissions,
            ShipProximityPort proximity) {
        this(stations, policy, permissions, proximity, Optional.empty());
    }

    /**
     * @param stations the physical station index
     * @param policy server policy for timeouts, bounds, and remote access
     * @param permissions the role table
     * @param proximity the Ship API's stage-7 proximity port
     * @param journal optional bounded audit journal
     */
    public StationProtocol(
            StationRegistry stations,
            StationPolicy policy,
            StationPermissions permissions,
            ShipProximityPort proximity,
            Optional<BoundedCausalJournal> journal) {
        this(stations, policy, permissions, proximity, journal, MatchSides.NONE);
    }

    /**
     * @param stations the physical station index
     * @param policy server policy for timeouts, bounds, and remote access
     * @param permissions the role table
     * @param proximity the Ship API's stage-7 proximity port
     * @param journal optional bounded audit journal
     * @param crew who crews each match ship: a match ship's consoles admit only her crew and server seats (Issue #314)
     */
    public StationProtocol(
            StationRegistry stations,
            StationPolicy policy,
            StationPermissions permissions,
            ShipProximityPort proximity,
            Optional<BoundedCausalJournal> journal,
            MatchSides crew) {
        this.crew = Objects.requireNonNull(crew, "crew");
        this.stations = Objects.requireNonNull(stations, "stations");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.permissions = Objects.requireNonNull(permissions, "permissions");
        this.proximity = Objects.requireNonNull(proximity, "proximity");
        this.journal = Objects.requireNonNull(journal, "journal");
        stations.addListener(this);
    }

    /**
     * Consoles on an owned ship also require that ship's permission. The default allows every role, which is the
     * rule for a ship nobody owns.
     *
     * @param consoles the ownership check
     */
    public void useOwnedConsoles(OwnedConsoles consoles) {
        this.ownedConsoles = Objects.requireNonNull(consoles, "consoles");
    }

    /** Whether an actor may open one role on an owned ship. True keeps today's rule. */
    @FunctionalInterface
    public interface OwnedConsoles {
        /**
         * @param ship the ship
         * @param actor who is asking
         * @param role the console's role
         * @return false to refuse
         */
        boolean allows(ShipKey ship, ActorKey actor, StationRole role);

        /**
         * Whether this actor may issue one domain from that role. The default is the role check, so a Conn seat is
         * not a grant of every domain the chair can reach.
         *
         * @param ship the ship
         * @param actor who is asking
         * @param role the console's role
         * @param domain the command's domain
         * @return false to refuse
         */
        default boolean allows(ShipKey ship, ActorKey actor, StationRole role, CommandDomain domain) {
            return allows(ship, actor, role);
        }
    }

    /**
     * @param ship the ship
     * @param actor who is asking
     * @param role the console
     * @param domain the command's domain
     * @return false when an owned ship refuses that command
     */
    public boolean allowsOwnedCommand(ShipKey ship, ActorKey actor, StationRole role, CommandDomain domain) {
        return ownedConsoles.allows(ship, actor, role, domain);
    }

    /**
     * Registers a listener told when leases are granted or end.
     *
     * @param listener the listener
     */
    public void addLeaseListener(StationLeaseListener listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /**
     * The server policy in force.
     *
     * @return the policy
     */
    public StationPolicy policy() {
        return policy;
    }

    /**
     * The role table in force.
     *
     * @return the permissions
     */
    public StationPermissions permissions() {
        return permissions;
    }

    /**
     * Records the live incarnation of a ship so later calls can refuse a superseded handle.
     *
     * @param ship the incarnation
     */
    @CalledIn(TickPhase.P2_APPLY_STRUCTURE_EVENTS)
    public void observe(ShipHandle ship) {
        Objects.requireNonNull(ship, "ship");
        ShipHandle known = liveHandles.get(ship.ship());
        if (known == null || ship.epoch().isAfter(known.epoch())) {
            liveHandles.put(ship.ship(), ship);
        }
        lifecycle.putIfAbsent(ship.ship(), ShipLifecycleState.ACTIVE);
    }

    /**
     * Seats an operator at a station.
     *
     * <p>Opening a later incarnation of the same transport session closes the earlier one first
     * and revokes its leases, so a reconnect cannot race its own predecessor for the stick.
     *
     * @param key the session and incarnation being opened
     * @param actor the resolved actor
     * @param ship the incarnation the caller believes is live
     * @param station the seat
     * @param access physical, remote, or a server-origin seat
     * @param tick the opening tick
     * @return the session, or the named refusal
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public StationResult<StationSession> openSession(
            SessionKey key,
            ActorKey actor,
            ShipHandle ship,
            StationId station,
            StationAccessMode access,
            TickStamp tick) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(station, "station");
        Objects.requireNonNull(access, "access");
        Objects.requireNonNull(tick, "tick");
        SessionKey live = liveIncarnation.get(key.session());
        if (live != null && live.incarnation() >= key.incarnation()) {
            return StationResult.unavailable(StationFaultCode.REPLAY_OR_SEQUENCE);
        }
        StationResult<ShipHandle> loaded = requireLoaded(ship);
        if (!loaded.isAvailable()) {
            return StationResult.unavailable(loaded.fault().orElseThrow());
        }
        Optional<StationDescriptor> descriptor = stations.descriptor(station);
        if (descriptor.isEmpty() || !descriptor.get().ship().equals(ship.ship())) {
            return StationResult.unavailable(
                    StationFault.of(StationFaultCode.WRONG_CONTEXT, ship.ship(), station));
        }
        StationResult<StationDescriptor> context = requireContext(descriptor.get(), actor, access, ship);
        if (!context.isAvailable()) {
            return StationResult.unavailable(context.fault().orElseThrow());
        }
        Set<SessionKey> crew = sessionsByShip.getOrDefault(ship.ship(), Set.of());
        boolean replacing = live != null && crew.contains(live);
        if (!replacing && crew.size() >= policy.maxSessionsPerShip()) {
            return StationResult.unavailable(
                    StationFault.of(StationFaultCode.RATE_LIMITED, ship.ship(), station));
        }
        if (live != null) {
            closeSession(live, tick, LeaseEndReason.DISCONNECTED);
        }
        StationSession session = new StationSession(
                key,
                actor,
                ship.ship(),
                station,
                descriptor.get().role(),
                access,
                SessionState.OPEN,
                tick.tick(),
                tick.tick());
        index(session);
        journalStation(ship.ship(), tick, "voidcraft:session.opened", 0L, 0L);
        return StationResult.of(session);
    }

    /**
     * Refreshes a session's activity clock and renews the leases it holds.
     *
     * @param key the session
     * @param tick the observing tick
     * @return the refreshed session, or {@code NOT_AUTHENTICATED} when it is not live
     */
    public StationResult<StationSession> touch(SessionKey key, TickStamp tick) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(tick, "tick");
        StationSession session = sessions.get(key);
        if (session == null || session.state() == SessionState.CLOSED) {
            return StationResult.unavailable(StationFaultCode.NOT_AUTHENTICATED);
        }
        if (!admitted(session)) {
            // Issue #314: a crew member taken off this ship is not renewed in her seat. The console's per-tick
            // renewal is where a held lease would otherwise live on, so the session closes here and its leases end.
            closeSession(key, tick, LeaseEndReason.NOT_CREW);
            return StationResult.unavailable(
                    StationFault.of(StationFaultCode.NOT_CREW, session.ship(), session.station()));
        }
        StationSession refreshed = session.seenAt(tick.tick());
        sessions.put(key, refreshed);
        for (StationId station : Set.copyOf(leasesBySession.getOrDefault(key, Set.of()))) {
            renew(station, key, tick);
        }
        return StationResult.of(refreshed);
    }

    /**
     * Closes one session incarnation and revokes what it held.
     *
     * @param key the session
     * @param tick the closing tick
     * @return true when a live session was closed
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public boolean closeSession(SessionKey key, TickStamp tick) {
        return closeSession(
                Objects.requireNonNull(key, "key"),
                Objects.requireNonNull(tick, "tick"),
                LeaseEndReason.DISCONNECTED);
    }

    /**
     * Closes every session an actor holds. The disconnect path.
     *
     * @param actor the departing actor
     * @param tick the disconnect tick
     * @return how many sessions were closed
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public int disconnect(ActorKey actor, TickStamp tick) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(tick, "tick");
        int closed = 0;
        for (SessionKey key : Set.copyOf(sessionsByActor.getOrDefault(actor, Set.of()))) {
            if (closeSession(key, tick, LeaseEndReason.DISCONNECTED)) {
                closed++;
            }
        }
        return closed;
    }

    /**
     * Suspends every session an actor holds, releasing their leases.
     *
     * <p>The seat is remembered and the stick is not. A corpse does not fly the ship, and a
     * respawning operator does not have to walk back to a console they never left.
     *
     * @param actor the actor who died
     * @param tick the death tick
     * @return how many sessions were suspended
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public int suspendForDeath(ActorKey actor, TickStamp tick) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(tick, "tick");
        int suspended = 0;
        for (SessionKey key : Set.copyOf(sessionsByActor.getOrDefault(actor, Set.of()))) {
            StationSession session = sessions.get(key);
            if (session == null || session.state() != SessionState.OPEN) {
                continue;
            }
            releaseAll(key, tick, LeaseEndReason.OPERATOR_DIED);
            sessions.put(key, session.in(SessionState.SUSPENDED, tick.tick()));
            journalStation(session.ship(), tick, "voidcraft:session.suspended", 0L, 0L);
            suspended++;
        }
        return suspended;
    }

    /**
     * Returns a suspended session to service without moving the operator's seat.
     *
     * @param key the session
     * @param tick the resuming tick
     * @return the reopened session, or the named refusal
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public StationResult<StationSession> resume(SessionKey key, TickStamp tick) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(tick, "tick");
        StationSession session = sessions.get(key);
        if (session == null || session.state() != SessionState.SUSPENDED) {
            return StationResult.unavailable(StationFaultCode.NOT_AUTHENTICATED);
        }
        ShipHandle ship = liveHandles.get(session.ship());
        if (ship == null) {
            return StationResult.unavailable(
                    StationFault.of(StationFaultCode.SHIP_NOT_LOADED, session.ship()));
        }
        StationResult<ShipHandle> loaded = requireLoaded(ship);
        if (!loaded.isAvailable()) {
            return StationResult.unavailable(loaded.fault().orElseThrow());
        }
        Optional<StationDescriptor> descriptor = stations.descriptor(session.station());
        if (descriptor.isEmpty()) {
            return StationResult.unavailable(
                    StationFault.of(StationFaultCode.WRONG_CONTEXT, session.ship(), session.station()));
        }
        StationSession reopened = session.in(SessionState.OPEN, tick.tick());
        sessions.put(key, reopened);
        journalStation(session.ship(), tick, "voidcraft:session.resumed", 0L, 0L);
        return StationResult.of(reopened);
    }

    /**
     * Acquires the control lease for the session's station.
     *
     * <p>An exclusive station already held by another live session is denied; it is not silently
     * taken. Re-acquiring a lease this session already holds renews it rather than minting a
     * second one.
     *
     * @param key the session
     * @param tick the acquiring tick
     * @return the lease, or the named refusal
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public StationResult<ControlLease> acquire(SessionKey key, TickStamp tick) {
        return acquire(key, tick, false);
    }

    /**
     * Takes the control lease from its current holder.
     *
     * <p>Entitled only when this session's actor also holds an open session on the same ship in a
     * role {@link StationPermissions#mayTakeOver} admits. Sitting down at a second console is not
     * entitlement.
     *
     * @param key the session
     * @param tick the acquiring tick
     * @return the lease, or the named refusal
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public StationResult<ControlLease> takeOver(SessionKey key, TickStamp tick) {
        return acquire(key, tick, true);
    }

    /**
     * Hands a held lease to another session seated at the same station.
     *
     * @param from the current holder
     * @param to the successor, which must be open at the same station and pass its context check
     * @param tick the transfer tick
     * @return the successor's lease, or the named refusal
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public StationResult<ControlLease> transfer(SessionKey from, SessionKey to, TickStamp tick) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(tick, "tick");
        Optional<ControlLease> held = leaseOf(from);
        if (held.isEmpty()) {
            return StationResult.unavailable(StationFaultCode.NO_CONTROL_LEASE);
        }
        StationSession successor = sessions.get(to);
        StationSession holder = sessions.get(from);
        if (successor == null || successor.state() != SessionState.OPEN || holder == null) {
            return StationResult.unavailable(StationFaultCode.NOT_AUTHENTICATED);
        }
        if (!successor.station().equals(holder.station())
                || !successor.ship().equals(holder.ship())) {
            return StationResult.unavailable(
                    StationFault.of(
                            StationFaultCode.WRONG_CONTEXT, successor.ship(), successor.station()));
        }
        // Everything that can refuse the successor is checked BEFORE the incumbent's lease ends.
        // Ending first and acquiring afterwards leaves a ship in flight with nobody at the helm
        // whenever the successor has walked away, gone stale, or been fenced in between — a
        // handover that fails must be a no-op, not a way to empty a station.
        ShipHandle ship = liveHandles.get(successor.ship());
        if (ship == null) {
            return StationResult.unavailable(
                    StationFault.of(StationFaultCode.SHIP_NOT_LOADED, successor.ship()));
        }
        StationResult<ShipHandle> loaded = requireLoaded(ship);
        if (!loaded.isAvailable()) {
            return StationResult.unavailable(loaded.fault().orElseThrow());
        }
        Optional<StationDescriptor> descriptor = stations.descriptor(successor.station());
        if (descriptor.isEmpty()) {
            return StationResult.unavailable(StationFault.of(
                    StationFaultCode.WRONG_CONTEXT, successor.ship(), successor.station()));
        }
        StationResult<StationDescriptor> context =
                requireContext(descriptor.get(), successor.actor(), successor.access(), ship);
        if (!context.isAvailable()) {
            return StationResult.unavailable(context.fault().orElseThrow());
        }
        end(held.get(), LeaseEndReason.TRANSFERRED, tick);
        return acquire(to, tick, false);
    }

    /**
     * Releases a lease the session holds.
     *
     * @param key the holder
     * @param tick the releasing tick
     * @return the released lease, or {@code NO_CONTROL_LEASE}
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public StationResult<ControlLease> release(SessionKey key, TickStamp tick) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(tick, "tick");
        Optional<ControlLease> held = leaseOf(key);
        if (held.isEmpty()) {
            return StationResult.unavailable(StationFaultCode.NO_CONTROL_LEASE);
        }
        end(held.get(), LeaseEndReason.RELEASED, tick);
        return StationResult.of(held.get());
    }

    /**
     * Expires lapsed leases and then lapsed sessions.
     *
     * <p>Leases are swept first so a lease that lapsed on its own clock ends as its own event
     * rather than as a side effect of the session closing after it. Both loops report
     * {@code TIMED_OUT}, so the order is not observable in the end reason; what it does decide is
     * that a listener sees the lease end while its session is still live.
     *
     * @param tick the sweeping tick
     * @return how many leases and sessions were ended
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public int expire(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        int ended = 0;
        for (ControlLease lease : liveLeases()) {
            if (lease.expiredAt(tick.tick())) {
                end(lease, LeaseEndReason.TIMED_OUT, tick);
                ended++;
            }
        }
        for (SessionKey key : List.copyOf(sessions.keySet())) {
            StationSession session = sessions.get(key);
            if (session == null) {
                continue;
            }
            long deadline = Math.addExact(session.lastActiveTick(), policy.sessionTimeoutTicks());
            if (tick.tick() >= deadline && closeSession(key, tick, LeaseEndReason.TIMED_OUT)) {
                ended++;
            }
        }
        return ended;
    }

    /**
     * One live session.
     *
     * @param key the session
     * @return the session, empty when it is not live
     */
    public Optional<StationSession> session(SessionKey key) {
        return Optional.ofNullable(sessions.get(Objects.requireNonNull(key, "key")));
    }

    /**
     * The lease one session holds.
     *
     * @param key the session
     * @return the lease, empty when the session holds none
     */
    public Optional<ControlLease> leaseOf(SessionKey key) {
        Objects.requireNonNull(key, "key");
        for (StationId station : leasesBySession.getOrDefault(key, Set.of())) {
            for (ControlLease lease : leasesByStation.getOrDefault(station, List.of())) {
                if (lease.holder().equals(key)) {
                    return Optional.of(lease);
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Every live lease on one station, in acquire order.
     *
     * @param station the station
     * @return the leases
     */
    public List<ControlLease> leasesAt(StationId station) {
        return List.copyOf(leasesByStation.getOrDefault(Objects.requireNonNull(station, "station"), List.of()));
    }

    /**
     * Every live session one actor holds, in session order.
     *
     * @param actor the actor
     * @return their sessions' keys
     */
    public List<SessionKey> sessionKeysOf(ActorKey actor) {
        Objects.requireNonNull(actor, "actor");
        List<SessionKey> held = new ArrayList<>(sessionsByActor.getOrDefault(actor, Set.of()));
        held.sort(Comparator.comparingLong(SessionKey::session).thenComparingLong(SessionKey::incarnation));
        return List.copyOf(held);
    }

    /**
     * Every live session on one ship, in session order.
     *
     * @param ship the ship
     * @return the sessions
     */
    public List<StationSession> sessionsOf(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        List<StationSession> crew = new ArrayList<>();
        for (SessionKey key : sessionsByShip.getOrDefault(ship, Set.of())) {
            StationSession session = sessions.get(key);
            if (session != null) {
                crew.add(session);
            }
        }
        crew.sort(Comparator.comparingLong((StationSession session) -> session.key().session())
                .thenComparingLong(session -> session.key().incarnation()));
        return List.copyOf(crew);
    }

    /**
     * Stage 5: is this the live incarnation, and is it in a state that admits commands?
     *
     * @param ship the incarnation named by an envelope
     * @return the live handle, or {@code SHIP_NOT_LOADED} / {@code LIFECYCLE_BUSY}
     */
    public StationResult<ShipHandle> requireLive(ShipHandle ship) {
        return requireLoaded(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * Stage 7: is the session's operator still in the context its station requires?
     *
     * <p>Re-evaluated per command rather than cached at acquire, because walking away from the
     * console is exactly the case this stage exists to catch.
     *
     * @param key the session
     * @return the station, or {@code WRONG_CONTEXT}
     */
    public StationResult<StationDescriptor> requireContext(SessionKey key) {
        Objects.requireNonNull(key, "key");
        StationSession session = sessions.get(key);
        if (session == null || session.state() != SessionState.OPEN) {
            return StationResult.unavailable(StationFaultCode.NOT_AUTHENTICATED);
        }
        Optional<StationDescriptor> descriptor = stations.descriptor(session.station());
        if (descriptor.isEmpty()) {
            return StationResult.unavailable(
                    StationFault.of(StationFaultCode.WRONG_CONTEXT, session.ship(), session.station()));
        }
        ShipHandle ship = liveHandles.get(session.ship());
        if (ship == null) {
            return StationResult.unavailable(
                    StationFault.of(StationFaultCode.SHIP_NOT_LOADED, session.ship()));
        }
        return requireContext(descriptor.get(), session.actor(), session.access(), ship);
    }

    /**
     * How many leases are live across every ship. A boundedness assertion for tests.
     *
     * @return the count
     */
    public int leaseCount() {
        return leasesByStation.values().stream().mapToInt(List::size).sum();
    }

    /**
     * How many sessions are live across every ship.
     *
     * @return the count
     */
    public int sessionCount() {
        return sessions.size();
    }

    /**
     * Applies a lifecycle transition: a fence releases leases and suspends the crew, and a
     * retirement removes them.
     *
     * @param transition the observed transition
     */
    @CalledIn(TickPhase.P0_RECONCILE_LIFECYCLE)
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        ShipKey ship = transition.after().ship();
        // The fence runs BEFORE the handle advances. `end` hands listeners the live handle, and a
        // listener is a subsystem being told about this same transition — at that moment it still
        // holds the pre-transition incarnation, so a handle taken from the successor is refused
        // `EPOCH_SUPERSEDED` and the listener's revoke silently does nothing. Advancing the handle
        // first left a fenced ship holding a live Helm control token bound to a dead lease.
        if (transition.runsLifecycleFence()) {
            for (SessionKey key : Set.copyOf(sessionsByShip.getOrDefault(ship, Set.of()))) {
                StationSession session = sessions.get(key);
                if (session == null) {
                    continue;
                }
                releaseAll(key, transition.tick(), LeaseEndReason.SHIP_FENCED);
                if (session.state() == SessionState.OPEN) {
                    sessions.put(key, session.in(SessionState.SUSPENDED, transition.tick().tick()));
                }
            }
        }
        liveHandles.put(ship, transition.after());
        lifecycle.put(ship, transition.to());
        if (transition.to() == ShipLifecycleState.RETIRED) {
            for (SessionKey key : Set.copyOf(sessionsByShip.getOrDefault(ship, Set.of()))) {
                closeSession(key, transition.tick(), LeaseEndReason.SHIP_FENCED);
            }
            sessionsByShip.remove(ship);
            liveHandles.remove(ship);
            lifecycle.remove(ship);
            journalSequence.remove(ship);
        }
        stations.onLifecycleTransition(transition);
    }

    @Override
    public void onStationUnbound(StationDescriptor station, TickStamp tick) {
        for (ControlLease lease : List.copyOf(leasesByStation.getOrDefault(station.id(), List.of()))) {
            end(lease, LeaseEndReason.STATION_REMOVED, tick);
        }
        for (SessionKey key : Set.copyOf(sessionsByShip.getOrDefault(station.ship(), Set.of()))) {
            StationSession session = sessions.get(key);
            if (session != null && session.station().equals(station.id())) {
                closeSession(key, tick, LeaseEndReason.STATION_REMOVED);
            }
        }
    }

    private StationResult<ControlLease> acquire(SessionKey key, TickStamp tick, boolean preempt) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(tick, "tick");
        StationSession session = sessions.get(key);
        if (session == null || session.state() != SessionState.OPEN) {
            return StationResult.unavailable(StationFaultCode.NOT_AUTHENTICATED);
        }
        ShipHandle ship = liveHandles.get(session.ship());
        if (ship == null) {
            return StationResult.unavailable(
                    StationFault.of(StationFaultCode.SHIP_NOT_LOADED, session.ship()));
        }
        StationResult<ShipHandle> loaded = requireLoaded(ship);
        if (!loaded.isAvailable()) {
            return StationResult.unavailable(loaded.fault().orElseThrow());
        }
        Optional<StationDescriptor> descriptor = stations.descriptor(session.station());
        if (descriptor.isEmpty()) {
            return StationResult.unavailable(
                    StationFault.of(StationFaultCode.WRONG_CONTEXT, session.ship(), session.station()));
        }
        StationResult<StationDescriptor> context =
                requireContext(descriptor.get(), session.actor(), session.access(), ship);
        if (!context.isAvailable()) {
            return StationResult.unavailable(context.fault().orElseThrow());
        }
        List<ControlLease> held = leasesByStation.computeIfAbsent(
                session.station(), ignored -> new ArrayList<>());
        for (ControlLease lease : List.copyOf(held)) {
            if (lease.holder().equals(key)) {
                return StationResult.of(renew(session.station(), key, tick).orElse(lease));
            }
        }
        StationDescriptor station = descriptor.get();
        if (station.sharing() == ControlSharing.EXCLUSIVE && !held.isEmpty()) {
            if (!preempt) {
                return StationResult.unavailable(
                        StationFault.of(
                                StationFaultCode.NO_CONTROL_LEASE, session.ship(), session.station()));
            }
            if (!entitledToTakeOver(session)) {
                return StationResult.unavailable(
                        StationFault.of(
                                StationFaultCode.NO_PERMISSION, session.ship(), session.station()));
            }
            for (ControlLease lease : List.copyOf(held)) {
                end(lease, LeaseEndReason.TAKEN_OVER, tick);
            }
            held = leasesByStation.computeIfAbsent(session.station(), ignored -> new ArrayList<>());
        }
        ControlLease lease = new ControlLease(
                nextLeaseId++,
                session.ship(),
                session.station(),
                session.role(),
                key,
                session.actor(),
                station.sharing(),
                tick.tick(),
                Math.addExact(tick.tick(), policy.leaseTimeoutTicks()));
        held.add(lease);
        leasesBySession.computeIfAbsent(key, ignored -> new LinkedHashSet<>()).add(session.station());
        sessions.put(key, session.seenAt(tick.tick()));
        journalStation(session.ship(), tick, "voidcraft:lease.granted", 0L, lease.id());
        for (StationLeaseListener listener : listeners) {
            listener.onLeaseGranted(lease, ship, tick);
        }
        return StationResult.of(lease);
    }

    /**
     * Whether a session's actor may still sit where it sits: always outside a match, and inside one only her crew or
     * a server seat (Issue #314). A membership question alone, without the proximity check, for callers that hold a
     * session and must not act through it once its actor is taken off her crew.
     *
     * @param session the session
     * @return true when its actor is admitted to its ship's stations
     */
    public boolean admitted(StationSession session) {
        Objects.requireNonNull(session, "session");
        return session.access() == StationAccessMode.SERVER || crew.admits(session.ship(), session.actor());
    }

    private boolean entitledToTakeOver(StationSession session) {
        for (SessionKey key : sessionsByActor.getOrDefault(session.actor(), Set.of())) {
            StationSession other = sessions.get(key);
            if (other == null
                    || other.state() != SessionState.OPEN
                    || !other.ship().equals(session.ship())
                    || other.key().equals(session.key())) {
                continue;
            }
            if (permissions.mayTakeOver(other.role())) {
                return true;
            }
        }
        return false;
    }

    private Optional<ControlLease> renew(StationId station, SessionKey key, TickStamp tick) {
        List<ControlLease> held = leasesByStation.get(station);
        if (held == null) {
            return Optional.empty();
        }
        for (int index = 0; index < held.size(); index++) {
            ControlLease lease = held.get(index);
            if (lease.holder().equals(key)) {
                ControlLease renewed = lease.renewed(tick.tick(), policy.leaseTimeoutTicks());
                held.set(index, renewed);
                return Optional.of(renewed);
            }
        }
        return Optional.empty();
    }

    private boolean closeSession(SessionKey key, TickStamp tick, LeaseEndReason reason) {
        StationSession session = sessions.remove(key);
        if (session == null) {
            return false;
        }
        releaseAll(key, tick, reason);
        Set<SessionKey> byShip = sessionsByShip.get(session.ship());
        if (byShip != null) {
            byShip.remove(key);
            if (byShip.isEmpty()) {
                sessionsByShip.remove(session.ship());
            }
        }
        Set<SessionKey> byActor = sessionsByActor.get(session.actor());
        if (byActor != null) {
            byActor.remove(key);
            if (byActor.isEmpty()) {
                sessionsByActor.remove(session.actor());
            }
        }
        if (key.equals(liveIncarnation.get(key.session()))) {
            liveIncarnation.remove(key.session());
        }
        journalStation(session.ship(), tick, "voidcraft:session.closed", 0L, 0L);
        return true;
    }

    private void releaseAll(SessionKey key, TickStamp tick, LeaseEndReason reason) {
        for (StationId station : Set.copyOf(leasesBySession.getOrDefault(key, Set.of()))) {
            for (ControlLease lease : List.copyOf(leasesByStation.getOrDefault(station, List.of()))) {
                if (lease.holder().equals(key)) {
                    end(lease, reason, tick);
                }
            }
        }
        leasesBySession.remove(key);
    }

    private void end(ControlLease lease, LeaseEndReason reason, TickStamp tick) {
        List<ControlLease> held = leasesByStation.get(lease.station());
        if (held == null || !held.remove(lease)) {
            return;
        }
        if (held.isEmpty()) {
            leasesByStation.remove(lease.station());
        }
        Set<StationId> owned = leasesBySession.get(lease.holder());
        if (owned != null) {
            owned.remove(lease.station());
            if (owned.isEmpty()) {
                leasesBySession.remove(lease.holder());
            }
        }
        journalStation(
                lease.ship(),
                tick,
                "voidcraft:lease.ended." + reason.name().toLowerCase(Locale.ROOT),
                0L,
                lease.id());
        ShipHandle ship = liveHandles.get(lease.ship());
        if (ship == null) {
            return;
        }
        for (StationLeaseListener listener : listeners) {
            listener.onLeaseEnded(lease, reason, ship, tick);
        }
    }

    private void index(StationSession session) {
        sessions.put(session.key(), session);
        liveIncarnation.put(session.key().session(), session.key());
        sessionsByShip.computeIfAbsent(session.ship(), key -> new LinkedHashSet<>()).add(session.key());
        sessionsByActor.computeIfAbsent(session.actor(), key -> new LinkedHashSet<>()).add(session.key());
    }

    private List<ControlLease> liveLeases() {
        List<ControlLease> leases = new ArrayList<>();
        leasesByStation.values().forEach(leases::addAll);
        return leases;
    }

    private StationResult<ShipHandle> requireLoaded(ShipHandle ship) {
        ShipHandle live = liveHandles.get(ship.ship());
        if (live == null || !live.equals(ship)) {
            return StationResult.unavailable(
                    StationFault.of(StationFaultCode.SHIP_NOT_LOADED, ship.ship()));
        }
        ShipLifecycleState state = lifecycle.get(ship.ship());
        if (state == null) {
            return StationResult.of(live);
        }
        return switch (state) {
            case ACTIVE -> StationResult.of(live);
            case QUIESCING, RECONCILING, SUSPENDED -> StationResult.unavailable(
                    StationFault.of(StationFaultCode.LIFECYCLE_BUSY, ship.ship()));
            default -> StationResult.unavailable(
                    StationFault.of(StationFaultCode.SHIP_NOT_LOADED, ship.ship()));
        };
    }

    /**
     * Stage 7, through the Ship API port ADR-0002 required Issue #6 to define for exactly this.
     *
     * <p>The port answers a question rather than returning a position, and that is the security
     * property: a stage that received "the actor is at (x, y, z)" would let anyone who can run a
     * proximity check locate every crew member aboard. Every non-{@code WITHIN} verdict — out of
     * range, on another ship, not embodied at all — collapses to one {@code WRONG_CONTEXT}, so
     * the refusal does not report where a crew member went either.
     */
    private StationResult<StationDescriptor> requireContext(
            StationDescriptor station, ActorKey actor, StationAccessMode access, ShipHandle ship) {
        // Issue #314, ADR-0120 D5: a match ship's consoles are offered only to her own crew. Checked here, so it
        // holds on opening a session, on every acquisition and Captain takeover, on a handover's successor, and on
        // every command's stage 7: a crew member reassigned to another ship loses this one's consoles on their next
        // press, not on their next sitting down. A server seat has no actor of its own; it acts for the ship it sits
        // on, so it is that ship's crew and on her side. Outside a match this admits everyone, as before.
        if (access != StationAccessMode.SERVER && !crew.admits(ship.ship(), actor)) {
            return StationResult.unavailable(
                    StationFault.of(StationFaultCode.NOT_CREW, ship.ship(), station.id()));
        }
        if (access != StationAccessMode.SERVER && !ownedConsoles.allows(ship.ship(), actor, station.role())) {
            return StationResult.unavailable(
                    StationFault.of(StationFaultCode.NOT_CREW, ship.ship(), station.id()));
        }
        if (access == StationAccessMode.SERVER) {
            // A server-origin seat has no body for the proximity port to measure. Everything else
            // that decides whether a command applies — the descriptor, the loaded ship, the lease,
            // the role table, and the handler — is still checked by the caller of this method.
            return StationResult.of(station);
        }
        if (access == StationAccessMode.REMOTE) {
            return policy.allowsRemote(station.role())
                    ? StationResult.of(station)
                    : StationResult.unavailable(
                            StationFault.of(StationFaultCode.WRONG_CONTEXT, ship.ship(), station.id()));
        }
        var verdict = proximity.evaluate(
                new ProximityQuery(actor, ship, station.cell(), policy.proximityMetres()));
        if (!verdict.isAvailable() || verdict.orElseThrow() != ProximityVerdict.WITHIN) {
            return StationResult.unavailable(
                    StationFault.of(StationFaultCode.WRONG_CONTEXT, ship.ship(), station.id()));
        }
        return StationResult.of(station);
    }

    private void journalStation(
            ShipKey ship, TickStamp tick, String cause, long sequence, long leaseId) {
        if (journal.isEmpty()) {
            return;
        }
        long next = journalSequence.merge(ship, 1L, Long::sum);
        journal.get().append(new BoundedCausalJournal.Draft(
                ship,
                tick,
                CausalKind.STATION_COMMAND,
                cause,
                InvalidationTopic.STATION_STATE,
                Optional.empty(),
                Optional.empty(),
                0L,
                next,
                new CausalOutcome.StationCommand(
                        cause, CommandStatus.APPLIED, Optional.empty(), sequence, leaseId),
                Set.of(CausalConsumer.PRESENTATION, CausalConsumer.DIAGNOSTIC, CausalConsumer.TEST),
                CausalSeverity.INFO));
    }
}
