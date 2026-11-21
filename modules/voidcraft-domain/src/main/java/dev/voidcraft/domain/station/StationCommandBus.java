package dev.voidcraft.domain.station;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandDisposition;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The one command pipeline every operator uses, in ADR-0002 Decision D5's stage order.
 *
 * <p>Submission runs stages 0 to 3 — session identity and membership, the per-incarnation
 * submission budget, the replay watermark, and payload shape — and nothing else. Those stages
 * read no authoritative ship state, so a forged, non-member, rate-limited, malformed, or replayed
 * submission cannot be used to discover whether a ship, station, or component exists.
 *
 * <p><b>Nothing is allocated under an unauthenticated claim.</b> The per-session queue and its
 * counters are created only after the claimed session resolves to a live one. A reviewer of
 * ADR-0002 revision 4 produced a thousand rate-map entries from a thousand forged session ids
 * against a declared maximum of sixty-four; allocating after authentication is what prevents it.
 *
 * <p><b>The replay watermark advances only when an envelope is actually queued.</b> An envelope
 * refused by a full action queue may therefore be legitimately resubmitted under the same
 * sequence, while a delayed lower sequence can never reach the coalescing slot and rewind newer
 * queued work.
 *
 * <p>Draining runs stages 5 to 10 and then the handler. Envelopes are drained in per-session
 * sequence order <b>across both queues</b>, and sequences from different sessions are never
 * compared: doing either wrong turns ordinary interleaved play into a rejected replay attack.
 *
 * <p>A kind exists only together with its handler. {@link #start()} refuses to run with a
 * declared kind that has none, so no command can be acknowledged {@code APPLIED} by a pipeline
 * that never applied it.
 */
@CalledOn(ThreadRole.GAME)
public final class StationCommandBus {

    private final StationProtocol protocol;
    private final Optional<BoundedCausalJournal> journal;
    private final List<StationCommandKind> declared;
    private final Map<StationCommandKind, StationCommandHandler> handlers = new LinkedHashMap<>();
    private final Map<SessionKey, SessionQueue> queues = new LinkedHashMap<>();
    private final Map<ShipKey, Long> journalSequence = new LinkedHashMap<>();
    private ConsoleClaims claims = new ConsoleClaims();
    private boolean started;

    /**
     * @param protocol the session and lease authority
     * @param declared every command kind this server intends to serve
     */
    public StationCommandBus(StationProtocol protocol, List<StationCommandKind> declared) {
        this(protocol, declared, Optional.empty());
    }

    /**
     * @param protocol the session and lease authority
     * @param declared every command kind this server intends to serve
     * @param journal optional bounded audit journal
     */
    public StationCommandBus(
            StationProtocol protocol,
            List<StationCommandKind> declared,
            Optional<BoundedCausalJournal> journal) {
        this.protocol = Objects.requireNonNull(protocol, "protocol");
        this.declared = List.copyOf(Objects.requireNonNull(declared, "declared"));
        this.journal = Objects.requireNonNull(journal, "journal");
    }

    /**
     * Uses the server's console claims at stage 6 (ADR-0132), once, before {@link #start()}. Without it the bus has an
     * empty set of claims of its own, so every rig that does not compose claims behaves exactly as before.
     *
     * @param composed the claims
     */
    public void useClaims(ConsoleClaims composed) {
        if (started) {
            throw new IllegalStateException("claims must be composed before start()");
        }
        this.claims = Objects.requireNonNull(composed, "composed");
    }

    private volatile java.util.function.BiPredicate<dev.voidcraft.model.ship.ShipKey, CommandDomain> domainHold =
            (ship, domain) -> false;

    /**
     * Holds whole command domains on a ship while some state of hers forbids them (Issue #43, ADR-0171 D3: a ship in
     * warp takes no FLIGHT, WEAPONS, TRACTOR or TRANSPORTER command). A held domain is refused at stage 6 with {@link
     * StationFaultCode#WRONG_CONTEXT}, after identity and permission and before the lease, so a press that cannot act
     * now is never queued. Without it nothing is held.
     *
     * @param hold whether a domain is held on a ship now
     */
    public void useDomainHold(java.util.function.BiPredicate<dev.voidcraft.model.ship.ShipKey, CommandDomain> hold) {
        this.domainHold = Objects.requireNonNull(hold, "hold");
    }

    /**
     * Registers one handler.
     *
     * @param handler the handler
     */
    public void register(StationCommandHandler handler) {
        Objects.requireNonNull(handler, "handler");
        if (started) {
            throw new IllegalStateException("handlers must be registered before start()");
        }
        StationCommandHandler previous = handlers.put(handler.kind(), handler);
        if (previous != null) {
            throw new IllegalStateException("duplicate handler for " + handler.kind());
        }
    }

    /**
     * Checks the startup invariant: every declared kind has a handler.
     *
     * <p>Missing coverage fails startup rather than becoming a runtime {@code NO_HANDLER}
     * outcome, so an unimplemented kind cannot be reached by a client at all.
     *
     * @throws IllegalStateException when a declared kind has no handler
     */
    public void start() {
        List<StationCommandKind> missing =
                declared.stream().filter(kind -> !handlers.containsKey(kind)).toList();
        if (!missing.isEmpty()) {
            throw new IllegalStateException("declared command kinds without a handler: " + missing);
        }
        started = true;
    }

    /**
     * Stages 0 to 3, then queueing. Authoritative ship state is not read here.
     *
     * @param envelope the submitted command
     * @param tick the submitting tick
     * @return {@code ACCEPTED}, or the named refusal
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public CommandAcknowledgement submit(CommandEnvelope envelope, TickStamp tick) {
        Objects.requireNonNull(envelope, "envelope");
        Objects.requireNonNull(tick, "tick");
        requireStarted();
        Optional<StationSession> resolved = protocol.session(envelope.session());
        if (resolved.isEmpty() || resolved.get().state() != SessionState.OPEN) {
            return refuse(envelope, tick, StationFaultCode.NOT_AUTHENTICATED);
        }
        StationSession session = resolved.get();
        // Membership and seat are session facts, checked before any ship state is read. A
        // non-member is refused identically whether or not the ship exists, so neither the ship
        // nor the station in the envelope can be probed for existence here.
        if (!session.ship().equals(envelope.ship().ship())
                || !session.station().equals(envelope.station())) {
            return refuse(envelope, tick, StationFaultCode.NOT_AUTHENTICATED);
        }
        SessionQueue queue = queues.computeIfAbsent(envelope.session(), key -> new SessionQueue());
        if (queue.lastTick != tick.tick()) {
            queue.lastTick = tick.tick();
            queue.submissionsThisTick = 0;
        }
        if (queue.submissionsThisTick >= protocol.policy().maxSubmissionsPerTick()) {
            return refuse(envelope, tick, StationFaultCode.RATE_LIMITED);
        }
        // The budget is spent before the watermark is consulted, so a flood of replays costs the
        // sender its own submissions for the tick rather than buying unlimited comparisons. This
        // is the same choice PowerCommands documents: a refused command still cost validation
        // work, and only a successful one advances the watermark, so a legitimately reordered
        // packet can be resubmitted next tick.
        queue.submissionsThisTick++;
        if (envelope.sequence() <= queue.watermark) {
            return refuse(envelope, tick, StationFaultCode.REPLAY_OR_SEQUENCE);
        }
        StationCommandHandler handler = handlers.get(envelope.kind());
        if (handler == null || !handler.accepts(envelope.payload(), envelope.target())) {
            return refuse(envelope, tick, StationFaultCode.MALFORMED);
        }
        if (envelope.kind().disposition() == CommandDisposition.ACTION
                || envelope.payload() instanceof CommandPayload.EngageAllNullstarTogglePayload) {
            if (queue.actions.size() >= protocol.policy().maxQueuedActions()) {
                // An action queue refuses new work rather than dropping queued work, and the
                // watermark has not advanced, so this envelope may be resubmitted unchanged.
                return refuse(envelope, tick, StationFaultCode.RATE_LIMITED);
            }
            queue.actions.addLast(envelope);
        } else {
            CommandEnvelope superseded =
                    queue.desired.put(new CoalesceKey(envelope.kind(), envelope.target()), envelope);
            if (superseded != null) {
                recordSupersession(queue, session, superseded, tick);
            }
        }
        queue.watermark = envelope.sequence();
        return new CommandAcknowledgement(
                envelope.session(),
                envelope.sequence(),
                envelope.kind(),
                CommandStatus.ACCEPTED,
                Optional.empty(),
                tick.tick(),
                0L);
    }

    /**
     * Stages 5 to 10 and application, plus this tick's supersession acknowledgements.
     *
     * @param tick the draining tick
     * @return every acknowledgement decided this tick, in per-session sequence order
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public List<CommandAcknowledgement> drain(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        requireStarted();
        List<CommandAcknowledgement> acknowledgements = new ArrayList<>();
        for (SessionKey key : List.copyOf(queues.keySet())) {
            SessionQueue queue = queues.get(key);
            acknowledgements.addAll(queue.supersessions);
            queue.supersessions.clear();
            queue.collapsedSupersessions = 0L;
            Optional<StationSession> resolved = protocol.session(key);
            if (resolved.isEmpty()) {
                // The session went away between submit and drain. Its queued work is invalid,
                // and its per-session state is released rather than retained for an id that can
                // never return: a closed incarnation is never reopened.
                for (CommandEnvelope envelope : pendingOf(queue)) {
                    acknowledgements.add(reject(
                            envelope, tick, StationFaultCode.LIFECYCLE_INVALIDATED, 0L));
                }
                queues.remove(key);
                continue;
            }
            for (CommandEnvelope envelope : pendingOf(queue)) {
                acknowledgements.add(dispatch(envelope, resolved.get(), tick));
            }
            queue.desired.clear();
            queue.actions.clear();
        }
        return List.copyOf(acknowledgements);
    }

    /**
     * Invalidates every queued envelope for one ship after a lifecycle fence.
     *
     * @param ship the fenced ship
     * @param tick the fencing tick
     * @return the invalidation acknowledgements
     */
    @CalledIn(TickPhase.P0_RECONCILE_LIFECYCLE)
    public List<CommandAcknowledgement> invalidate(ShipKey ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        List<CommandAcknowledgement> acknowledgements = new ArrayList<>();
        for (SessionQueue queue : queues.values()) {
            for (CommandEnvelope envelope : pendingOf(queue)) {
                if (envelope.ship().ship().equals(ship)) {
                    acknowledgements.add(
                            reject(envelope, tick, StationFaultCode.LIFECYCLE_INVALIDATED, 0L));
                }
            }
            queue.desired.entrySet().removeIf(entry -> entry.getValue().ship().ship().equals(ship));
            queue.actions.removeIf(envelope -> envelope.ship().ship().equals(ship));
        }
        return List.copyOf(acknowledgements);
    }

    /**
     * Drops the audit-sequence counter for a retired ship.
     *
     * <p>Without this the counter map is the one structure here that grows with every ship the
     * server has ever loaded rather than with live crew. {@link StationProtocol} already prunes
     * its own counter on retirement; this is the same rule applied to the bus, and
     * {@link StationTickDriver} is what calls it.
     *
     * @param ship the retired ship
     */
    public void releaseShip(ShipKey ship) {
        journalSequence.remove(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * How many ships the bus is holding an audit-sequence counter for. A boundedness assertion.
     *
     * @return the count
     */
    public int auditedShipCount() {
        return journalSequence.size();
    }

    /**
     * How many supersessions were collapsed into a diagnostic count for one session this tick.
     *
     * <p>This is a bounded per-session diagnostic, not a client acknowledgement and not a wire
     * payload. ADR-0002 is explicit that collapsed accounting must not be claimed as either.
     *
     * @param key the session
     * @return the collapsed count, zero when the record had room
     */
    public long collapsedSupersessions(SessionKey key) {
        SessionQueue queue = queues.get(Objects.requireNonNull(key, "key"));
        return queue == null ? 0L : queue.collapsedSupersessions;
    }

    /**
     * How many per-session queues are allocated. A boundedness assertion for tests.
     *
     * @return the count
     */
    public int queueCount() {
        return queues.size();
    }

    private CommandAcknowledgement dispatch(
            CommandEnvelope envelope, StationSession session, TickStamp tick) {
        var live = protocol.requireLive(envelope.ship());
        if (!live.isAvailable()) {
            return reject(envelope, tick, live.fault().orElseThrow().code(), 0L);
        }
        CommandDomain domain = envelope.kind().domain();
        // ADR-0132: a session may also use a domain its role lacks while it holds the Captain's claim on it, and no
        // other session on the ship may use a claimed domain until it is handed back.
        if (!protocol.permissions().allows(session.role(), domain)
                && !claims.holds(envelope.session(), envelope.ship().ship(), domain)) {
            return reject(envelope, tick, StationFaultCode.NO_PERMISSION, 0L);
        }
        if (!session.serverSeat() && !protocol.allowsOwnedCommand(
                session.ship(), session.actor(), session.role(), domain)) {
            return reject(envelope, tick, StationFaultCode.NO_PERMISSION, 0L);
        }
        if (claims.claimedByOther(envelope.session(), envelope.ship().ship(), domain)) {
            return reject(envelope, tick, StationFaultCode.DOMAIN_CLAIMED, 0L);
        }
        if (domainHold.test(envelope.ship().ship(), domain)) {
            return reject(envelope, tick, StationFaultCode.WRONG_CONTEXT, 0L);
        }
        // A watching Tactical seat may change this one automation setting without taking its lease.
        // All authentication, WEAPONS permission, ownership, claim and context checks still apply.
        if (envelope.kind().equals(dev.voidcraft.model.station.StationCommandKinds.WEAPON_SET_ENGAGE_ALL)
                && envelope.payload() instanceof CommandPayload.EngageAllNullstarTogglePayload) {
            var context = protocol.requireContext(envelope.session());
            if (!context.isAvailable()) {
                return reject(envelope, tick, context.fault().orElseThrow().code(), 0L);
            }
            EngageAllHandler handler = (EngageAllHandler) handlers.get(envelope.kind());
            boolean holdsLease = protocol.leaseOf(envelope.session())
                    .filter(held -> held.station().equals(envelope.station()))
                    .filter(held -> held.ship().equals(envelope.ship().ship()))
                    .filter(held -> !held.expiredAt(tick.tick())).isPresent();
            if (!holdsLease && !handler.acceptsWatcher(session.ship())) {
                return reject(envelope, tick, StationFaultCode.NO_CONTROL_LEASE, 0L);
            }
            Optional<StationFault> fault = handler.toggleNullstar(envelope, session);
            if (fault.isPresent()) {
                return reject(envelope, tick, fault.orElseThrow().code(), 0L);
            }
            protocol.touch(envelope.session(), tick);
            long audit = journal(session.ship(), tick, envelope.kind().id(), CommandStatus.APPLIED,
                    Optional.empty(), envelope.sequence(), 0L, CausalSeverity.INFO);
            return new CommandAcknowledgement(envelope.session(), envelope.sequence(), envelope.kind(),
                    CommandStatus.APPLIED, Optional.empty(), tick.tick(), audit);
        }
        Optional<ControlLease> lease = protocol.leaseOf(envelope.session())
                .filter(held -> held.station().equals(envelope.station()))
                .filter(held -> held.ship().equals(envelope.ship().ship()))
                .filter(held -> !held.expiredAt(tick.tick()));
        if (lease.isEmpty()) {
            return reject(envelope, tick, StationFaultCode.NO_CONTROL_LEASE, 0L);
        }
        AdmittedCommand admitted = new AdmittedCommand(envelope, session, lease.get(), tick);
        StationCommandHandler handler = handlers.get(envelope.kind());
        // Stage 6's second half. It is here rather than after stage 7 so the stage order the audit
        // reports stays the order ADR-0002 D5 names: a permission answer must not arrive after a
        // context answer. It reads the envelope only; see StationCommandHandler.authorize.
        Optional<StationFault> entitled = handler.authorize(admitted, protocol.permissions());
        if (entitled.isPresent()) {
            // The lease is already resolved, so the audit row carries it. A refusal that dropped it
            // would be the one refusal in the pipeline that could not be traced back to a crew
            // member, which is the opposite of what an entitlement is for.
            return reject(envelope, tick, entitled.get().code(), lease.get().id());
        }
        var context = protocol.requireContext(envelope.session());
        if (!context.isAvailable()) {
            return reject(envelope, tick, context.fault().orElseThrow().code(), 0L);
        }
        Optional<StationFault> target = handler.resolveTarget(admitted);
        if (target.isPresent()) {
            return reject(envelope, tick, target.get().code(), lease.get().id());
        }
        Optional<StationFault> applied = handler.apply(admitted);
        if (applied.isPresent()) {
            return reject(envelope, tick, applied.get().code(), lease.get().id());
        }
        protocol.touch(envelope.session(), tick);
        long audit = journal(
                session.ship(),
                tick,
                envelope.kind().id(),
                CommandStatus.APPLIED,
                Optional.empty(),
                envelope.sequence(),
                lease.get().id(),
                CausalSeverity.INFO);
        return new CommandAcknowledgement(
                envelope.session(),
                envelope.sequence(),
                envelope.kind(),
                CommandStatus.APPLIED,
                Optional.empty(),
                tick.tick(),
                audit);
    }

    private void recordSupersession(
            SessionQueue queue, StationSession session, CommandEnvelope superseded, TickStamp tick) {
        long audit = journal(
                session.ship(),
                tick,
                superseded.kind().id(),
                CommandStatus.SUPERSEDED,
                Optional.of(StationFaultCode.SUPERSEDED),
                superseded.sequence(),
                0L,
                CausalSeverity.INFO);
        if (queue.supersessions.size() >= protocol.policy().maxSupersessionRecords()) {
            queue.collapsedSupersessions++;
            return;
        }
        queue.supersessions.add(new CommandAcknowledgement(
                superseded.session(),
                superseded.sequence(),
                superseded.kind(),
                CommandStatus.SUPERSEDED,
                Optional.of(StationFaultCode.SUPERSEDED),
                tick.tick(),
                audit));
    }

    private CommandAcknowledgement refuse(
            CommandEnvelope envelope, TickStamp tick, StationFaultCode reason) {
        // Submission-stage refusals are deliberately not journaled: the ship in the envelope is
        // a claim at this point, and appending under a claimed ship would let an unauthenticated
        // submitter write entries into another ship's bounded journal.
        return new CommandAcknowledgement(
                envelope.session(),
                envelope.sequence(),
                envelope.kind(),
                CommandStatus.REJECTED,
                Optional.of(reason),
                tick.tick(),
                0L);
    }

    private CommandAcknowledgement reject(
            CommandEnvelope envelope, TickStamp tick, StationFaultCode reason, long leaseId) {
        long audit = journal(
                envelope.ship().ship(),
                tick,
                envelope.kind().id(),
                CommandStatus.REJECTED,
                Optional.of(reason),
                envelope.sequence(),
                leaseId,
                CausalSeverity.WARNING);
        return new CommandAcknowledgement(
                envelope.session(),
                envelope.sequence(),
                envelope.kind(),
                CommandStatus.REJECTED,
                Optional.of(reason),
                tick.tick(),
                audit);
    }

    private long journal(
            ShipKey ship,
            TickStamp tick,
            String kindId,
            CommandStatus status,
            Optional<StationFaultCode> reason,
            long sequence,
            long leaseId,
            CausalSeverity severity) {
        if (journal.isEmpty()) {
            return 0L;
        }
        long next = journalSequence.merge(ship, 1L, Long::sum);
        journal.get().append(new BoundedCausalJournal.Draft(
                ship,
                tick,
                CausalKind.STATION_COMMAND,
                kindId,
                InvalidationTopic.STATION_STATE,
                Optional.empty(),
                Optional.empty(),
                0L,
                next,
                new CausalOutcome.StationCommand(kindId, status, reason, sequence, leaseId),
                Set.of(CausalConsumer.DIAGNOSTIC, CausalConsumer.TEST),
                severity));
        return next;
    }

    private static List<CommandEnvelope> pendingOf(SessionQueue queue) {
        List<CommandEnvelope> pending = new ArrayList<>(queue.desired.values());
        pending.addAll(queue.actions);
        // One order across both queues. Draining actions first would let an action advance the
        // session's replay window past a correctly sequenced desired-state command still waiting
        // in the other queue.
        pending.sort(Comparator.comparingLong(CommandEnvelope::sequence));
        return pending;
    }

    private void requireStarted() {
        if (!started) {
            throw new IllegalStateException("start() must run before commands are admitted");
        }
    }

    /**
     * What makes two desired-state envelopes the same desired state.
     *
     * <p>ADR-0002 says coalescing is per kind, and its examples — throttle, heading — name no
     * target, so kind alone identified the state. A targeted desired-state command does not work
     * that way: "consumer A is high priority" and "consumer B is low priority" are two states,
     * not one state set twice, and collapsing them on kind alone would silently discard the first
     * consumer's band. The key is therefore {@code (kind, target)}, which still coalesces only
     * within a kind and still never lets an action coalesce at all.
     *
     * @param kind the command kind
     * @param target what it is aimed at
     */
    private record CoalesceKey(StationCommandKind kind, CommandTarget target) {
    }

    /** Bounded per-session admission state, allocated only after authentication. */
    private static final class SessionQueue {
        private final Map<CoalesceKey, CommandEnvelope> desired = new LinkedHashMap<>();
        private final Deque<CommandEnvelope> actions = new ArrayDeque<>();
        private final List<CommandAcknowledgement> supersessions = new ArrayList<>();
        private long watermark;
        private long lastTick = Long.MIN_VALUE;
        private int submissionsThisTick;
        private long collapsedSupersessions;
    }
}
