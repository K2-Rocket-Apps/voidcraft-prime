package dev.voidcraft.application.lifesupport;

import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.Optional;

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
 * <p><b>The server may accelerate a player it is tracking</b> (ADR-0109 D10: the ion current). The speed it grants
 * is the line's but not the player's own, and the allowance below is made from the player's own, so a player who has
 * been carried through a field is judged as strictly as one at rest.
 * {@link #accelerate} changes the line's velocity from this tick on without restarting the window, so the player
 * stays policed against the line the push makes. A server velocity delivered as an {@link #impulse} every tick would
 * restart the window every tick and no window would ever reach the {@value #WINDOW_TICKS} ticks that are judged, so
 * a cheating client inside the field would never be struck.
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
    /**
     * How much of the line's velocity the server itself gave since the line was last taken from the player or set
     * by an impulse: the sum of every acceleration. The allowance for a window is made from the rest, the player's
     * own velocity, and not from this, so that time in a field buys no allowance (review I2).
     */
    private WorldVector granted = WorldVector.ZERO;
    /**
     * What the line has gained by acceleration since the window began, weighted by when: the sum of each
     * acceleration times the ticks into the window it was applied. The line has moved
     * {@code reference * elapsed - deficit} since the window began, which is {@code reference * elapsed} when nothing
     * was accelerated.
     */
    private WorldVector deficit = WorldVector.ZERO;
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
            granted = WorldVector.ZERO;
            startWindow(position, position, tick, Phase.TRACKING);
            return Verdict.OK;
        }
        WorldPoint onTheLine = lineStart.plus(reference.scaled(elapsed).minus(deficit));
        // The allowance scales with the player's own speed, as before. Speed the server gave them (the ion current)
        // buys none: it would grow with every second in a field, outlast it, and let through thrust that is struck at
        // rest. With nothing granted this is exactly the reference's length, so the check is as it always was.
        double allowed = TOLERANCE_PER_TICK + RELATIVE_TOLERANCE * reference.minus(granted).length();
        // The line's mean velocity over the window is the reference less the deficit's share, which is the
        // reference itself when nothing was accelerated.
        if (average.minus(reference).plus(deficit.scaled(1.0 / elapsed)).length() <= allowed) {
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
        granted = WorldVector.ZERO;
        startWindow(position, position, tick, Phase.TRACKING);
    }

    /**
     * The server accelerates this player (the ion current, ADR-0109 D10): their line's velocity gains
     * {@code perTickSquared} from the next tick on, and the window is <b>not</b> restarted, so the player is judged
     * against the line the acceleration makes. The caller tells the client the velocity returned, and the player
     * follows it, which is what keeps them on the line.
     *
     * <p>Refused while the player touches something or the line is not yet known (the first window after contact or a
     * teleport): there is no line to accelerate, and a player who is holding on is not carried.
     *
     * @param perTickSquared the velocity change per tick, in metres per tick
     * @param tick the tick counter
     * @return the line's new velocity in metres per tick, or empty when there is no tracked line
     */
    public Optional<WorldVector> accelerate(WorldVector perTickSquared, long tick) {
        Objects.requireNonNull(perTickSquared, "perTickSquared");
        if (phase != Phase.TRACKING) {
            return Optional.empty();
        }
        reference = reference.plus(perTickSquared);
        granted = granted.plus(perTickSquared);
        deficit = deficit.plus(perTickSquared.scaled((double) (tick - windowStartTick)));
        return Optional.of(reference);
    }

    /** @return whether the check holds a line it is judging the player against: not in contact, not settling */
    public boolean tracking() {
        return phase == Phase.TRACKING;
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
        deficit = WorldVector.ZERO;
        lastPosition = position;
        phase = next;
    }
}
