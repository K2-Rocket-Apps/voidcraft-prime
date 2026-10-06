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
 * one line they are entitled to. Averaging over a window is what makes packet timing harmless: a
 * late packet and the double step after it cancel inside a window.
 *
 * <p><b>Only two things set the line.</b> Leaving contact — touching a block or a hull is how drift
 * is meant to change, so the next window after contact is adopted as the line — and an
 * {@link #impulse} the server itself sent (knockback, an explosion, a decompression gust, a
 * teleport). A review found the first design re-settling on whatever line the player was on after a
 * strike, which let a client set any velocity twice in ten seconds and never be rewound; nothing
 * the client does alone changes the line now.
 *
 * <ul>
 *   <li>A window that differs from the line by more than {@link #TOLERANCE_PER_TICK} plus
 *       {@link #RELATIVE_TOLERANCE} of its speed is a <b>strike</b>; the line is kept.
 *   <li><b>{@value #STRIKES_TO_REWIND} strikes inside {@value #STRIKE_WINDOW_TICKS} ticks</b> rewind
 *       the player to where the line says they are. Strikes are not cleared by a rewind, so a client
 *       that keeps thrusting keeps being rewound.
 *   <li>A window that would end in a stall — no movement on its last tick, as when packets are
 *       late — waits for the next movement, up to three windows, rather than judging a position
 *       that is behind. A review found that skipping lagged windows outright could be farmed.
 * </ul>
 */
public final class WeightlessDriftCheck {

    /** The averaging window, in ticks: one second. */
    public static final int WINDOW_TICKS = 20;

    /** Absolute velocity change a window may show without a strike: 1 m/s. */
    public static final double TOLERANCE_PER_TICK = 0.05;

    /**
     * Velocity change a window may show, as a share of the line's speed: a window's ends can each be
     * a packet or two off at speed, and that error scales with speed.
     */
    public static final double RELATIVE_TOLERANCE = 0.25;

    /** How many strikes inside the strike window rewind the player. */
    public static final int STRIKES_TO_REWIND = 3;

    /** How long a strike counts: ten seconds. */
    public static final int STRIKE_WINDOW_TICKS = 200;

    /** The longest a window may wait for a stalled player to move again, in windows. */
    private static final int MAX_WAIT_WINDOWS = 3;

    /** What the caller should do. */
    public enum Verdict {
        /** Nothing. */
        OK,
        /** Teleport the player to {@link #rewindTo()} with {@link #referenceVelocity()}. */
        REWIND
    }

    private enum Phase { CONTACT, SETTLING, TRACKING }

    private Phase phase = Phase.CONTACT;
    private WorldPoint windowStart;
    /** Where the line says the player was at the window's start. */
    private WorldPoint lineStart;
    private long windowStartTick;
    private WorldVector reference = WorldVector.ZERO;
    private WorldPoint lastPosition;
    private boolean stalled;
    private final Deque<Long> strikes = new ArrayDeque<>();
    private int violations;
    private WorldPoint rewindTo;

    /**
     * One tick of one player.
     *
     * @param position where the server holds them now
     * @param free whether they are weightless and touch nothing
     * @param tick a monotonic tick counter
     * @return what to do
     */
    public Verdict observe(WorldPoint position, boolean free, long tick) {
        Objects.requireNonNull(position, "position");
        stalled = lastPosition != null && position.minus(lastPosition).length() < 1.0e-6;
        lastPosition = position;
        if (!free) {
            phase = Phase.CONTACT;
            return Verdict.OK;
        }
        if (phase == Phase.CONTACT) {
            startWindow(position, position, tick, Phase.SETTLING);
            return Verdict.OK;
        }
        long elapsed = tick - windowStartTick;
        if (elapsed < WINDOW_TICKS || (stalled && elapsed < (long) WINDOW_TICKS * MAX_WAIT_WINDOWS)) {
            return Verdict.OK;
        }
        WorldVector average = position.minus(windowStart).scaled(1.0 / elapsed);
        if (phase == Phase.SETTLING) {
            reference = average;
            startWindow(position, position, tick, Phase.TRACKING);
            return Verdict.OK;
        }
        WorldPoint onTheLine = lineStart.plus(reference.scaled(elapsed));
        double allowed = TOLERANCE_PER_TICK + RELATIVE_TOLERANCE * reference.length();
        if (average.minus(reference).length() <= allowed) {
            startWindow(position, position, tick, Phase.TRACKING);
            return Verdict.OK;
        }
        violations++;
        strikes.addLast(tick);
        while (!strikes.isEmpty() && strikes.peekFirst() <= tick - STRIKE_WINDOW_TICKS) {
            strikes.removeFirst();
        }
        if (strikes.size() >= STRIKES_TO_REWIND) {
            rewindTo = onTheLine;
            startWindow(onTheLine, onTheLine, tick, Phase.TRACKING);
            lastPosition = onTheLine;
            return Verdict.REWIND;
        }
        // The line is kept and so is where it says they are: the next window is judged from here
        // against the same velocity.
        startWindow(position, onTheLine, tick, Phase.TRACKING);
        return Verdict.OK;
    }

    /**
     * The server sent this player a velocity: knockback, an explosion, a decompression gust, or a
     * teleport (with the velocity it left them). That is the new line, from where they are now.
     *
     * @param position where the server holds them
     * @param velocity the velocity sent, metres per tick
     * @param tick the tick counter
     */
    public void impulse(WorldPoint position, WorldVector velocity, long tick) {
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(velocity, "velocity");
        reference = velocity;
        startWindow(position, position, tick, Phase.TRACKING);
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

    private void startWindow(WorldPoint position, WorldPoint line, long tick, Phase next) {
        windowStart = position;
        lineStart = line;
        windowStartTick = tick;
        lastPosition = position;
        phase = next;
    }
}
