package dev.voidcraft.diagnostics.crew;

import dev.voidcraft.domain.crew.CrewSystem;
import dev.voidcraft.model.crew.CrewActor;
import dev.voidcraft.model.crew.CrewAttempt;
import dev.voidcraft.model.crew.CrewDecision;
import dev.voidcraft.model.crew.CrewMetrics;
import dev.voidcraft.model.crew.CrewReservation;
import dev.voidcraft.model.crew.CrewTask;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * One ship's crew on one screen: who is aboard and doing what, what is on the board, and why (ADR-0112 D9).
 *
 * <p>Every line is read from the crew framework's retained state — the roster, the board, reservations, the
 * action each actor is waiting on, why an idle actor is idle, and the bounded decision journal that records each
 * selection, rejection, dispatch, result, retry and release. Nothing is re-planned to answer. Every list is
 * capped and the cap is reported.
 */
@CalledOn(ThreadRole.GAME)
public final class CrewInspector {

    /** The most task lines one inspection prints. */
    public static final int MAX_TASK_LINES = 24;

    /** The most journal lines one inspection prints. */
    public static final int MAX_JOURNAL_LINES = 16;

    /** The most ended-task lines one inspection prints. */
    public static final int MAX_ENDED_LINES = 6;

    private final CrewSystem crew;

    /** @param crew the crew framework */
    public CrewInspector(CrewSystem crew) {
        this.crew = Objects.requireNonNull(crew, "crew");
    }

    /**
     * Inspects one ship's crew.
     *
     * @param ship the ship
     * @param tick now, for ages
     * @return the lines
     */
    public List<String> inspect(ShipKey ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        List<String> lines = new ArrayList<>();
        CrewMetrics metrics = crew.metrics(ship, tick);
        lines.add(String.format(Locale.ROOT,
                "crew ship#%d %s: actors=%d active=%d tasks=%d open=%d held=%d oldestOpen=%dt queued=%d deferred=%d",
                ship.value(), crew.active(ship) ? "ACTIVE" : "INACTIVE", metrics.actors(), metrics.activeActors(),
                metrics.liveTasks(), metrics.openTasks(), metrics.heldTasks(), metrics.oldestOpenAgeTicks(),
                crew.queued(), metrics.deferredLastTick()));
        lines.add(String.format(Locale.ROOT,
                "  totals: selected=%d latency mean=%dt max=%dt dispatched=%d applied=%d refused=%d postsRefused=%d",
                metrics.selections(), metrics.meanSelectionLatencyTicks(), metrics.maxSelectionLatencyTicks(),
                metrics.dispatched(), metrics.applied(), metrics.refused(), metrics.refusedPosts()));
        for (CrewActor actor : crew.actorsOf(ship)) {
            lines.add(actorLine(actor));
        }
        List<CrewTask> live = crew.tasksOf(ship);
        for (int index = 0; index < Math.min(live.size(), MAX_TASK_LINES); index++) {
            lines.add(taskLine(live.get(index), tick.tick()));
        }
        if (live.size() > MAX_TASK_LINES) {
            lines.add("  (" + (live.size() - MAX_TASK_LINES) + " more tasks not listed)");
        }
        List<CrewTask> ended = crew.endedOf(ship);
        for (int index = Math.max(0, ended.size() - MAX_ENDED_LINES); index < ended.size(); index++) {
            CrewTask task = ended.get(index);
            lines.add(String.format(Locale.ROOT, "  ended %s %s %s: %s%s", task.id(), task.state(),
                    task.endReason().map(Enum::name).orElse("?"), task.work().describe(),
                    task.lastOutcome().map(outcome -> " last=" + outcome).orElse("")));
        }
        List<CrewDecision> journal = crew.journal(ship);
        int from = Math.max(0, journal.size() - MAX_JOURNAL_LINES);
        if (from > 0) {
            lines.add("  journal (last " + MAX_JOURNAL_LINES + " of " + journal.size() + "):");
        }
        for (int index = from; index < journal.size(); index++) {
            lines.add("  > " + journal.get(index));
        }
        return lines;
    }

    private String actorLine(CrewActor actor) {
        Optional<CrewReservation> held = crew.reservationOf(actor.actor());
        Optional<CrewAttempt> pending = crew.pendingOf(actor.actor());
        String doing = held.map(reservation -> "holds " + reservation.task() + " until t" + reservation.expiresTick())
                .orElseGet(() -> "idle: " + crew.idleReason(actor.actor()).map(Enum::name).orElse("NOT_PLANNED"));
        String waiting = pending.map(attempt -> " awaiting #" + attempt.sequence() + " " + attempt.action().describe())
                .orElse("");
        List<String> roles = new ArrayList<>();
        for (StationRole role : actor.roles()) {
            roles.add(role.path());
        }
        return String.format(Locale.ROOT, "  actor %d %s roles=%s tools=%d r%d: %s%s", actor.actor().value(),
                actor.state(), String.join("+", roles), actor.equipment().size(), actor.assignmentRevision(), doing,
                waiting);
    }

    private String taskLine(CrewTask task, long now) {
        return String.format(Locale.ROOT, "  task %s %s %s score=%d u%d c%d%s %s att=%d r%d src=%s v%d%s: %s%s",
                task.id(), task.state(), task.role().path(), crew.score(task, now), task.priority().urgency(),
                task.priority().consequence(),
                task.priority().deadlineTick().isPresent()
                        ? " due=t" + task.priority().deadlineTick().getAsLong() : "",
                task.reachability(), task.attempts(), task.revision(), task.sourceKey(), task.sourceVersion(),
                task.assignee().map(actor -> " by " + actor.value()).orElse(""), task.work().describe(),
                task.lastOutcome().map(outcome -> " last=" + outcome).orElse(""));
    }
}
