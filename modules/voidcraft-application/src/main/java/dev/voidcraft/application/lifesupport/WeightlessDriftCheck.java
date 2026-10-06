package dev.voidcraft.application.lifesupport;

import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;

/**
 * ADR-0107 D6: the server's check that a weightless player who touches nothing is drifting, not
 * flying. One per player, server game thread only.
 *
 * <p>Movement is client-simulated (ADR-0079 D3), so an honest client drifts on a straight line at a
 * steady speed until it touches something, and a modified one could thrust anywhere. The check
 * compares the player's <b>average velocity over {@value #WINDOW_TICKS}-tick windows</b> with the
 * velocity they settled into after leaving contact. Averaging over a window is what makes packet
 * timing harmless: a late packet and the double step after it cancel inside a window, where
 * tick-by-tick acceleration would read them as a kick and its opposite.
 *
 * <ul>
 *   <li>A window that differs from the reference by more than {@link #TOLERANCE_PER_TICK} plus
 *       {@link #RELATIVE_TOLERANCE} of the reference speed is a <b>strike</b>; the player then
 *       re-settles on whatever line they are now on. One strike is forgiven, because a hit, an
 *       explosion or a decompression gust is one sudden change and then a new straight line.
 *   <li><b>Three strikes inside {@value #STRIKE_WINDOW_TICKS} ticks</b> is sustained thrust, and the
 *       verdict is {@link Verdict#REWIND}: put the player back where the old line says they are.
 *   <li>Touching something — or anything the caller counts as a legitimate push, such as being hurt
 *       — is not free, and resets everything: pushing off a hull is how drift is meant to change.
 *   <li>A window in which the player did not move for {@value #LAG_TICKS} ticks while drifting is a
 *       lag spike, and is skipped rather than judged.
 * </ul>
 *
 * <p>What it leaves open is deliberate and bounded: a client can change its velocity by about
 * {@link #TOLERANCE_PER_TICK} (1 m/s) plus a tenth of its speed between touches without a strike,
 * and once per {@value #STRIKE_WINDOW_TICKS} ticks by any amount. That is far from flight.
 */
public final class WeightlessDriftCheck {

    /** The averaging window, in ticks: one second. */
    public static final int WINDOW_TICKS = 20;

    /** Absolute velocity change a window may show without a strike: 1 m/s. */
    public static final double TOLERANCE_PER_TICK = 0.05;

    /** Velocity change a window may show, as a share of the reference speed: packet jitter. */
    public static final double RELATIVE_TOLERANCE = 0.1;

    /** How many strikes inside the strike window rewind the player. */
    public static final int STRIKES_TO_REWIND = 3;

    /** How long a strike counts: ten seconds. */
    public static final int STRIKE_WINDOW_TICKS = 200;

    /** How many ticks without movement, while drifting, mark a window as lagged. */
    public static final int LAG_TICKS = 5;

    /** What the caller should do. */
    public enum Verdict {
        /** Nothing. */
        OK,
        /** Teleport the player to {@link #rewindTo()}. */
        REWIND
    }

    private enum Phase { CONTACT, SETTLING, TRACKING }

    private Phase phase = Phase.CONTACT;
    private WorldPoint windowStart;
    private long windowStartTick;
    private WorldVector reference = WorldVector.ZERO;
    private WorldPoint lastPosition;
    private int stillRun;
    private int longestStillRun;
    private final Deque<Long> strikes = new ArrayDeque<>();
    private int violations;
    private WorldPoint rewindTo;

    /**
     * One tick of one player.
     *
     * @param position where the server holds them now
     * @param free whether they are weightless, touch nothing, and took no legitimate push this tick
     * @param tick a monotonic tick counter
     * @return what to do
     */
    public Verdict observe(WorldPoint position, boolean free, long tick) {
        Objects.requireNonNull(position, "position");
        if (!free) {
            phase = Phase.CONTACT;
            lastPosition = position;
            return Verdict.OK;
        }
        if (phase == Phase.CONTACT) {
            startWindow(position, tick, Phase.SETTLING);
            return Verdict.OK;
        }
        if (lastPosition != null && position.minus(lastPosition).length() < 1.0e-6) {
            stillRun++;
            longestStillRun = Math.max(longestStillRun, stillRun);
        } else {
            stillRun = 0;
        }
        lastPosition = position;
        long elapsed = tick - windowStartTick;
        if (elapsed < WINDOW_TICKS) {
            return Verdict.OK;
        }
        WorldVector average = position.minus(windowStart).scaled(1.0 / elapsed);
        boolean lagged = longestStillRun >= LAG_TICKS && reference.length() > 0.01;
        if (lagged) {
            startWindow(position, tick, phase);
            return Verdict.OK;
        }
        if (phase == Phase.SETTLING) {
            reference = average;
            startWindow(position, tick, Phase.TRACKING);
            return Verdict.OK;
        }
        double allowed = TOLERANCE_PER_TICK + RELATIVE_TOLERANCE * reference.length();
        if (average.minus(reference).length() <= allowed) {
            startWindow(position, tick, Phase.TRACKING);
            return Verdict.OK;
        }
        violations++;
        WorldPoint onTheLine = windowStart.plus(reference.scaled(elapsed));
        strikes.addLast(tick);
        while (!strikes.isEmpty() && strikes.peekFirst() <= tick - STRIKE_WINDOW_TICKS) {
            strikes.removeFirst();
        }
        if (strikes.size() >= STRIKES_TO_REWIND) {
            strikes.clear();
            rewindTo = onTheLine;
            startWindow(onTheLine, tick, Phase.TRACKING);
            lastPosition = onTheLine;
            return Verdict.REWIND;
        }
        startWindow(position, tick, Phase.SETTLING);
        return Verdict.OK;
    }

    /** @return where the last {@link Verdict#REWIND} said to put the player */
    public WorldPoint rewindTo() {
        return rewindTo;
    }

    /** @return the velocity of the line the player is held to, metres per tick */
    public WorldVector referenceVelocity() {
        return reference;
    }

    /** @return how many windows have struck since this check was made */
    public int violations() {
        return violations;
    }

    private void startWindow(WorldPoint position, long tick, Phase next) {
        windowStart = position;
        windowStartTick = tick;
        lastPosition = position;
        stillRun = 0;
        longestStillRun = 0;
        phase = next;
    }
}
