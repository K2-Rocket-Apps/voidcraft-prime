package dev.voidcraft.diagnostics.bugreport;

import dev.voidcraft.contract.bugreport.BugRecorderCodec;
import dev.voidcraft.contract.bugreport.BugTraceEvent;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The server half of the Bug Recorder (ADR-0159 D2): what the server observed for each player who is recording,
 * queued for that player and nobody else.
 *
 * <p><b>Observes, never decides.</b> Every event is built from something the station pipeline, the fire-result
 * ledger or the composition root already decided: a submit's acknowledgement, a drain's acknowledgement, a
 * delivered fire result. Nothing here is consulted by gameplay.
 *
 * <p><b>Only the recorder's own commands.</b> A submit is traced when its session belongs to a player session of
 * the recorder's own actor; the server seats automation, scenarios and the ship computer use are not the player's
 * and are not traced. A drain is traced when its {@code (session)} was traced at submit.
 *
 * <p><b>Correlation.</b> The client tags an action with {@link #action}; a console press consumes it with
 * {@link #beginButton}, and every submit until {@link #endButton} carries it. A submit outside a press takes the
 * player's pending tag (attributed by order), and tags are forgotten at the end of every tick.
 *
 * <p><b>Bounded.</b> At most {@link #MAX_RECORDERS} players record at once; each queues at most
 * {@link #MAX_QUEUED} events, and one {@link #nextBatch} takes at most a codec batch. Overflow is counted and
 * reported once room returns, never blocking anything.
 */
@CalledOn(ThreadRole.GAME)
public final class ServerBugTrace {

    /** Players who may record at once. */
    public static final int MAX_RECORDERS = 8;
    /** Events queued for one player before more are counted as dropped. */
    public static final int MAX_QUEUED = 512;
    /** Sessions whose ownership is remembered for joining drains. */
    static final int REMEMBERED_SESSIONS = 256;

    /** Scope of a recording. */
    public enum Scope {
        /** Actions and outcomes. */
        NORMAL,
        /** Also menu data diffs on the client. */
        DETAILED
    }

    private final Map<UUID, Recorder> recorders = new LinkedHashMap<>();
    private final Map<Long, UUID> sessionOwners = new LinkedHashMap<>(64, 0.75f, true);
    private final Map<UUID, Long> pendingAction = new LinkedHashMap<>();
    /** Whose pending tag came since the last tick ended. */
    private final Set<UUID> taggedThisTick = new HashSet<>();
    private Optional<Pressed> pressing = Optional.empty();
    private volatile boolean anyRecording;

    /**
     * A player asked to start recording.
     *
     * @param player who asked
     * @param authorized whether the server grants them its trace (integrated owner or permission level 4)
     * @param scope the scope they chose
     * @param tick the server tick
     * @return true when the server half started
     */
    public boolean start(UUID player, boolean authorized, Scope scope, long tick) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(scope, "scope");
        Recorder existing = recorders.get(player);
        if (existing != null && existing.granted && !authorized) {
            forget(player);
            existing = null;
        }
        if (existing != null && !existing.stopping) {
            existing.queue(BugTraceEvent.builder("server.started", tick).put("scope", existing.scope)
                    .put("note", "already recording").build());
            return true;
        }
        Recorder recorder = new Recorder(ActorKeys.fromUuid(player), scope);
        String refusal = !authorized
                ? "the server trace is for the integrated server's owner or a permission level 4 operator"
                : recorders.size() >= MAX_RECORDERS && existing == null
                        ? MAX_RECORDERS + " players are already recording on this server" : null;
        if (refusal != null) {
            recorder.stopping = true;
            recorder.queue(BugTraceEvent.builder("server.refused", tick).put("reason", refusal).build());
            recorders.put(player, recorder);
            anyRecording = true;
            return false;
        }
        recorder.granted = true;
        recorders.put(player, recorder);
        anyRecording = true;
        recorder.queue(BugTraceEvent.builder("server.started", tick).put("scope", scope).build());
        return true;
    }

    /** A player asked to stop: the queue is still sent, then forgotten. */
    public void stop(UUID player, long tick) {
        Recorder recorder = recorders.get(player);
        if (recorder == null || recorder.stopping) {
            return;
        }
        // The one-tick grace is for two packets in the same recording only.
        pendingAction.remove(player);
        taggedThisTick.remove(player);
        recorder.queue(BugTraceEvent.builder("server.stopped", tick).put("dropped", recorder.droppedTotal).build());
        recorder.stopping = true;
    }

    /** A player left: nothing more is kept for them. */
    public void forget(UUID player) {
        recorders.remove(player);
        pendingAction.remove(player);
        taggedThisTick.remove(player);
        sessionOwners.values().removeIf(player::equals);
        anyRecording = recorders.values().stream().anyMatch(each -> !each.stopping || !each.queue.isEmpty());
    }

    /** Drop a formerly granted trace immediately if the caller has lost permission. */
    public boolean reauthorize(UUID player, boolean authorized) {
        Recorder recorder = recorders.get(player);
        if (recorder != null && recorder.granted && !authorized) {
            forget(player);
            return false;
        }
        return true;
    }

    /** One volatile read: whether any hook has anything to do. */
    public boolean anyRecording() {
        return anyRecording;
    }

    /** Whether this player's server half is recording. */
    public boolean recording(UUID player) {
        Recorder recorder = recorders.get(player);
        return recorder != null && !recorder.stopping;
    }

    /** The scope a player records at, if they record. */
    public Optional<Scope> scope(UUID player) {
        return recording(player) ? Optional.of(recorders.get(player).scope) : Optional.empty();
    }

    /** Players whose server half is recording now. */
    public List<UUID> recordingPlayers() {
        List<UUID> players = new ArrayList<>();
        recorders.forEach((player, recorder) -> {
            if (!recorder.stopping) {
                players.add(player);
            }
        });
        return players;
    }

    /** The client tags the next action it sends. */
    public void action(UUID player, long actionId) {
        if (recording(player) && actionId > 0L) {
            pendingAction.put(player, actionId);
            taggedThisTick.add(player);
        }
    }

    /** Records one event for a recording player; silently nothing for anyone else. */
    public void record(UUID player, BugTraceEvent event) {
        Recorder recorder = recorders.get(player);
        if (recorder != null && !recorder.stopping) {
            recorder.queue(event);
        }
    }

    /**
     * A console press reached the server for this player: consumes their pending tag, records the press, and
     * attributes every submit until {@link #endButton} to it.
     *
     * @return the action id, 0 when the press carried none
     */
    public long beginButton(UUID player, BugTraceEvent.Builder press) {
        if (!recording(player)) {
            return 0L;
        }
        long action = Optional.ofNullable(pendingAction.remove(player)).orElse(0L);
        press.action(action);
        record(player, press.build());
        pressing = Optional.of(new Pressed(player, action));
        return action;
    }

    /** The press handled by {@link #beginButton} is done. */
    public void endButton() {
        pressing = Optional.empty();
    }

    /**
     * One {@code StationGateway.submit} and its answer.
     *
     * @param envelope the command
     * @param acknowledgement stages 0 to 3's answer
     * @param session the session the command came from, as the gateway knows it
     * @param tick the server tick
     */
    public void submitted(CommandEnvelope envelope, CommandAcknowledgement acknowledgement,
            Optional<StationSession> session, long tick) {
        if (!anyRecording || session.isEmpty() || session.get().access() == StationAccessMode.SERVER) {
            return;
        }
        Optional<UUID> owner = ownerOf(session.get().actor());
        if (owner.isEmpty()) {
            return;
        }
        UUID player = owner.get();
        long action = pressing.filter(press -> press.player().equals(player)).map(Pressed::action)
                .orElseGet(() -> pendingAction.getOrDefault(player, 0L));
        String attributed = pressing.filter(press -> press.player().equals(player)).isPresent() ? "press"
                : action == 0L ? "none" : "order";
        sessionOwners.put(envelope.session().session(), player);
        while (sessionOwners.size() > REMEMBERED_SESSIONS) {
            sessionOwners.remove(sessionOwners.keySet().iterator().next());
        }
        record(player, BugTraceEvent.builder("server.submit", tick).action(action)
                .put("session", envelope.session().session())
                .put("sequence", envelope.sequence())
                .put("kind", envelope.kind().id())
                .put("status", acknowledgement.status())
                .put("reason", acknowledgement.reason().map(Enum::name).orElse(""))
                .put("station", session.get().station())
                .put("role", session.get().role())
                .put("ship", envelope.ship())
                .put("target", envelope.target())
                .put("payload", envelope.payload())
                .put("attributed", attributed)
                .build());
    }

    /** One tick's drained acknowledgements, as {@code StationCommandDiagnostics} reads them. */
    public void drained(List<CommandAcknowledgement> acknowledgements, long tick) {
        if (!anyRecording) {
            return;
        }
        for (CommandAcknowledgement acknowledgement : acknowledgements) {
            UUID player = sessionOwners.get(acknowledgement.session().session());
            if (player == null) {
                continue;
            }
            record(player, BugTraceEvent.builder("server.drain", tick)
                    .put("session", acknowledgement.session().session())
                    .put("sequence", acknowledgement.sequence())
                    .put("kind", acknowledgement.kind().id())
                    .put("status", acknowledgement.status())
                    .put("reason", acknowledgement.reason().map(Enum::name).orElse(""))
                    .build());
        }
    }

    /**
     * Forgets the tags no action used. A tag and its action are two packets, so a tick may end between them: a tag
     * lives until the end of the tick after the one it came in, and attributes nothing later.
     */
    public void endTick() {
        pendingAction.keySet().retainAll(taggedThisTick);
        taggedThisTick.clear();
        pressing = Optional.empty();
    }

    /**
     * The next batch for one player, within the codec's bounds; empty when nothing is queued.
     *
     * @param player whose batch
     * @param tick the server tick, for an overflow report
     */
    public List<BugTraceEvent> nextBatch(UUID player, long tick) {
        Recorder recorder = recorders.get(player);
        if (recorder == null) {
            return List.of();
        }
        if (recorder.droppedSinceReport > 0 && recorder.queue.size() < MAX_QUEUED) {
            recorder.queue.addLast(BugTraceEvent.builder("server.overflow", tick)
                    .put("dropped", recorder.droppedSinceReport).put("total", recorder.droppedTotal).build());
            recorder.droppedSinceReport = 0;
        }
        List<BugTraceEvent> batch = new ArrayList<>();
        int bytes = 3;
        while (!recorder.queue.isEmpty() && batch.size() < BugRecorderCodec.MAX_BATCH_EVENTS) {
            int size = BugRecorderCodec.encodedSize(recorder.queue.peekFirst());
            if (bytes + size > BugRecorderCodec.MAX_BATCH_BYTES) {
                break;
            }
            bytes += size;
            batch.add(recorder.queue.pollFirst());
        }
        if (recorder.stopping && recorder.queue.isEmpty()) {
            recorders.remove(player);
            anyRecording = recorders.values().stream().anyMatch(each -> !each.stopping || !each.queue.isEmpty());
        }
        return batch;
    }

    /** Players with anything queued. */
    public Set<UUID> withQueued() {
        Set<UUID> players = new java.util.LinkedHashSet<>();
        recorders.forEach((player, recorder) -> {
            if (!recorder.queue.isEmpty() || recorder.droppedSinceReport > 0) {
                players.add(player);
            }
        });
        return players;
    }

    private Optional<UUID> ownerOf(ActorKey actor) {
        for (Map.Entry<UUID, Recorder> entry : recorders.entrySet()) {
            if (!entry.getValue().stopping && entry.getValue().actor.equals(actor)) {
                return Optional.of(entry.getKey());
            }
        }
        return Optional.empty();
    }

    private record Pressed(UUID player, long action) {
    }

    private static final class Recorder {

        private final ActorKey actor;
        private final Scope scope;
        private final Deque<BugTraceEvent> queue = new ArrayDeque<>();
        private boolean stopping;
        private boolean granted;
        private long droppedSinceReport;
        private long droppedTotal;

        private Recorder(ActorKey actor, Scope scope) {
            this.actor = actor;
            this.scope = scope;
        }

        private void queue(BugTraceEvent event) {
            if (queue.size() >= MAX_QUEUED) {
                droppedSinceReport++;
                droppedTotal++;
                return;
            }
            queue.addLast(event);
        }
    }
}
