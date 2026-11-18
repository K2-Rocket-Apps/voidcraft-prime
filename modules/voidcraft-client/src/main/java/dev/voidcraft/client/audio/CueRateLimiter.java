package dev.voidcraft.client.audio;

import dev.voidcraft.model.audio.CombatCue;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * Bounds how many one-shots of each cue sound at once, so rapid fire is a texture rather than a
 * wall of overlapping samples.
 *
 * <p>Two caps apply to every cue independently, both read from {@link CombatCueProfile}: how many
 * plays are admitted in a single tick, and how many voices may still be sounding when the next one
 * asks. A refused play is dropped, not queued: a delayed sound for something that already happened
 * is a lie about when it happened, and the plays that were admitted carry the texture.
 *
 * <p>The budget is per cue, never shared, so a saturated cue cannot starve a different one. That is
 * what makes the worst case a computable number — the sum of every one-shot's {@code maxConcurrent}
 * — rather than a hope.
 *
 * <p>Single-threaded by contract: the client thread owns an instance, and time is the client's own
 * tick counter, which keeps running when the world's game time is frozen.
 */
public final class CueRateLimiter {

    private final Map<CombatCue, Deque<Long>> voiceEnds = new EnumMap<>(CombatCue.class);
    private final Map<CombatCue, long[]> tickCounts = new EnumMap<>(CombatCue.class);

    /**
     * Asks to play one voice of a cue now.
     *
     * @param cue a one-shot cue
     * @param tick the current client tick
     * @return true if the play is inside both budgets and has been recorded, false if it must be
     *     dropped
     * @throws IllegalArgumentException if the cue is the looping engine burn
     */
    public boolean tryAcquire(CombatCue cue, long tick) {
        return tryAcquire(cue, tick, SoundSet.RECORDED);
    }

    /**
     * Asks to play a cue in a sound set, whose sample may be shorter and so budgeted differently.
     *
     * @param cue the cue
     * @param tick the client tick
     * @param set the viewer's sound set
     * @return whether the play is admitted
     */
    public boolean tryAcquire(CombatCue cue, long tick, SoundSet set) {
        CombatCueProfile profile = CombatCueProfile.oneShot(cue, set);
        Deque<Long> ends = voiceEnds.computeIfAbsent(cue, key -> new ArrayDeque<>());
        long[] thisTick = tickCounts.computeIfAbsent(cue, key -> new long[] {Long.MIN_VALUE, 0});
        if (tick < thisTick[0]) {
            // The clock went backwards, which only a reset should do: forget rather than misbudget.
            ends.clear();
            thisTick[0] = Long.MIN_VALUE;
        }
        drop(ends, tick);
        if (thisTick[0] != tick) {
            thisTick[0] = tick;
            thisTick[1] = 0;
        }
        if (thisTick[1] >= profile.maxPerTick() || ends.size() >= profile.maxConcurrent()) {
            return false;
        }
        thisTick[1]++;
        ends.addLast(tick + profile.maxDurationTicks());
        return true;
    }

    /**
     * How many admitted voices of a cue are still sounding.
     *
     * @param cue a one-shot cue
     * @param tick the current client tick
     * @return the live voice count
     */
    public int concurrent(CombatCue cue, long tick) {
        Objects.requireNonNull(cue, "cue");
        Deque<Long> ends = voiceEnds.get(cue);
        if (ends == null) {
            return 0;
        }
        drop(ends, tick);
        return ends.size();
    }

    /** Forgets every voice and every tick count, for a disconnect or on joining a world. */
    public void reset() {
        voiceEnds.clear();
        tickCounts.clear();
    }

    private static void drop(Deque<Long> ends, long tick) {
        while (!ends.isEmpty() && ends.peekFirst() <= tick) {
            ends.pollFirst();
        }
    }
}
