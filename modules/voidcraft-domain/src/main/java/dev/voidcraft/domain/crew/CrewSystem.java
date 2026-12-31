package dev.voidcraft.domain.crew;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.crew.CrewAction;
import dev.voidcraft.model.crew.CrewActor;
import dev.voidcraft.model.crew.CrewActorState;
import dev.voidcraft.model.crew.CrewAttempt;
import dev.voidcraft.model.crew.CrewDecision;
import dev.voidcraft.model.crew.CrewIdentities;
import dev.voidcraft.model.crew.CrewMetrics;
import dev.voidcraft.model.crew.CrewOutcome;
import dev.voidcraft.model.crew.CrewPolicy;
import dev.voidcraft.model.crew.CrewReachability;
import dev.voidcraft.model.crew.CrewReason;
import dev.voidcraft.model.crew.CrewReservation;
import dev.voidcraft.model.crew.CrewShipSnapshot;
import dev.voidcraft.model.crew.CrewTask;
import dev.voidcraft.model.crew.CrewTaskId;
import dev.voidcraft.model.crew.CrewTaskState;
import dev.voidcraft.model.crew.CrewView;
import dev.voidcraft.model.crew.CrewWork;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeSet;

/**
 * The shared crew work framework: who is aboard, what needs doing, who is doing it, and why (ADR-0112).
 *
 * <p><b>What it owns.</b> Crew actors and their role assignments, every ship's task board, reservations,
 * dispatched actions awaiting an answer, and a bounded decision journal. <b>What it does not own.</b> Any ship
 * state. An actor's action leaves through {@link CrewActionPort}, whose production binding is the station
 * pipeline and the physical repair gate a player uses; the outcome comes back through {@link #report} as that
 * pipeline or gate decided it. This class names no power, damage, atmosphere, shield or sensor type, and a test
 * reads its bytecode to keep it that way.
 *
 * <p><b>Scheduling.</b> Event-driven: an actor is planned only when something it could act on changed — it was
 * enlisted, resumed or reassigned, its task ended, a task of one of its roles opened, a retry came due. Each tick
 * plans at most {@link CrewPolicy#actorsPlannedPerTick} actors, first come first served; the rest keep their
 * place and are counted as deferred. One actor's planning walks at most {@value #SCAN_FACTOR} times
 * {@link CrewPolicy#candidatesPerActor} entries of each of three indexes per role it holds, and scores at most
 * {@link CrewPolicy#candidatesPerActor} from each. Work nobody could take as it stands is parked out of those
 * indexes (ADR-0112 D9), so it neither hides other work nor wakes anyone. Nothing here iterates every task,
 * every actor, or anything of the ship's.
 *
 * <p><b>Determinism.</b> Every collection is insertion- or comparator-ordered and ties break on task id, so the
 * same posts, reports and ticks always produce the same assignments.
 */
@CalledOn(ThreadRole.GAME)
public final class CrewSystem {

    /**
     * Crew actor identities this framework mints start above this. A player's key is the low 63 bits of a version 3
     * or 4 UUID, whose bit 62 is always clear, so every player key is below 2<sup>62</sup>; return fire, a kept
     * course and the scripted crews start at 5, 6 and 7 &times; 10<sup>18</sup>.
     */
    public static final long ACTOR_BASE = 4_700_000_000_000_000_000L;

    /** Crew actor identities stay below this: return fire's start. */
    public static final long ACTOR_LIMIT = 5_000_000_000_000_000_000L;

    /** How many times its candidate quota one actor's planning walks into each index before it gives up. */
    static final int SCAN_FACTOR = 4;

    /** How many candidate rejections one actor's turn records in the journal. */
    static final int REJECTIONS_JOURNALLED = 3;

    /** How many recent selection latencies the metrics average over. */
    static final int LATENCY_WINDOW = 64;

    private final CrewPolicy policy;
    private final CrewRolePolicies roles;
    private final CrewActionPort actions;
    private final CrewViewPort views;
    private final CrewTaskBoard board;
    private final Map<ActorKey, CrewActor> actors = new LinkedHashMap<>();
    private final Map<ShipKey, LinkedHashSet<ActorKey>> crews = new LinkedHashMap<>();
    private final Map<ActorKey, CrewReservation> reservations = new LinkedHashMap<>();
    private final TreeSet<CrewReservation> expiries = new TreeSet<>(Comparator
            .comparingLong(CrewReservation::expiresTick).thenComparingLong(held -> held.actor().value()));
    private final Map<ActorKey, CrewAttempt> pending = new LinkedHashMap<>();
    private final Map<ActorKey, Long> sequences = new HashMap<>();
    private final LinkedHashSet<ActorKey> wake = new LinkedHashSet<>();
    private final Map<ActorKey, CrewReason> idle = new HashMap<>();
    private final Set<ShipKey> activeShips = new LinkedHashSet<>();
    private final Map<ShipKey, Deque<CrewDecision>> journals = new LinkedHashMap<>();
    private final Map<ShipKey, Counters> counters = new LinkedHashMap<>();
    private final Set<ShipKey> dirty = new LinkedHashSet<>();
    private final Map<ShipKey, CrewShipSnapshot> saved = new HashMap<>();
    private final Map<ShipKey, Long> written = new HashMap<>();
    private final Set<ShipKey> retired = new LinkedHashSet<>();
    private long nextActorSerial = 1L;
    private int deferredLastTick;
    private CrewReason lastPlanRefusal = CrewReason.NO_ACTION_AVAILABLE;
    private String lastPlanDetail = "";

    /**
     * @param policy the scheduling policy
     * @param roles which policy plans each role
     * @param actions where actions go
     * @param views what an actor may know
     */
    public CrewSystem(CrewPolicy policy, CrewRolePolicies roles, CrewActionPort actions, CrewViewPort views) {
        this.policy = Objects.requireNonNull(policy, "policy");
        this.roles = Objects.requireNonNull(roles, "roles");
        this.actions = Objects.requireNonNull(actions, "actions");
        this.views = Objects.requireNonNull(views, "views");
        this.board = new CrewTaskBoard(policy, task -> offerable(roles, task));
    }

    /** @return the scheduling policy */
    public CrewPolicy policy() {
        return policy;
    }

    // -----------------------------------------------------------------
    // Actors
    // -----------------------------------------------------------------

    /**
     * Enlists a new crew actor with a freshly minted identity.
     *
     * @param ship the ship they crew
     * @param assigned their roles
     * @param equipment the tools they carry
     * @param tick the tick
     * @return the actor, empty when the ship's crew is full
     */
    public Optional<CrewActor> enlist(ShipKey ship, Set<StationRole> assigned, Set<RepairToolId> equipment,
            TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        if (crewOf(ship).size() >= policy.maxActorsPerShip() || ACTOR_BASE + nextActorSerial >= ACTOR_LIMIT) {
            return Optional.empty();
        }
        ActorKey key = new ActorKey(ACTOR_BASE + nextActorSerial);
        nextActorSerial = Math.addExact(nextActorSerial, 1L);
        CrewActor actor = new CrewActor(key, ship, assigned, equipment, CrewActorState.ACTIVE, 0L, tick.tick());
        admit(actor);
        journal(ship, tick, Optional.of(key), Optional.empty(), CrewDecision.Kind.ACTOR, CrewReason.HIGHEST_SCORE,
                "enlisted as " + roleList(actor) + equipmentList(actor));
        return Optional.of(actor);
    }

    /**
     * Dismisses an actor; whatever they held goes back to the board.
     *
     * @param actor the actor
     * @param tick the tick
     * @return true when they were enlisted
     */
    public boolean dismiss(ActorKey actor, TickStamp tick) {
        CrewActor held = actors.get(Objects.requireNonNull(actor, "actor"));
        if (held == null) {
            return false;
        }
        loseHold(held, CrewReason.ACTOR_LOST, tick);
        actors.remove(actor);
        crewOf(held.ship()).remove(actor);
        wake.remove(actor);
        idle.remove(actor);
        sequences.remove(actor);
        dirty.add(held.ship());
        journal(held.ship(), tick, Optional.of(actor), Optional.empty(), CrewDecision.Kind.ACTOR,
                CrewReason.ACTOR_LOST, "dismissed");
        return true;
    }

    /**
     * Changes an actor's roles and tools. A held task they can no longer do goes back to the board.
     *
     * @param actor the actor
     * @param assigned their new roles
     * @param equipment their new tools
     * @param tick the tick
     * @return true when they were enlisted
     */
    public boolean reassign(ActorKey actor, Set<StationRole> assigned, Set<RepairToolId> equipment, TickStamp tick) {
        CrewActor held = actors.get(Objects.requireNonNull(actor, "actor"));
        if (held == null) {
            return false;
        }
        CrewActor next = held.reassigned(assigned, equipment);
        actors.put(actor, next);
        dirty.add(next.ship());
        currentTask(actor).ifPresent(task -> {
            if (!capable(next, task)) {
                release(next, task, CrewReason.ASSIGNMENT_CHANGED, tick);
                actions.standDown(actor, tick);
            }
        });
        journal(next.ship(), tick, Optional.of(actor), Optional.empty(), CrewDecision.Kind.ACTOR,
                CrewReason.ASSIGNMENT_CHANGED, "now " + roleList(next) + equipmentList(next));
        wakeIfActive(next);
        return true;
    }

    /**
     * Suspends an actor — dead, or disconnected — until {@link #resume}. Whatever they held goes back to the board.
     *
     * @param actor the actor
     * @param state {@link CrewActorState#SUSPENDED} or {@link CrewActorState#DISCONNECTED}
     * @param tick the tick
     * @return true when they were active
     */
    public boolean suspend(ActorKey actor, CrewActorState state, TickStamp tick) {
        Objects.requireNonNull(state, "state");
        if (state == CrewActorState.ACTIVE) {
            throw new IllegalArgumentException("suspend to SUSPENDED or DISCONNECTED");
        }
        CrewActor held = actors.get(Objects.requireNonNull(actor, "actor"));
        if (held == null || !held.active()) {
            return false;
        }
        loseHold(held, CrewReason.ACTOR_LOST, tick);
        actors.put(actor, held.in(state));
        wake.remove(actor);
        dirty.add(held.ship());
        journal(held.ship(), tick, Optional.of(actor), Optional.empty(), CrewDecision.Kind.ACTOR,
                CrewReason.ACTOR_SUSPENDED, state.name().toLowerCase(java.util.Locale.ROOT));
        return true;
    }

    /**
     * Returns a suspended actor to duty.
     *
     * @param actor the actor
     * @param tick the tick
     * @return true when they were suspended
     */
    public boolean resume(ActorKey actor, TickStamp tick) {
        CrewActor held = actors.get(Objects.requireNonNull(actor, "actor"));
        if (held == null || held.active()) {
            return false;
        }
        CrewActor next = held.in(CrewActorState.ACTIVE);
        actors.put(actor, next);
        dirty.add(next.ship());
        journal(next.ship(), tick, Optional.of(actor), Optional.empty(), CrewDecision.Kind.ACTOR,
                CrewReason.HIGHEST_SCORE, "resumed");
        wakeIfActive(next);
        return true;
    }

    // -----------------------------------------------------------------
    // Tasks
    // -----------------------------------------------------------------

    /**
     * Posts or re-reports one piece of work.
     *
     * <p>A re-report that changes the work or where it is moves the task's revision, and is journalled: an answer
     * to the old revision is stale. One that changes only its priority or reachability re-scores and re-indexes
     * it and wakes whoever might now want it, without making an answer on its way stale. One that changes only
     * the source's version is kept for diagnostics and is not, by itself, a reason to save the board.
     *
     * @param ship the ship
     * @param report the work as its producer reports it
     * @param tick the tick
     * @return what the board did
     * @throws IllegalArgumentException when the source key is already posted for another role: a producer owns its
     *     keys, and the same work does not change hands by being re-reported
     */
    public CrewPostResult post(ShipKey ship, CrewTaskReport report, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(report, "report");
        Objects.requireNonNull(tick, "tick");
        Optional<CrewTask> existing = board.bySource(ship, report.sourceKey());
        if (existing.isPresent()) {
            CrewTask before = existing.orElseThrow();
            if (!before.role().equals(report.role())) {
                throw new IllegalArgumentException(report.sourceKey() + " is posted for " + before.role().id()
                        + ", not " + report.role().id());
            }
            CrewTask after = before.reported(report.work(), report.priority(), report.location(),
                    report.reachability(), report.sourceVersion());
            if (after == before) {
                return new CrewPostResult(CrewPostResult.Status.UNCHANGED, Optional.of(before.id()));
            }
            board.put(after);
            if (after.revision() != before.revision()) {
                dirty.add(ship);
                journal(ship, tick, after.assignee(), Optional.of(after.id()), CrewDecision.Kind.POSTED,
                        CrewReason.SOURCE_CHANGED, after.work().describe() + " r" + after.revision());
                after.assignee().ifPresent(wake::add);
                wakeIfOfferable(after);
            } else if (!after.priority().equals(before.priority()) || after.reachability() != before.reachability()) {
                dirty.add(ship);
                wakeIfOfferable(after);
            }
            return new CrewPostResult(CrewPostResult.Status.UPDATED, Optional.of(after.id()));
        }
        if (board.size(ship) >= policy.maxTasksPerShip()) {
            counters(ship).refusedPosts++;
            journal(ship, tick, Optional.empty(), Optional.empty(), CrewDecision.Kind.POSTED, CrewReason.BOARD_FULL,
                    report.sourceKey());
            return new CrewPostResult(CrewPostResult.Status.REFUSED_FULL, Optional.empty());
        }
        CrewTask task = CrewTask.posted(board.mint(), ship, report.role(), report.work(), report.priority(),
                report.location(), report.reachability(), report.sourceKey(), report.sourceVersion(), tick.tick());
        board.put(task);
        dirty.add(ship);
        journal(ship, tick, Optional.empty(), Optional.of(task.id()), CrewDecision.Kind.POSTED,
                CrewReason.HIGHEST_SCORE, task.role().id() + " " + task.work().describe());
        wakeIfOfferable(task);
        return new CrewPostResult(CrewPostResult.Status.POSTED, Optional.of(task.id()));
    }

    /**
     * Brings every task whose source key starts with {@code prefix} into line with a producer's full report: what
     * it reports is posted or updated, and what it no longer reports is withdrawn.
     *
     * <p>Called by a producer only when its own version changed, so this is change-driven; its cost is bounded by
     * the report and the ship's board capacity.
     *
     * @param ship the ship
     * @param prefix the producer's key prefix
     * @param reports everything the producer reports now
     * @param tick the tick
     * @return how many tasks were posted, updated or withdrawn
     */
    public int sync(ShipKey ship, String prefix, List<CrewTaskReport> reports, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(prefix, "prefix");
        Objects.requireNonNull(reports, "reports");
        Set<String> reported = new LinkedHashSet<>();
        int changed = 0;
        for (CrewTaskReport report : reports) {
            if (!report.sourceKey().startsWith(prefix)) {
                throw new IllegalArgumentException(report.sourceKey() + " is not under " + prefix);
            }
            reported.add(report.sourceKey());
            if (post(ship, report, tick).status() != CrewPostResult.Status.UNCHANGED) {
                changed++;
            }
        }
        for (CrewTask task : board.live(ship)) {
            if (task.sourceKey().startsWith(prefix) && !reported.contains(task.sourceKey())) {
                end(task, CrewTaskState.CANCELLED, CrewReason.SOURCE_WITHDRAWN, tick);
                changed++;
            }
        }
        return changed;
    }

    /**
     * Withdraws one piece of work its producer no longer needs.
     *
     * @param ship the ship
     * @param sourceKey the producer's key
     * @param tick the tick
     * @return true when a live task was withdrawn
     */
    public boolean withdraw(ShipKey ship, String sourceKey, TickStamp tick) {
        Optional<CrewTask> task = board.bySource(ship, sourceKey);
        task.ifPresent(live -> end(live, CrewTaskState.CANCELLED, CrewReason.SOURCE_WITHDRAWN, tick));
        return task.isPresent();
    }

    /**
     * Cancels a task by whoever posted it.
     *
     * @param task the task
     * @param tick the tick
     * @return true when it was live
     */
    public boolean cancel(CrewTaskId task, TickStamp tick) {
        Optional<CrewTask> live = board.task(Objects.requireNonNull(task, "task"));
        live.ifPresent(held -> end(held, CrewTaskState.CANCELLED, CrewReason.ORDER_CANCELLED, tick));
        return live.isPresent();
    }

    // -----------------------------------------------------------------
    // Outcomes
    // -----------------------------------------------------------------

    /**
     * The owning system's answer to a dispatched action.
     *
     * @param actor who acted
     * @param sequence the attempt's sequence
     * @param outcome what was decided
     * @param tick the tick
     * @return true when it answered the actor's current attempt
     */
    public boolean report(ActorKey actor, long sequence, CrewOutcome outcome, TickStamp tick) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(tick, "tick");
        CrewAttempt attempt = pending.get(actor);
        if (attempt == null || attempt.sequence() != sequence) {
            return false;
        }
        Optional<CrewTask> live = board.task(attempt.task());
        if (live.isEmpty() || !live.orElseThrow().assignee().equals(Optional.of(actor))) {
            pending.remove(actor);
            journal(attempt.ship(), tick, Optional.of(actor), Optional.of(attempt.task()), CrewDecision.Kind.RESULT,
                    CrewReason.STALE_RESULT, outcome + " for a task no longer held");
            return true;
        }
        settle(attempt, live.orElseThrow(), outcome, tick);
        return true;
    }

    // -----------------------------------------------------------------
    // Lifecycle
    // -----------------------------------------------------------------

    /**
     * A ship became active: its crew is planned again.
     *
     * @param ship the ship
     * @param tick the tick
     */
    public void shipActive(ShipKey ship, TickStamp tick) {
        if (activeShips.add(Objects.requireNonNull(ship, "ship"))) {
            for (ActorKey actor : crewOf(ship)) {
                wakeIfActive(actors.get(actor));
            }
        }
    }

    /**
     * A ship stopped being active — unloading, quiescing, missing. Its tasks and crew are kept; nothing held
     * survives, because the seats and work it was held through do not.
     *
     * @param ship the ship
     * @param tick the tick
     */
    public void shipInactive(ShipKey ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        activeShips.remove(ship);
        for (ActorKey key : List.copyOf(crewOf(ship))) {
            CrewActor actor = actors.get(key);
            loseHold(actor, CrewReason.SHIP_UNLOADED, tick);
            wake.remove(key);
            noteIdle(actor, CrewReason.SHIP_UNLOADED, "", tick);
        }
    }

    /**
     * A ship is gone for good: its crew and tasks are forgotten and its durable state is deleted.
     *
     * @param ship the ship
     * @param tick the tick
     */
    public void shipRetired(ShipKey ship, TickStamp tick) {
        shipInactive(ship, tick);
        for (ActorKey key : List.copyOf(crewOf(ship))) {
            actors.remove(key);
            wake.remove(key);
            idle.remove(key);
            sequences.remove(key);
        }
        crews.remove(ship);
        board.dropShip(ship);
        journals.remove(ship);
        counters.remove(ship);
        dirty.remove(ship);
        saved.remove(ship);
        written.remove(ship);
        retired.add(ship);
    }

    /**
     * Something an idle actor's plan depended on changed outside the board — a console was built or lost — so the
     * ship's idle crew should look again.
     *
     * @param ship the ship
     */
    public void nudge(ShipKey ship) {
        LinkedHashSet<ActorKey> crew = crews.get(Objects.requireNonNull(ship, "ship"));
        if (crew == null || !activeShips.contains(ship)) {
            return;
        }
        for (ActorKey key : crew) {
            CrewActor actor = actors.get(key);
            if (actor.active() && !pending.containsKey(key)) {
                wake.add(key);
            }
        }
    }

    // -----------------------------------------------------------------
    // The tick
    // -----------------------------------------------------------------

    /**
     * One tick: deadlines, retries and lapsed reservations, then the planning budget's worth of actors.
     *
     * @param tick the tick
     */
    public void tick(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        long now = tick.tick();
        for (CrewTask task : board.dueDeadlines(now)) {
            end(task, CrewTaskState.CANCELLED, CrewReason.DEADLINE_PASSED, tick);
        }
        for (CrewTask task : board.dueRetries(now)) {
            CrewTask reopened = task.moved(CrewTaskState.OPEN, Optional.empty(), now);
            board.put(reopened);
            dirty.add(task.ship());
            journal(task.ship(), tick, Optional.empty(), Optional.of(task.id()), CrewDecision.Kind.RETRY,
                    CrewReason.WAITING_RETRY, "offered again after " + task.attempts() + " attempt(s)");
            wakeIfOfferable(reopened);
        }
        while (!expiries.isEmpty() && expiries.first().expiresTick() < now) {
            CrewReservation lapsed = expiries.first();
            CrewActor actor = actors.get(lapsed.actor());
            Optional<CrewTask> task = board.task(lapsed.task());
            if (actor == null || task.isEmpty()) {
                dropReservation(lapsed.actor());
                continue;
            }
            pending.remove(lapsed.actor());
            release(actor, task.orElseThrow(), CrewReason.RESERVATION_EXPIRED, tick);
            actions.standDown(actor.actor(), tick);
        }
        int planned = 0;
        Iterator<ActorKey> queue = wake.iterator();
        List<ActorKey> turn = new ArrayList<>();
        while (queue.hasNext() && planned < policy.actorsPlannedPerTick()) {
            ActorKey next = queue.next();
            queue.remove();
            CrewActor actor = actors.get(next);
            if (actor == null || !actor.active() || !activeShips.contains(actor.ship())) {
                continue;
            }
            turn.add(next);
            planned++;
        }
        deferredLastTick = wake.size();
        for (ActorKey next : turn) {
            CrewActor actor = actors.get(next);
            if (actor != null && actor.active()) {
                plan(actor, tick);
            }
        }
    }

    // -----------------------------------------------------------------
    // Reads
    // -----------------------------------------------------------------

    /** @param actor an actor @return them, while enlisted */
    public Optional<CrewActor> actor(ActorKey actor) {
        return Optional.ofNullable(actors.get(Objects.requireNonNull(actor, "actor")));
    }

    /** @param ship a ship @return its crew, in enlistment order */
    public List<CrewActor> actorsOf(ShipKey ship) {
        LinkedHashSet<ActorKey> crew = crews.get(Objects.requireNonNull(ship, "ship"));
        return crew == null ? List.of() : crew.stream().map(actors::get).toList();
    }

    /** @param ship a ship @return its live tasks, in id order */
    public List<CrewTask> tasksOf(ShipKey ship) {
        return board.live(ship);
    }

    /** @param ship a ship @return its most recently ended tasks */
    public List<CrewTask> endedOf(ShipKey ship) {
        return board.ended(ship);
    }

    /** @param task a task @return it, while live */
    public Optional<CrewTask> task(CrewTaskId task) {
        return board.task(task);
    }

    /** @param ship a ship @param sourceKey a producer key @return its live task */
    public Optional<CrewTask> taskBySource(ShipKey ship, String sourceKey) {
        return board.bySource(ship, sourceKey);
    }

    /** @param actor an actor @return what they hold */
    public Optional<CrewReservation> reservationOf(ActorKey actor) {
        return Optional.ofNullable(reservations.get(Objects.requireNonNull(actor, "actor")));
    }

    /** @param actor an actor @return their action awaiting an answer */
    public Optional<CrewAttempt> pendingOf(ActorKey actor) {
        return Optional.ofNullable(pending.get(Objects.requireNonNull(actor, "actor")));
    }

    /** @param actor an actor @return why they last had nothing to do, while they have nothing */
    public Optional<CrewReason> idleReason(ActorKey actor) {
        return Optional.ofNullable(idle.get(Objects.requireNonNull(actor, "actor")));
    }

    /** @param ship a ship @return its decision journal, oldest first */
    public List<CrewDecision> journal(ShipKey ship) {
        Deque<CrewDecision> entries = journals.get(Objects.requireNonNull(ship, "ship"));
        return entries == null ? List.of() : List.copyOf(entries);
    }

    /** @return every ship with at least one enlisted actor, in first-enlistment order */
    public List<ShipKey> crewedShips() {
        List<ShipKey> crewed = new ArrayList<>();
        for (Map.Entry<ShipKey, LinkedHashSet<ActorKey>> crew : crews.entrySet()) {
            if (!crew.getValue().isEmpty()) {
                crewed.add(crew.getKey());
            }
        }
        return crewed;
    }

    /** @return every actor whose next plan is queued */
    public int queued() {
        return wake.size();
    }

    /** @param ship a ship @return true while it is active */
    public boolean active(ShipKey ship) {
        return activeShips.contains(ship);
    }

    /**
     * @param ship a ship
     * @param tick the tick, for the age of the oldest open task
     * @return its scheduling figures
     */
    public CrewMetrics metrics(ShipKey ship, TickStamp tick) {
        List<CrewActor> crew = actorsOf(ship);
        List<CrewTask> live = board.live(ship);
        int open = 0;
        int held = 0;
        for (CrewTask task : live) {
            if (task.state() == CrewTaskState.OPEN) {
                open++;
            } else if (task.state().held()) {
                held++;
            }
        }
        Counters figures = counters.getOrDefault(ship, new Counters());
        OptionalLong oldest = board.oldestOpenSince(ship);
        return new CrewMetrics(crew.size(), (int) crew.stream().filter(CrewActor::active).count(), live.size(),
                open, held, figures.selections, figures.meanLatency(), figures.maxLatency(),
                oldest.isPresent() ? Math.max(0L, tick.tick() - oldest.getAsLong()) : 0L, figures.dispatched,
                figures.applied, figures.refused, figures.refusedPosts, deferredLastTick);
    }

    /**
     * How a task scores for planning now: weighted priority, deadline pressure and aging, less an unknown-route
     * penalty.
     *
     * @param task the task
     * @param tick the tick
     * @return its score
     */
    public long score(CrewTask task, long tick) {
        long score = board.staticScore(task);
        OptionalLong deadline = task.priority().deadlineTick();
        if (deadline.isPresent()) {
            long remaining = Math.max(0L, deadline.getAsLong() - tick);
            if (remaining <= policy.deadlineWindowTicks()) {
                score += (long) policy.deadlineWeight() * (policy.deadlineWindowTicks() - remaining)
                        / policy.deadlineWindowTicks();
            }
        }
        score += Math.min(policy.maxAging(), Math.max(0L, tick - task.openSinceTick()) / policy.agingTicks());
        if (task.reachability() == CrewReachability.UNKNOWN) {
            score -= policy.unknownReachabilityPenalty();
        }
        return score;
    }

    // -----------------------------------------------------------------
    // Persistence
    // -----------------------------------------------------------------

    /**
     * Every ship whose durable crew state changed since it was last acknowledged.
     *
     * @param tick the tick, recorded so ticks can be rebased when the snapshot is installed
     * @return their snapshots
     */
    public List<CrewShipSnapshot> snapshotDirty(TickStamp tick) {
        List<CrewShipSnapshot> snapshots = new ArrayList<>();
        for (ShipKey ship : List.copyOf(dirty)) {
            CrewShipSnapshot snapshot = snapshot(ship, tick.tick(), written.getOrDefault(ship, 0L) + 1L);
            CrewShipSnapshot last = saved.get(ship);
            if (last != null && last.actors().equals(snapshot.actors()) && last.tasks().equals(snapshot.tasks())) {
                dirty.remove(ship);
                continue;
            }
            snapshots.add(snapshot);
        }
        return snapshots;
    }

    /**
     * Every ship this framework holds crew state for, changed or not: what a clean shutdown writes, so each file's
     * {@code savedTick} is the tick the server stopped and a restart rebases deadlines, retries and waits by the
     * time that passed, not by the uptime since the ship last changed.
     *
     * @param tick the tick
     * @return their snapshots
     */
    public List<CrewShipSnapshot> snapshotAll(TickStamp tick) {
        Set<ShipKey> ships = new LinkedHashSet<>();
        for (Map.Entry<ShipKey, LinkedHashSet<ActorKey>> crew : crews.entrySet()) {
            if (!crew.getValue().isEmpty()) {
                ships.add(crew.getKey());
            }
        }
        ships.addAll(board.ships());
        ships.addAll(dirty);
        List<CrewShipSnapshot> snapshots = new ArrayList<>();
        for (ShipKey ship : ships) {
            if (!retired.contains(ship)) {
                snapshots.add(snapshot(ship, tick.tick(), written.getOrDefault(ship, 0L) + 1L));
            }
        }
        return snapshots;
    }

    /**
     * The identities this framework will mint next. Saved apart from any ship, so a dismissed actor's or an ended
     * task's identity — which no ship file names any more, but damage provenance and claims may — is not minted
     * again after a restart.
     *
     * @return the next actor serial and the next task identity
     */
    public CrewIdentities identities() {
        return new CrewIdentities(nextActorSerial, board.nextId());
    }

    /**
     * Makes sure nothing below stored high-water marks is minted again.
     *
     * @param marks the stored marks
     */
    public void reserve(CrewIdentities marks) {
        Objects.requireNonNull(marks, "marks");
        nextActorSerial = Math.max(nextActorSerial, marks.nextActorSerial());
        board.reserveFrom(marks.nextTaskId());
    }

    /**
     * Marks snapshots written.
     *
     * @param snapshots what was written
     */
    public void acknowledge(List<CrewShipSnapshot> snapshots) {
        for (CrewShipSnapshot snapshot : snapshots) {
            saved.put(snapshot.ship(), snapshot);
            written.merge(snapshot.ship(), snapshot.revision(), Math::max);
            CrewShipSnapshot now = snapshot(snapshot.ship(), snapshot.savedTick(), snapshot.revision());
            if (now.actors().equals(snapshot.actors()) && now.tasks().equals(snapshot.tasks())) {
                dirty.remove(snapshot.ship());
            }
        }
    }

    /** @return ships whose durable state must be deleted */
    public Set<ShipKey> retiredShips() {
        return Set.copyOf(retired);
    }

    /** @param ships ships whose durable state was deleted */
    public void acknowledgeRetired(Set<ShipKey> ships) {
        retired.removeAll(ships);
    }

    /**
     * Makes sure no task identity or actor identity in a snapshot is minted again.
     *
     * @param snapshot a loaded snapshot
     */
    public void reserveIdentities(CrewShipSnapshot snapshot) {
        for (CrewTask task : snapshot.tasks()) {
            board.reserveThrough(task.id());
        }
        for (CrewActor actor : snapshot.actors()) {
            if (crewKey(actor.actor())) {
                nextActorSerial = Math.max(nextActorSerial, actor.actor().value() - ACTOR_BASE + 1L);
            }
        }
    }

    /**
     * Restores one ship's durable crew state, rebasing its ticks onto now. Tasks that were held come back open:
     * the seat or work they were held through did not survive.
     *
     * <p>What cannot be restored is journalled as {@link CrewReason#NOT_RESTORED} with why, never silently dropped:
     * an actor outside the crew identity range or already enlisted, an actor beyond the ship's crew cap, a task
     * whose identity or source key is already live, a task beyond the board's capacity, or a station order
     * that names a contact on a previous observer's plot.
     *
     * @param snapshot the snapshot
     * @param tick the installing tick
     * @return how many actors and tasks were restored
     */
    public int install(CrewShipSnapshot snapshot, TickStamp tick) {
        Objects.requireNonNull(snapshot, "snapshot");
        reserveIdentities(snapshot);
        ShipKey ship = snapshot.ship();
        long delta = tick.tick() - snapshot.savedTick();
        int restored = 0;
        for (CrewActor actor : snapshot.actors()) {
            String refused = !crewKey(actor.actor()) ? "outside the crew identity range"
                    : actors.containsKey(actor.actor()) ? "already enlisted"
                    : crewOf(ship).size() >= policy.maxActorsPerShip() ? "the crew is full" : "";
            if (!refused.isEmpty()) {
                journal(ship, tick, Optional.of(actor.actor()), Optional.empty(), CrewDecision.Kind.RECOVERED,
                        CrewReason.NOT_RESTORED, "actor " + refused);
                continue;
            }
            admit(actor);
            restored++;
        }
        for (CrewTask task : snapshot.tasks()) {
            String refused = hasStaleContact(task) ? "expired contact token"
                    : board.task(task.id()).isPresent() ? "its identity is live"
                    : board.bySource(ship, task.sourceKey()).isPresent() ? task.sourceKey() + " is posted again"
                    : board.size(ship) >= policy.maxTasksPerShip() ? "the board is full" : "";
            if (!refused.isEmpty()) {
                journal(ship, tick, Optional.empty(), Optional.of(task.id()), CrewDecision.Kind.RECOVERED,
                        CrewReason.NOT_RESTORED, refused + ": " + task.work().describe());
                continue;
            }
            CrewTask rebased = rebase(task, delta);
            if (rebased.state().held()) {
                rebased = new CrewTask(rebased.id(), rebased.ship(), rebased.role(), rebased.work(),
                        rebased.priority(), rebased.location(), rebased.reachability(), rebased.sourceKey(),
                        rebased.sourceVersion(), CrewTaskState.OPEN, Optional.empty(), rebased.attempts(),
                        rebased.notBeforeTick(), rebased.createdTick(), tick.tick(), rebased.revision(),
                        rebased.lastOutcome(), Optional.empty());
            }
            board.put(rebased);
            journal(ship, tick, Optional.empty(), Optional.of(rebased.id()), CrewDecision.Kind.RECOVERED,
                    CrewReason.RECOVERED, rebased.state() + " " + rebased.work().describe());
            wakeIfOfferable(rebased);
            restored++;
        }
        // What is on disk, not what is in memory now: whatever the install rebased, reopened, merged or refused is
        // written back at the next save, and so is anything posted for her before she loaded.
        saved.put(ship, snapshot);
        written.merge(ship, snapshot.revision(), Math::max);
        dirty.add(ship);
        return restored;
    }

    // -----------------------------------------------------------------
    // Planning
    // -----------------------------------------------------------------

    private void plan(CrewActor actor, TickStamp tick) {
        boolean busy = pending.containsKey(actor.actor());
        if (busy && !policy.preemption()) {
            return;
        }
        long now = tick.tick();
        CrewView view = views.viewOf(actor, tick);
        if (!view.loaded()) {
            noteIdle(actor, CrewReason.SHIP_UNLOADED, "", tick);
            return;
        }
        Optional<CrewTask> current = currentTask(actor.actor());
        List<Scored> candidates = new ArrayList<>();
        int rejected = 0;
        int considered = 0;
        int[] tally = {0, 0};
        for (StationRole role : actor.roles()) {
            for (CrewTask candidate : board.candidates(actor.ship(), role, policy.candidatesPerActor(),
                    SCAN_FACTOR * policy.candidatesPerActor(), task -> {
                        tally[0]++;
                        Optional<CrewReason> refusal = refusal(actor, task, now);
                        if (refusal.isPresent() && tally[1]++ < REJECTIONS_JOURNALLED) {
                            journal(actor.ship(), tick, Optional.of(actor.actor()), Optional.of(task.id()),
                                    CrewDecision.Kind.REJECTED, refusal.orElseThrow(), task.work().describe());
                        }
                        return refusal.isEmpty();
                    })) {
                candidates.add(new Scored(candidate, score(candidate, now)));
            }
        }
        considered = tally[0];
        rejected = tally[1];
        candidates.sort(Comparator.comparingLong(Scored::score).reversed()
                .thenComparingLong(scored -> scored.task().id().value()));
        if (current.isPresent()) {
            CrewTask held = current.orElseThrow();
            long heldScore = score(held, now);
            if (policy.preemption()) {
                for (Scored candidate : candidates) {
                    if (candidate.score() <= heldScore + policy.preemptionMargin()) {
                        break;
                    }
                    if (attempt(actor, candidate.task(), view, tick, Optional.of(held))) {
                        return;
                    }
                }
            }
            if (busy) {
                return;
            }
            if (!attempt(actor, held, view, tick, Optional.empty())) {
                release(actor, board.task(held.id()).orElse(held), CrewReason.NO_ACTION_AVAILABLE, tick);
                wake.add(actor.actor());
            }
            return;
        }
        for (Scored candidate : candidates) {
            if (attempt(actor, candidate.task(), view, tick, Optional.empty())) {
                return;
            }
            if (rejected++ < REJECTIONS_JOURNALLED) {
                journal(actor.ship(), tick, Optional.of(actor.actor()), Optional.of(candidate.task().id()),
                        CrewDecision.Kind.REJECTED, lastPlanRefusal, lastPlanDetail);
            }
        }
        for (StationRole role : actor.roles()) {
            considered += board.parkedCount(actor.ship(), role);
            for (CrewTask parked : board.parked(actor.ship(), role, Math.max(0, REJECTIONS_JOURNALLED - rejected))) {
                rejected++;
                journal(actor.ship(), tick, Optional.of(actor.actor()), Optional.of(parked.id()),
                        CrewDecision.Kind.REJECTED, parkedReason(parked), parked.work().describe());
            }
        }
        actions.standDown(actor.actor(), tick);
        noteIdle(actor, considered == 0 ? CrewReason.NO_TASKS : CrewReason.NO_ELIGIBLE_TASK,
                considered + " considered", tick);
    }

    /**
     * Plans one task for one actor and, when there is an action, takes the task and dispatches it.
     *
     * @return false when the actor's policy has no action for it; the task is then left as it was
     */
    private boolean attempt(CrewActor actor, CrewTask task, CrewView view, TickStamp tick,
            Optional<CrewTask> preempting) {
        Optional<CrewRolePolicy> rolePolicy = roles.of(task.role());
        if (rolePolicy.isEmpty()) {
            lastPlanRefusal = CrewReason.NO_ACTION_AVAILABLE;
            lastPlanDetail = "no policy plans " + task.role().id();
            return false;
        }
        CrewPlan plan = rolePolicy.orElseThrow().plan(actor, task, view);
        if (plan.action().isEmpty()) {
            lastPlanRefusal = plan.reason();
            lastPlanDetail = plan.detail();
            return false;
        }
        long now = tick.tick();
        if (preempting.isPresent()) {
            CrewTask given = board.task(preempting.orElseThrow().id()).orElse(preempting.orElseThrow());
            journal(actor.ship(), tick, Optional.of(actor.actor()), Optional.of(given.id()),
                    CrewDecision.Kind.PREEMPTED, CrewReason.PREEMPTED_BY_HIGHER, "for " + task.id() + " (score "
                            + score(task, now) + " over " + score(given, now) + ")");
            release(actor, given, CrewReason.PREEMPTED_BY_HIGHER, tick);
            actions.standDown(actor.actor(), tick);
        }
        CrewTask held = task;
        if (!task.state().held()) {
            held = task.moved(CrewTaskState.RESERVED, Optional.of(actor.actor()), now);
            board.put(held);
            reserve(new CrewReservation(held.id(), actor.actor(), now, now + policy.reservationTicks()));
            Counters figures = counters(actor.ship());
            figures.selections++;
            figures.latency(now - task.openSinceTick());
            idle.remove(actor.actor());
            journal(actor.ship(), tick, Optional.of(actor.actor()), Optional.of(held.id()), CrewDecision.Kind.SELECTED,
                    CrewReason.HIGHEST_SCORE, "score " + score(task, now) + ", waited " + (now - task.openSinceTick())
                            + "t: " + task.work().describe());
        } else if (task.state() == CrewTaskState.EXECUTING) {
            held = task.moved(CrewTaskState.RESERVED, Optional.of(actor.actor()), now);
            board.put(held);
        }
        CrewAction action = plan.action().orElseThrow();
        long sequence = sequences.merge(actor.actor(), 1L, Long::sum);
        CrewAttempt attempt = new CrewAttempt(sequence, actor.actor(), actor.ship(), held.id(), held.revision(),
                action, now);
        CrewTask executing = held.moved(CrewTaskState.EXECUTING, Optional.of(actor.actor()), now);
        board.put(executing);
        pending.put(actor.actor(), attempt);
        counters(actor.ship()).dispatched++;
        journal(actor.ship(), tick, Optional.of(actor.actor()), Optional.of(executing.id()),
                CrewDecision.Kind.DISPATCHED, CrewReason.IN_PROGRESS, action.describe());
        CrewOutcome answer = actions.dispatch(attempt, tick);
        CrewAttempt still = pending.get(actor.actor());
        if (still != null && still.sequence() == sequence) {
            Optional<CrewTask> live = board.task(executing.id());
            if (live.isPresent()) {
                settle(attempt, live.orElseThrow(), answer, tick);
            } else {
                pending.remove(actor.actor());
            }
        }
        return true;
    }

    private void settle(CrewAttempt attempt, CrewTask task, CrewOutcome outcome, TickStamp tick) {
        ActorKey actor = attempt.actor();
        CrewActor crew = actors.get(actor);
        long now = tick.tick();
        if (outcome.pending() && attempt.taskRevision() == task.revision()) {
            CrewReservation held = reservations.get(actor);
            if (held != null) {
                reserve(held.renewed(now, policy.reservationTicks()));
            }
            return;
        }
        pending.remove(actor);
        if (attempt.taskRevision() != task.revision()) {
            if (outcome.pending()) {
                actions.standDown(actor, tick);
            }
            journal(task.ship(), tick, Optional.of(actor), Optional.of(task.id()), CrewDecision.Kind.RESULT,
                    CrewReason.STALE_RESULT, outcome + " answered r" + attempt.taskRevision() + ", task is r"
                            + task.revision());
            release(crew, task, CrewReason.SOURCE_CHANGED, tick);
            wake.add(actor);
            return;
        }
        Counters figures = counters(task.ship());
        journal(task.ship(), tick, Optional.of(actor), Optional.of(task.id()), CrewDecision.Kind.RESULT,
                outcome.reason(), outcome.toString());
        if (outcome.applied()) {
            figures.applied++;
            CrewTask done = task.answered(outcome, false, 0L).ended(CrewTaskState.COMPLETED, CrewReason.APPLIED);
            board.put(done);
            dropReservation(actor);
            dirty.add(task.ship());
            journal(task.ship(), tick, Optional.of(actor), Optional.of(task.id()), CrewDecision.Kind.COMPLETED,
                    CrewReason.APPLIED, task.work().describe());
            wake.add(actor);
            return;
        }
        figures.refused++;
        CrewTask answered = task.answered(outcome, true, 0L);
        if (outcome.retryable() && answered.attempts() < policy.maxAttempts()) {
            long notBefore = now + policy.backoffTicks(answered.attempts());
            CrewTask waiting = task.answered(outcome, true, notBefore)
                    .moved(CrewTaskState.WAITING_RETRY, Optional.empty(), now);
            board.put(waiting);
            dropReservation(actor);
            journal(task.ship(), tick, Optional.of(actor), Optional.of(task.id()), CrewDecision.Kind.RETRY,
                    CrewReason.WAITING_RETRY, "attempt " + answered.attempts() + "/" + policy.maxAttempts()
                            + ", again at t" + notBefore);
        } else {
            CrewReason why = outcome.retryable() ? CrewReason.RETRIES_EXHAUSTED : CrewReason.REFUSED;
            board.put(answered.ended(CrewTaskState.FAILED, why));
            dropReservation(actor);
            journal(task.ship(), tick, Optional.of(actor), Optional.of(task.id()), CrewDecision.Kind.FAILED, why,
                    outcome.toString());
        }
        dirty.add(task.ship());
        wake.add(actor);
    }

    private Optional<CrewReason> refusal(CrewActor actor, CrewTask task, long now) {
        if (!actor.holds(task.role())) {
            return Optional.of(CrewReason.ROLE_NOT_HELD);
        }
        if (task.state().held() && !task.assignee().equals(Optional.of(actor.actor()))) {
            return Optional.of(CrewReason.RESERVED_BY_OTHER);
        }
        if (task.state() == CrewTaskState.WAITING_RETRY || task.notBeforeTick() > now) {
            return Optional.of(CrewReason.WAITING_RETRY);
        }
        if (task.reachability() == CrewReachability.BLOCKED) {
            return Optional.of(CrewReason.UNREACHABLE);
        }
        if (task.requiredTool().isPresent() && !actor.equipment().contains(task.requiredTool().orElseThrow())) {
            return Optional.of(CrewReason.EQUIPMENT_MISSING);
        }
        return Optional.empty();
    }

    private boolean capable(CrewActor actor, CrewTask task) {
        return actor.holds(task.role())
                && (task.requiredTool().isEmpty() || actor.equipment().contains(task.requiredTool().orElseThrow()));
    }

    // -----------------------------------------------------------------
    // Holding and releasing
    // -----------------------------------------------------------------

    private Optional<CrewTask> currentTask(ActorKey actor) {
        CrewReservation held = reservations.get(actor);
        return held == null ? Optional.empty() : board.task(held.task());
    }

    private void reserve(CrewReservation reservation) {
        dropReservation(reservation.actor());
        reservations.put(reservation.actor(), reservation);
        expiries.add(reservation);
    }

    private void dropReservation(ActorKey actor) {
        CrewReservation held = reservations.remove(actor);
        if (held != null) {
            expiries.remove(held);
        }
    }

    /** Gives a held task back to the board. */
    private void release(CrewActor actor, CrewTask task, CrewReason why, TickStamp tick) {
        ActorKey key = actor == null ? task.assignee().orElse(null) : actor.actor();
        if (key != null) {
            dropReservation(key);
            pending.remove(key);
        }
        Optional<CrewTask> live = board.task(task.id());
        if (live.isPresent() && live.orElseThrow().state().held()) {
            CrewTask reopened = live.orElseThrow().moved(CrewTaskState.OPEN, Optional.empty(), tick.tick());
            board.put(reopened);
            dirty.add(task.ship());
            journal(task.ship(), tick, Optional.ofNullable(key), Optional.of(task.id()), CrewDecision.Kind.RELEASED,
                    why, task.work().describe());
            wakeIfOfferable(reopened);
        }
    }

    /** Releases whatever an actor holds and stands their seats down. */
    private void loseHold(CrewActor actor, CrewReason why, TickStamp tick) {
        currentTask(actor.actor()).ifPresent(task -> release(actor, task, why, tick));
        dropReservation(actor.actor());
        pending.remove(actor.actor());
        actions.standDown(actor.actor(), tick);
    }

    private void end(CrewTask task, CrewTaskState state, CrewReason why, TickStamp tick) {
        Optional<ActorKey> holder = task.assignee();
        board.put(task.ended(state, why));
        dirty.add(task.ship());
        journal(task.ship(), tick, holder, Optional.of(task.id()),
                state == CrewTaskState.CANCELLED ? CrewDecision.Kind.CANCELLED : CrewDecision.Kind.FAILED, why,
                task.work().describe());
        holder.ifPresent(actor -> {
            dropReservation(actor);
            pending.remove(actor);
            actions.standDown(actor, tick);
            wake.add(actor);
        });
    }

    // -----------------------------------------------------------------
    // Bookkeeping
    // -----------------------------------------------------------------

    private void admit(CrewActor actor) {
        actors.put(actor.actor(), actor);
        crewOf(actor.ship()).add(actor.actor());
        dirty.add(actor.ship());
        wakeIfActive(actor);
    }

    private LinkedHashSet<ActorKey> crewOf(ShipKey ship) {
        return crews.computeIfAbsent(Objects.requireNonNull(ship, "ship"), ignored -> new LinkedHashSet<>());
    }

    private void wakeIfActive(CrewActor actor) {
        if (actor != null && actor.active()) {
            wake.add(actor.actor());
        }
    }

    /**
     * Wakes every active actor of a ship who holds a role: one of them may want the work that just opened, and a
     * busy one may be preempted by it. A busy actor is not woken when preemption is off.
     */
    private void wakeRole(ShipKey ship, StationRole role) {
        LinkedHashSet<ActorKey> crew = crews.get(ship);
        if (crew == null) {
            return;
        }
        for (ActorKey key : crew) {
            CrewActor actor = actors.get(key);
            if (actor.active() && actor.holds(role) && (policy.preemption() || !pending.containsKey(key))) {
                wake.add(key);
            }
        }
    }

    /** Wakes the role's crew for an open task somebody could take; a parked task wakes nobody. */
    private void wakeIfOfferable(CrewTask task) {
        if (task.state() == CrewTaskState.OPEN && offerable(roles, task)) {
            wakeRole(task.ship(), task.role());
        }
    }

    /**
     * Whether an open task could be taken by somebody as it stands: it is not cut off, and its role's policy has an
     * action for it. A function of the task alone, which the board indexes by.
     */
    private static boolean offerable(CrewRolePolicies roles, CrewTask task) {
        return task.reachability() != CrewReachability.BLOCKED
                && roles.of(task.role()).map(rolePolicy -> rolePolicy.acts(task)).orElse(false);
    }

    private static CrewReason parkedReason(CrewTask task) {
        return task.reachability() == CrewReachability.BLOCKED ? CrewReason.UNREACHABLE
                : CrewReason.NO_ACTION_AVAILABLE;
    }

    private static boolean crewKey(ActorKey actor) {
        return actor.value() > ACTOR_BASE && actor.value() < ACTOR_LIMIT;
    }

    private void noteIdle(CrewActor actor, CrewReason why, String detail, TickStamp tick) {
        if (idle.put(actor.actor(), why) != why) {
            journal(actor.ship(), tick, Optional.of(actor.actor()), Optional.empty(), CrewDecision.Kind.IDLE, why,
                    detail);
        }
    }

    private void journal(ShipKey ship, TickStamp tick, Optional<ActorKey> actor, Optional<CrewTaskId> task,
            CrewDecision.Kind kind, CrewReason reason, String detail) {
        Deque<CrewDecision> entries = journals.computeIfAbsent(ship, ignored -> new ArrayDeque<>());
        entries.addLast(new CrewDecision(tick.tick(), ship, actor, task, kind, reason, detail));
        while (entries.size() > policy.journalPerShip()) {
            entries.removeFirst();
        }
    }

    private Counters counters(ShipKey ship) {
        return counters.computeIfAbsent(ship, ignored -> new Counters());
    }

    private CrewShipSnapshot snapshot(ShipKey ship, long tick, long revision) {
        List<CrewTask> tasks = new ArrayList<>();
        for (CrewTask task : board.live(ship)) {
            tasks.add(task.state().held()
                    ? new CrewTask(task.id(), task.ship(), task.role(), task.work(), task.priority(), task.location(),
                            task.reachability(), task.sourceKey(), task.sourceVersion(), CrewTaskState.OPEN,
                            Optional.empty(), task.attempts(), task.notBeforeTick(), task.createdTick(),
                            task.openSinceTick(), task.revision(), task.lastOutcome(), Optional.empty())
                    : task);
        }
        return new CrewShipSnapshot(ship, revision, tick, actorsOf(ship), tasks);
    }

    // An observer can reuse a token for a different ship after restart. Token-free clears remain valid.
    private static boolean hasStaleContact(CrewTask task) {
        if (!(task.work() instanceof CrewWork.StationOrder order)) {
            return false;
        }
        CommandPayload payload = order.payload();
        return payload instanceof CommandPayload.TargetSelectionPayload
                || payload instanceof CommandPayload.SubsystemMarkPayload
                || (payload instanceof CommandPayload.TargetTracksPayload tracks && !tracks.contactTokens().isEmpty())
                || (payload instanceof CommandPayload.NavTargetPayload target && target.contactToken().isPresent());
    }

    private static CrewTask rebase(CrewTask task, long delta) {
        var deadline = task.priority().deadlineTick();
        var priority = deadline.isPresent()
                ? task.priority().dueBy(Math.max(0L, deadline.getAsLong() + delta))
                : task.priority();
        return new CrewTask(task.id(), task.ship(), task.role(), task.work(), priority, task.location(),
                task.reachability(), task.sourceKey(), task.sourceVersion(), task.state(), task.assignee(),
                task.attempts(), task.notBeforeTick() == 0L ? 0L : Math.max(0L, task.notBeforeTick() + delta),
                Math.max(0L, task.createdTick() + delta), Math.max(0L, task.openSinceTick() + delta), task.revision(),
                task.lastOutcome(), task.endReason());
    }

    private static String roleList(CrewActor actor) {
        return String.join("+", actor.roles().stream().map(StationRole::path).toList());
    }

    private static String equipmentList(CrewActor actor) {
        return actor.equipment().isEmpty() ? "" : " carrying " + String.join(",",
                actor.equipment().stream().map(RepairToolId::path).toList());
    }

    /** One candidate and its score. */
    private record Scored(CrewTask task, long score) {
    }

    /** One ship's running figures. */
    private static final class Counters {
        long selections;
        long dispatched;
        long applied;
        long refused;
        long refusedPosts;
        private final long[] latencies = new long[LATENCY_WINDOW];
        private int recorded;

        void latency(long ticks) {
            latencies[recorded % LATENCY_WINDOW] = ticks;
            recorded++;
        }

        long meanLatency() {
            int count = Math.min(recorded, LATENCY_WINDOW);
            if (count == 0) {
                return 0L;
            }
            long sum = 0L;
            for (int index = 0; index < count; index++) {
                sum += latencies[index];
            }
            return sum / count;
        }

        long maxLatency() {
            long max = 0L;
            for (int index = 0; index < Math.min(recorded, LATENCY_WINDOW); index++) {
                max = Math.max(max, latencies[index]);
            }
            return max;
        }
    }
}
