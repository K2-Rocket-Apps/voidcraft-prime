package dev.voidcraft.verification.issue2.tick;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * The single authoritative command surface from ADR-0002, Decision D5.
 *
 * <p>Humans, automation, NPC crew, and enemy command logic submit the same
 * envelope through the same validation stages. The only differences are
 * transport, authentication, and rate policy.</p>
 *
 * <p>Revision 3 closed five further review findings: the supersession record is
 * a bounded queue with a per-session overflow counter rather than an unbounded
 * list a client could grow at will; the rate limit is applied at submission
 * rather than at validation, so amplification cannot happen before the limit
 * runs; both queues report what they evict, with the reason that actually
 * applies; and envelopes are drained in per-session sequence order across both
 * queues so an action can no longer make a correctly sequenced desired-state
 * command look like a replay.</p>
 *
 * <p>Revision 5 removed the control-version freshness stage rather than
 * patching it a third time: the value it validated was never replicated or
 * persisted, so no wire-driven client could satisfy it. Issue #6 owns it now,
 * together with the client contract it depends on.</p>
 *
 * <p>Revision 6 rotates admission across the finite set of queued sessions,
 * makes station leases belong to an exact session incarnation, and keeps
 * supersession overflow as bounded diagnostic accounting. The collapsed count
 * is deliberately not presented as a client acknowledgement; the bounded
 * per-envelope record is the acknowledgement surface.</p>
 */
public final class CommandPipeline {

    public enum ActorKind {
        PLAYER,
        AUTOMATION,
        NPC,
        ENEMY_AI,
        ADMIN
    }

    /**
     * Requests, never outcomes. {@code idempotent} marks a desired-state command
     * whose newer instance fully supersedes an older one; an action may never
     * coalesce, because losing one of two action requests is not the same as
     * losing one of two throttle settings.
     *
     * <p>Only the kinds this model actually applies are declared: one
     * desired-state kind and one action kind, which between them exercise
     * coalescing, the non-coalescing action queue, the fence, cross-queue
     * sequencing, and the target-entitlement stage. Earlier revisions declared
     * twelve kinds, registered all twelve as handlers, applied one, and
     * acknowledged the other eleven {@code APPLIED} — a fake success path.
     * The full operator surface (heading, power priority, shield allocation,
     * weapons, doors, repair, scan, warp, station claims) is Issue #6's Ship
     * API contract; a kind is added here when its application logic is
     * modelled, never before.</p>
     */
    public enum CommandKind {
        SET_THROTTLE(true),
        REQUEST_TARGET_LOCK(false);

        private final boolean idempotent;

        CommandKind(boolean idempotent) {
            this.idempotent = idempotent;
        }

        public boolean idempotent() {
            return idempotent;
        }
    }

    public enum Rejection {
        NOT_AUTHENTICATED,
        RATE_LIMITED,
        MALFORMED,
        REPLAY_OR_SEQUENCE,
        SHIP_NOT_LOADED,
        LIFECYCLE_BUSY,
        NO_PERMISSION,
        NO_CONTROL_LEASE,
        WRONG_CONTEXT,
        /** Merged on purpose: "no such target" and "not discovered" must be indistinguishable. */
        TARGET_UNAVAILABLE,
        INSUFFICIENT_RESOURCE,
        COMPONENT_UNAVAILABLE,
        /** Replaced by a newer desired-state command from the same session. */
        SUPERSEDED,
        /** Discarded because the ship left ACTIVE before the command could take effect. */
        LIFECYCLE_INVALIDATED
    }

    /** Server-side session facts. Nothing here may come from the wire envelope. */
    public record Session(long sessionId, long incarnation, long actorId, ActorKind actorKind,
                          Set<Long> memberShips) {
    }

    /** A station lease belongs to one authenticated connection, not merely to its actor. */
    private record LeaseHolder(long sessionId, long incarnation, long actorId) {
    }

    /**
     * The wire envelope. It carries a claim of identity, never identity itself.
     *
     * <p>Earlier revisions carried an {@code observedStateVersion} here and
     * validated it against a server-internal control version — a value that was
     * never replicated to any client and never persisted, so no real client
     * could obtain the token the check demanded, and the scenario passed only
     * because the test helper read it out of the server. Version-based freshness
     * is deferred to Issue #6, which owns the client contract that would have to
     * replicate and persist it; see ADR-0002 stage 8.</p>
     */
    public record Envelope(long sessionId,
                           long incarnation,
                           long sequence,
                           CommandKind kind,
                           long shipId,
                           String station,
                           long targetId,
                           Map<String, Long> arguments) {
    }

    /** A validated command, tagged with the lifecycle epoch it was validated under. */
    public record Command(Envelope envelope, long actorId, ActorKind actorKind, long shipEpoch) {

        public long sequence() {
            return envelope.sequence();
        }

        public CommandKind kind() {
            return envelope.kind();
        }

        public long shipId() {
            return envelope.shipId();
        }
    }

    public record Rejected(Envelope envelope, long actorId, Rejection reason) {
    }

    public record Outcome(List<Command> accepted, List<Rejected> rejected) {
    }

    /** Name shapes that would turn a request surface into an outcome surface. */
    private static final List<String> OUTCOME_MARKERS = List.of(
            "APPLY_", "INFLICT_", "DEAL_", "SET_HEALTH", "SET_DAMAGE", "SET_HULL", "SET_THRUST",
            "SET_SHIELD_STRENGTH", "SET_SHIELD_CHARGE", "SET_PRESSURE", "SET_POWER_OUTPUT",
            "DESTROY_", "KILL_", "REMOVE_BLOCK", "PLACE_BLOCK", "BREACH_", "GRANT_",
            "REPORT_HIT", "CONFIRM_", "_RESULT", "_OUTCOME");

    private final BoundedQueue<Envelope> desiredState;
    private final BoundedQueue<Envelope> actions;
    private final BoundedQueue<Rejected> supersededPending;
    private final Map<Long, Session> sessions = new TreeMap<>();
    private final Map<Long, Long> lastSequenceBySession = new TreeMap<>();
    private final Map<Long, Long> highestReceivedSequence = new TreeMap<>();
    private final Map<Long, Integer> submissionsThisWindow = new TreeMap<>();
    private final Map<Long, Long> unreportedSupersessions = new TreeMap<>();
    private final Map<Long, Set<String>> permissions = new TreeMap<>();
    private final Map<String, LeaseHolder> stationLeases = new LinkedHashMap<>();
    private final Map<Long, Set<Long>> sensorEntitlements = new TreeMap<>();
    private final Map<Rejection, Long> rejectionCounts = new LinkedHashMap<>();
    private final Map<CommandKind, Handler> handlers = new LinkedHashMap<>();
    private final int perSessionSubmitLimit;
    private final int validationBudget;
    private long nextIncarnation;
    /**
     * The last session admission served, held as a session <em>identity</em>
     * rather than an ordinal position in the ready set.
     *
     * <p>Revision 6 stored an index into the sorted ready set. That set changes
     * between polls, because a session leaves it as its last envelope drains and
     * rejoins it when the transport delivers again — and {@code submit} is
     * deliberately not phase-guarded. An index is therefore a position in a list
     * that is not the same list next time: with sessions 1 and 100 churning, the
     * cursor alternated between two positions that never landed on a session
     * queued the whole time, starving it permanently (review J, J-01). This is
     * the same mistake the interaction rotation made when it aliased ship ids
     * through a modulus, so the fix is the same: rotate over identity.</p>
     */
    private final TreeSet<Long> admissionRound = new TreeSet<>();

    public CommandPipeline(int desiredStateCapacity,
                           int actionCapacity,
                           int perSessionSubmitLimit,
                           int validationBudget) {
        this.desiredState = new BoundedQueue<>("commands-desired-state", desiredStateCapacity,
                BoundedQueue.Overflow.COALESCE,
                envelope -> envelope.sessionId() + ":" + envelope.shipId() + ":" + envelope.kind());
        this.actions = new BoundedQueue<>("commands-actions", actionCapacity,
                BoundedQueue.Overflow.REJECT_NEW, null);
        this.supersededPending = new BoundedQueue<>("commands-superseded", desiredStateCapacity,
                BoundedQueue.Overflow.REJECT_NEW, null);
        this.desiredState.onSuperseded(this::recordSuperseded);
        this.perSessionSubmitLimit = perSessionSubmitLimit;
        this.validationBudget = validationBudget;
    }

    /**
     * Records a superseded envelope for acknowledgement. When the bounded record
     * is full the fact is kept as a per-session diagnostic count rather than as one entry
     * per envelope: a client that supersedes its own command a hundred thousand
     * times between ticks must not be able to allocate a hundred thousand
     * rejection records, journal entries, and acknowledgements inside one phase.
     * The count is traced and cleared at validation; it is not an
     * acknowledgement or wire payload.
     */
    private void recordSuperseded(Envelope envelope) {
        Session session = sessions.get(envelope.sessionId());
        long actorId = session == null ? 0L : session.actorId();
        rejectionCounts.merge(Rejection.SUPERSEDED, 1L, Long::sum);
        if (!supersededPending.offer(new Rejected(envelope, actorId, Rejection.SUPERSEDED))) {
            unreportedSupersessions.merge(envelope.sessionId(), 1L, Long::sum);
        }
    }

    /** Supersessions collapsed into a count because the bounded record was full. */
    public long unreportedSupersessions(long sessionId) {
        return unreportedSupersessions.getOrDefault(sessionId, 0L);
    }

    /**
     * Structural check that the shared command surface stays request-shaped.
     *
     * <p>This is a name-shape guard, not a proof. The real guarantee is D1: no
     * module that handles a command can reach an API that sets an outcome.</p>
     */
    public static void assertRequestShaped(List<String> commandNames) {
        for (String raw : commandNames) {
            String name = raw.toUpperCase(Locale.ROOT);
            for (String marker : OUTCOME_MARKERS) {
                if (name.contains(marker)) {
                    throw new SpecViolation("command " + raw
                            + " names an outcome; clients, NPCs, and enemy logic may request actions only");
                }
            }
        }
    }

    public static List<String> declaredCommandNames() {
        List<String> names = new ArrayList<>();
        for (CommandKind kind : CommandKind.values()) {
            names.add(kind.name());
        }
        return List.copyOf(names);
    }

    /**
     * The application logic behind a command kind. It runs in P6 against
     * authoritative state, and only a command it has actually applied is
     * acknowledged {@code APPLIED} — an acknowledgement must describe a
     * committed effect, not a registration.
     */
    @FunctionalInterface
    public interface Handler {
        void apply(Command command);
    }

    /** Every command kind must have a real handler, or acceptance would be a lie. */
    public void registerHandler(CommandKind kind, Handler handler) {
        handlers.put(kind, handler);
    }

    /** Applies a validated command; startup coverage guarantees the handler exists. */
    public void handle(Command command) {
        Handler handler = handlers.get(command.kind());
        if (handler == null) {
            throw new SpecViolation("no handler registered for " + command.kind()
                    + "; startup handler coverage was violated");
        }
        handler.apply(command);
    }

    public void assertHandlerCoverage() {
        List<String> missing = new ArrayList<>();
        for (CommandKind kind : CommandKind.values()) {
            if (!handlers.containsKey(kind)) {
                missing.add(kind.name());
            }
        }
        if (!missing.isEmpty()) {
            throw new SpecViolation("no handler registered for command kinds " + missing
                    + "; accepting a command the tick cannot apply would make the acknowledgement false");
        }
    }

    // ------------------------------------------------------------------
    // Sessions
    // ------------------------------------------------------------------

    public Session openSession(long sessionId, long actorId, ActorKind kind, Set<Long> memberShips) {
        // One monotonic counter for the whole server rather than one per session
        // id: an incarnation is then unique everywhere and no per-session map has
        // to survive a close in order to keep it increasing.
        long incarnation = ++nextIncarnation;
        Session session = new Session(sessionId, incarnation, actorId, kind, Set.copyOf(memberShips));
        forgetSession(sessionId);
        sessions.put(sessionId, session);
        return session;
    }

    public void closeSession(long sessionId) {
        forgetSession(sessionId);
        sessions.remove(sessionId);
    }

    /**
     * Drops everything a previous connection left behind. The previous
     * incarnation's transport is gone, so its queued work is discarded with a
     * counter rather than acknowledged to a connection that cannot receive it,
     * and its replay window goes with it — revision 3 cleared the window on
     * reconnect but not on close, so a client that restarted its sequence
     * numbering after a clean disconnect was rejected as a replay forever.
     *
     * <p>The departing session's station leases go with it too. A lease is
     * control of a live station, not an account property: leaving it held by an
     * actor whose connection is gone blocks the helm for everyone else, so a
     * reconnecting client re-claims its station rather than inheriting it.</p>
     */
    private void forgetSession(long sessionId) {
        Session previous = sessions.get(sessionId);
        if (previous != null) {
            stationLeases.values().removeIf(holder -> holder.sessionId() == previous.sessionId()
                    && holder.incarnation() == previous.incarnation());
        }
        int dropped = removeMatching(envelope -> envelope.sessionId() == sessionId).size();
        supersededPending.evictMatching(rejected -> rejected.envelope().sessionId() == sessionId);
        unreportedSupersessions.remove(sessionId);
        lastSequenceBySession.remove(sessionId);
        highestReceivedSequence.remove(sessionId);
        submissionsThisWindow.remove(sessionId);
        if (dropped > 0) {
            rejectionCounts.merge(Rejection.NOT_AUTHENTICATED, (long) dropped, Long::sum);
        }
    }

    /** Releases an actor's grants; called when the actor is no longer connected. */
    public void forgetActor(long actorId) {
        permissions.remove(actorId);
        sensorEntitlements.remove(actorId);
        stationLeases.values().removeIf(holder -> holder.actorId() == actorId);
    }

    private List<Envelope> removeMatching(Predicate<Envelope> predicate) {
        List<Envelope> removed = new ArrayList<>();
        for (Envelope envelope : desiredState.view()) {
            if (predicate.test(envelope)) {
                removed.add(envelope);
            }
        }
        for (Envelope envelope : actions.view()) {
            if (predicate.test(envelope)) {
                removed.add(envelope);
            }
        }
        desiredState.evictMatching(predicate);
        actions.evictMatching(predicate);
        return removed;
    }

    public void grant(long actorId, String permission) {
        permissions.computeIfAbsent(actorId, id -> new LinkedHashSet<>()).add(permission);
    }

    public void grantSensorContact(long actorId, long targetId) {
        sensorEntitlements.computeIfAbsent(actorId, id -> new LinkedHashSet<>()).add(targetId);
    }

    public boolean claimLease(long shipId, String station, long sessionId, long incarnation) {
        Session session = sessions.get(sessionId);
        if (session == null || session.incarnation() != incarnation) {
            return false;
        }
        String key = leaseKey(shipId, station);
        LeaseHolder holder = stationLeases.get(key);
        if (holder != null && (holder.sessionId() != sessionId || holder.incarnation() != incarnation)) {
            return false;
        }
        stationLeases.put(key, new LeaseHolder(sessionId, incarnation, session.actorId()));
        return true;
    }

    public void releaseLease(long shipId, String station, long sessionId, long incarnation) {
        String key = leaseKey(shipId, station);
        LeaseHolder holder = stationLeases.get(key);
        if (holder != null && holder.sessionId() == sessionId && holder.incarnation() == incarnation) {
            stationLeases.remove(key);
        }
    }

    public Long leaseHolder(long shipId, String station) {
        LeaseHolder holder = stationLeases.get(leaseKey(shipId, station));
        return holder == null ? null : holder.actorId();
    }

    private static String leaseKey(long shipId, String station) {
        return shipId + "/" + station;
    }

    /**
     * Submission from any transport. The per-session rate limit is applied here
     * rather than during validation, because a limit that runs after the work has
     * already been allocated protects nothing.
     *
     * <p>The transport session is authenticated <em>before</em> any allocation
     * keyed by the envelope's claimed session id. Revision 4 allocated the rate
     * counter first, so a thousand forged session ids allocated a thousand map
     * entries against a declared maximum of sixty-four before the first identity
     * check ran. Nothing here may be keyed by a claim that has not matched a live
     * session incarnation.</p>
     *
     * <p>Replay is refused here too, against a per-incarnation highest-received
     * watermark, so a delayed lower sequence can never reach the coalescing queue
     * and erase newer queued work — revision 4 coalesced first and replay-checked
     * later, and a reviewer used the gap to rewind a throttle. The watermark
     * advances only when the envelope is actually queued: an envelope refused by
     * a full queue may be legitimately resubmitted under the same sequence.</p>
     */
    public boolean submit(Envelope envelope) {
        Session session = sessions.get(envelope.sessionId());
        if (session == null || session.incarnation() != envelope.incarnation()) {
            rejectionCounts.merge(Rejection.NOT_AUTHENTICATED, 1L, Long::sum);
            return false;
        }
        int count = submissionsThisWindow.merge(envelope.sessionId(), 1, Integer::sum);
        if (count > perSessionSubmitLimit) {
            rejectionCounts.merge(Rejection.RATE_LIMITED, 1L, Long::sum);
            return false;
        }
        long highest = highestReceivedSequence.getOrDefault(envelope.sessionId(), 0L);
        if (envelope.sequence() <= highest) {
            rejectionCounts.merge(Rejection.REPLAY_OR_SEQUENCE, 1L, Long::sum);
            return false;
        }
        boolean queued = envelope.kind().idempotent()
                ? desiredState.offer(envelope) : actions.offer(envelope);
        if (queued) {
            highestReceivedSequence.put(envelope.sessionId(), envelope.sequence());
        }
        return queued;
    }

    public int submissionsThisWindow(long sessionId) {
        return submissionsThisWindow.getOrDefault(sessionId, 0);
    }

    // ------------------------------------------------------------------
    // Validation
    // ------------------------------------------------------------------

    public Outcome validate(TickEngine engine,
                            LifecycleRegistry lifecycle,
                            AuthoritativeState state,
                            Map<String, Long> resourceAvailability) {
        engine.requirePhase("command validation", Phase.P3_INGEST_COMMANDS);
        List<Command> accepted = new ArrayList<>();
        List<Rejected> rejected = new ArrayList<>();

        for (Rejected superseded : supersededPending.drain()) {
            rejected.add(superseded);
            engine.record("COMMAND_SUPERSEDED", "actor=" + superseded.actorId()
                    + " seq=" + superseded.envelope().sequence() + " kind=" + superseded.envelope().kind());
        }
        for (Map.Entry<Long, Long> collapsed : new TreeMap<>(unreportedSupersessions).entrySet()) {
            engine.record("COMMAND_SUPERSEDED_COLLAPSED", "session=" + collapsed.getKey()
                    + " count=" + collapsed.getValue());
        }
        unreportedSupersessions.clear();

        int examined = 0;
        while (examined < validationBudget) {
            Envelope envelope = pollInSequenceOrder();
            if (envelope == null) {
                break;
            }
            examined++;
            Session session = sessions.get(envelope.sessionId());
            long actorId = session == null ? 0L : session.actorId();
            Rejection reason = evaluate(engine, lifecycle, state, resourceAvailability, envelope, session);
            if (reason == null) {
                lastSequenceBySession.put(envelope.sessionId(), envelope.sequence());
                Command command = new Command(envelope, session.actorId(), session.actorKind(),
                        lifecycle.epoch(envelope.shipId()));
                accepted.add(command);
                engine.record("COMMAND_ACCEPTED", "actor=" + session.actorId() + "/" + session.actorKind()
                        + " seq=" + envelope.sequence() + " kind=" + envelope.kind()
                        + " ship=" + envelope.shipId() + " epoch=" + command.shipEpoch());
            } else {
                rejectionCounts.merge(reason, 1L, Long::sum);
                rejected.add(new Rejected(envelope, actorId, reason));
                engine.record("COMMAND_REJECTED", "actor=" + actorId
                        + " seq=" + envelope.sequence() + " kind=" + envelope.kind() + " reason=" + reason);
            }
        }
        int backlog = desiredState.size() + actions.size();
        if (backlog > 0) {
            engine.record("COMMAND_BACKLOG", backlog + " commands deferred by the validation budget");
        }
        submissionsThisWindow.clear();
        return new Outcome(List.copyOf(accepted), List.copyOf(rejected));
    }

    /**
     * Drains both queues in per-session sequence order. Draining one queue first
     * would let an action advance a session's replay window past a correctly
     * sequenced desired-state command still waiting in the other queue, which
     * would reject ordinary interleaved play as a replay attack.
     *
     * <p>Sequence numbers from different sessions are never compared: revision 4
     * compared the two queue heads' raw sequences, so one session's high sequence
     * at a queue head made another session's correctly ordered pair drain
     * backwards and rejected its first command as a replay. A head is taken only
     * when it is its own session's lowest pending sequence across both queues.
     * Between sessions a deterministic cursor rotates over the sorted set of
     * sessions that currently have queued work. The scan is bounded by queue
     * occupancy, so a permanently lower id cannot monopolise validation. The
     * submission-time watermark keeps each session's pending sequences ordered
     * and eligible — the drain cannot deadlock.</p>
     */
    /**
     * The admission rule itself, kept addressable so a scenario can drive it
     * across a <em>changing</em> ready set. That is the case the rule exists for
     * and the case a whole-tick fixture cannot reach: within one tick the set
     * only shrinks, so a broken rule can still look fair, and revision 6's
     * ordinal cursor survived a fixture that queued every session up front.
     *
     * <p>Selection is round-based. A round opens over the sessions ready at that
     * moment and closes only when every one of them has been served or has
     * drained; sessions arriving mid-round wait for the next one. Every session
     * queued when a round opens is therefore served within that round, and a
     * round is bounded by the number of sessions the queues can hold.</p>
     *
     * <p>Two weaker rules were tried and both starved somebody. An ordinal
     * cursor indexes a set whose membership changes between selections, so two
     * sessions churning either side of a third selected the same two forever
     * (review J, J-01). Replacing it with "lowest ready session strictly greater
     * than the last served, wrapping to the lowest" fixed that shape but wraps
     * only when nothing ready is greater: against a stream of ever-higher
     * session ids the cursor climbs and never comes back, so a persistent low id
     * is served once and then not again. Rotating over identity is necessary;
     * rotating over a bounded round is what actually makes the wait finite.</p>
     */
    long nextFairSession(NavigableSet<Long> readySessions) {
        // Drop members that have since drained; a round is over the sessions
        // that were ready when it opened, not over whoever is ready now.
        admissionRound.retainAll(readySessions);
        if (admissionRound.isEmpty()) {
            admissionRound.addAll(readySessions);
        }
        long selected = admissionRound.first();
        admissionRound.remove(selected);
        return selected;
    }

    private Envelope pollInSequenceOrder() {
        TreeSet<Long> readySessions = new TreeSet<>();
        for (Envelope envelope : actions.view()) {
            readySessions.add(envelope.sessionId());
        }
        for (Envelope envelope : desiredState.view()) {
            readySessions.add(envelope.sessionId());
        }
        if (readySessions.isEmpty()) {
            return null;
        }

        long selectedSession = nextFairSession(readySessions);
        Envelope action = earliestForSession(actions, selectedSession);
        Envelope stateEnvelope = earliestForSession(desiredState, selectedSession);
        Envelope chosen;
        if (action == null) {
            chosen = stateEnvelope;
        } else if (stateEnvelope == null) {
            chosen = action;
        } else {
            chosen = action.sequence() <= stateEnvelope.sequence() ? action : stateEnvelope;
        }
        BoundedQueue<Envelope> selectedQueue =
                chosen.kind().idempotent() ? desiredState : actions;
        Envelope polled = selectedQueue.pollFirstMatching(candidate ->
                candidate.sessionId() == selectedSession && candidate.sequence() == chosen.sequence());
        if (polled == null) {
            throw new SpecViolation("fair command admission selected an envelope that was not queued");
        }
        return polled;
    }
    /** Finds one session's lowest pending sequence without comparing it to another session. */
    private static Envelope earliestForSession(BoundedQueue<Envelope> queue, long sessionId) {
        Envelope earliest = null;
        for (Envelope pending : queue.view()) {
            if (pending.sessionId() == sessionId
                    && (earliest == null || pending.sequence() < earliest.sequence())) {
                earliest = pending;
            }
        }
        return earliest;
    }

    private Rejection evaluate(TickEngine engine,
                               LifecycleRegistry lifecycle,
                               AuthoritativeState state,
                               Map<String, Long> resourceAvailability,
                               Envelope envelope,
                               Session session) {
        Rejection early = engine.withStateReadsClosed(
                "command validation stages 1-3 must not touch authoritative state", () -> {
                    if (session == null || session.incarnation() != envelope.incarnation()) {
                        return Rejection.NOT_AUTHENTICATED;
                    }
                    if (!session.memberShips().contains(envelope.shipId())) {
                        // Membership is a session fact, so this cannot become a
                        // ship-existence oracle: a non-member is refused identically
                        // whether or not the ship exists.
                        return Rejection.NOT_AUTHENTICATED;
                    }
                    Rejection malformed = checkShape(envelope);
                    if (malformed != null) {
                        return malformed;
                    }
                    long lastSequence = lastSequenceBySession.getOrDefault(envelope.sessionId(), -1L);
                    if (envelope.sequence() <= lastSequence) {
                        return Rejection.REPLAY_OR_SEQUENCE;
                    }
                    return null;
                });
        if (early != null) {
            return early;
        }
        LifecycleRegistry.State shipState = lifecycle.state(envelope.shipId());
        if (shipState == LifecycleRegistry.State.RECONCILING) {
            return Rejection.LIFECYCLE_BUSY;
        }
        if (shipState != LifecycleRegistry.State.ACTIVE) {
            return Rejection.SHIP_NOT_LOADED;
        }
        if (!permissions.getOrDefault(session.actorId(), Set.of()).contains(envelope.kind().name())) {
            return Rejection.NO_PERMISSION;
        }
        if (!envelope.station().isEmpty()) {
            LeaseHolder holder = stationLeases.get(leaseKey(envelope.shipId(), envelope.station()));
            if (holder == null || holder.sessionId() != session.sessionId()
                    || holder.incarnation() != session.incarnation()) {
                return Rejection.NO_CONTROL_LEASE;
            }
        }
        // A player operates a ship from a station. Remote and proximity contexts,
        // and the station-claim interaction itself, are Issue #6's proximity
        // port; until then a player command naming no station has no context.
        if (session.actorKind() == ActorKind.PLAYER && envelope.station().isEmpty()) {
            return Rejection.WRONG_CONTEXT;
        }
        // Stage 8, control-version freshness, is deliberately absent from this
        // model: the token a client would echo has to be replicated and
        // persisted by the Issue #6 client contract before the check can be
        // driven by wire data. Modelling it against a server-internal value
        // proved nothing — the scenario could only pass by reading the server.
        if (envelope.targetId() > 0) {
            boolean exists = state.exists("ship:" + envelope.targetId());
            boolean entitled = sensorEntitlements.getOrDefault(session.actorId(), Set.of())
                    .contains(envelope.targetId());
            if (!exists || !entitled) {
                return Rejection.TARGET_UNAVAILABLE;
            }
        }
        String resourceKey = envelope.kind().name();
        if (resourceAvailability.containsKey(resourceKey) && resourceAvailability.get(resourceKey) <= 0) {
            return Rejection.INSUFFICIENT_RESOURCE;
        }
        if (state.read(engine, "hull:" + envelope.shipId(), "componentsOnline", 1L) <= 0) {
            return Rejection.COMPONENT_UNAVAILABLE;
        }
        return null;
    }

    private Rejection checkShape(Envelope envelope) {
        if (envelope.sequence() <= 0 || envelope.sessionId() <= 0 || envelope.shipId() <= 0) {
            return Rejection.MALFORMED;
        }
        if (envelope.station().length() > 32 || envelope.arguments().size() > 8) {
            return Rejection.MALFORMED;
        }
        for (Map.Entry<String, Long> argument : envelope.arguments().entrySet()) {
            long value = argument.getValue();
            if (argument.getKey().length() > 32 || value < -1_000_000L || value > 1_000_000L) {
                return Rejection.MALFORMED;
            }
        }
        return null;
    }

    /**
     * Part of the lifecycle fence. Returns the queued envelopes it removed so the
     * caller can acknowledge each one with the reason that actually applies —
     * they were not superseded, the ship left.
     */
    public List<Envelope> fenceShip(TickEngine engine, long shipId) {
        List<Envelope> removed = removeMatching(envelope -> envelope.shipId() == shipId);
        int spurious = supersededPending.evictMatching(
                rejected -> rejected.envelope().shipId() == shipId);
        // Evicting a coalescing queue generates supersession records for entries
        // the fence is about to answer with a different reason. Undo the count so
        // the metric does not over-report.
        if (spurious > 0) {
            rejectionCounts.merge(Rejection.SUPERSEDED, (long) -spurious, Long::sum);
        }
        stationLeases.keySet().removeIf(key -> key.startsWith(shipId + "/"));
        rejectionCounts.merge(Rejection.LIFECYCLE_INVALIDATED, (long) removed.size(), Long::sum);
        engine.record("COMMANDS_FENCED", "ship=" + shipId + " evicted=" + removed.size());
        return removed;
    }

    /** Resolves the actor behind an envelope, or 0 when its session has gone. */
    public long actorFor(Envelope envelope) {
        Session session = sessions.get(envelope.sessionId());
        return session == null ? 0L : session.actorId();
    }

    public long rejections(Rejection reason) {
        return rejectionCounts.getOrDefault(reason, 0L);
    }

    public int backlog() {
        return desiredState.size() + actions.size();
    }

    public long coalescedCommands() {
        return desiredState.coalesced();
    }

    public long refusedActions() {
        return actions.rejected();
    }

    public int supersededPendingCount() {
        return supersededPending.size();
    }

    public String metrics() {
        return desiredState.metrics() + " " + actions.metrics() + " " + supersededPending.metrics()
                + " rejections=" + rejectionCounts;
    }
}
