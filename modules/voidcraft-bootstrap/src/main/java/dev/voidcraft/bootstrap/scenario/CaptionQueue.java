package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.contract.scenario.ScenarioCaption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.ToIntFunction;

/**
 * A chase's captions, so that two told in one tick never take each other's place (each caption replaces the one
 * shown, and the second of a tick's two was all that was ever seen). The lines told in one tick are read most
 * important first: the next joins the first's second line while it fits there whole, and otherwise follows it,
 * {@link #READ_TICKS} later. A caption told when none waits is shown on the next tick, once every line of its own
 * tick has been told, or at once on the chase's last tick.
 *
 * <p>Pure; the server thread's.
 */
final class CaptionQueue {

    /** How long a caption is read before the one that follows it takes its place. */
    static final int READ_TICKS = 60;

    private record Told(String line, int hold, int importance, int order) {
    }

    private final ToIntFunction<String> importance;
    private final List<Told> told = new ArrayList<>();
    private final Deque<ScenarioCaption> waiting = new ArrayDeque<>();
    private long toldAt = Long.MIN_VALUE;
    private long nextAt = Long.MIN_VALUE;
    /** The first caption of the last tick's lines settled: on the chase's last tick, its last words. */
    private ScenarioCaption newest;

    /** @param importance how important a line is: the higher, the sooner it is read */
    CaptionQueue(ToIntFunction<String> importance) {
        this.importance = Objects.requireNonNull(importance, "importance");
    }

    /**
     * @param line what the player is told
     * @param holdTicks how long its caption stays
     * @param tick the scenario's tick
     */
    void tell(String line, int holdTicks, long tick) {
        Objects.requireNonNull(line, "line");
        if (tick != toldAt) {
            settle();
            toldAt = tick;
        }
        told.add(new Told(line, holdTicks, importance.applyAsInt(line), told.size()));
    }

    /**
     * @param tick the scenario's tick
     * @param last whether this is the chase's last tick: this tick's lines are read now, not on the next
     * @return the caption to show now, at most one a tick
     */
    Optional<ScenarioCaption> due(long tick, boolean last) {
        if (toldAt < tick || last) {
            settle();
        }
        if (last && newest != null && waiting.contains(newest)) {
            // The chase ends now: its last words are shown, whatever was still waiting to follow before them.
            while (waiting.peek() != newest) {
                waiting.poll();
            }
            nextAt = Long.MIN_VALUE;
        }
        if (waiting.isEmpty() || tick < nextAt) {
            return Optional.empty();
        }
        ScenarioCaption now = waiting.poll();
        nextAt = waiting.isEmpty() ? Long.MIN_VALUE : tick + Math.min(READ_TICKS, now.holdTicks());
        return Optional.of(now);
    }

    /** @return whether a caption still waits to be shown */
    boolean pending() {
        return !told.isEmpty() || !waiting.isEmpty();
    }

    /** One tick's lines as captions: most important first, each joining the one before while it fits whole. */
    private void settle() {
        if (told.isEmpty()) {
            return;
        }
        List<Told> lines = new ArrayList<>(told);
        told.clear();
        lines.sort(Comparator.comparingInt(Told::importance).reversed().thenComparingInt(Told::order));
        ScenarioCaption shown = null;
        for (Told each : lines) {
            if (shown == null) {
                shown = ChaseStaging.caption(each.line(), each.hold());
                newest = shown;
                continue;
            }
            String joined = shown.line().isEmpty() ? each.line().strip() : shown.line() + " " + each.line().strip();
            if (joined.length() <= ScenarioCaption.LINE_LIMIT) {
                shown = new ScenarioCaption(shown.title(), joined, shown.warning(),
                        Math.min(ScenarioCaption.MAX_HOLD_TICKS, Math.max(shown.holdTicks(), each.hold())));
            } else {
                waiting.add(shown);
                shown = ChaseStaging.caption(each.line(), each.hold());
            }
        }
        waiting.add(shown);
    }
}
