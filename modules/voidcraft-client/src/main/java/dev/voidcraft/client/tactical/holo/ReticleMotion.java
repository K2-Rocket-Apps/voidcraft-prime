package dev.voidcraft.client.tactical.holo;

import dev.voidcraft.model.lock.LockState;
import java.util.EnumSet;
import java.util.Set;

/**
 * The targeting reticle's motion (ADR-0135 Amendment 3): when the seat's designation last changed, when its lock was
 * last made and when it was last lost, folded from what the seat's own Science report says frame by frame.
 *
 * <p>It decides nothing about the lock. The designation is the report's {@code solution.contact} and the state is the
 * lock row's own; this class only remembers the moments they changed, so a renderer can fly the reticle from the old
 * target to the new one, slam its brackets shut, snap its rings when the lock is made and shatter them when it goes.
 * Each change is also returned once as a {@link Cue}, which is what the console's sounds follow.
 */
public final class ReticleMotion {

    /** No contact. */
    public static final long NONE = Long.MIN_VALUE;

    /** How long the reticle takes to fly to a new target, milliseconds. */
    public static final long FLY_MS = 380;

    /** How long its brackets take to slam shut round the new target. */
    public static final long SLAM_MS = 500;

    /** How long the snap of a made lock shows. */
    public static final long SNAP_MS = 550;

    /** How long the shards of a lost lock fly. */
    public static final long SHATTER_MS = 600;

    /** What just happened, for whatever makes a sound of it. */
    public enum Cue {
        /** A contact was designated. */
        DESIGNATED,
        /** The lock on the designated contact was made. */
        LOCKED,
        /** The lock degraded. */
        DEGRADED,
        /** The designation was released, or its lock broke. */
        LOST
    }

    private static final long NEVER = Long.MIN_VALUE / 2;

    private boolean primed;
    private long token = NONE;
    private long previous = NONE;
    private long lost = NONE;
    private long designatedAt = NEVER;
    private long lockedAt = NEVER;
    private long lostAt = NEVER;
    private LockState state = LockState.UNLOCKED;

    /**
     * Folds one frame.
     *
     * @param designated the seat's designated contact, or {@link #NONE}
     * @param lock the seat's lock on it, {@code UNLOCKED} when it holds none
     * @param nowMs the frame's time, milliseconds
     * @return what changed since the last frame; empty on the first, which only records what is held
     */
    public Set<Cue> update(long designated, LockState lock, long nowMs) {
        LockState held = lock == null ? LockState.UNLOCKED : lock;
        EnumSet<Cue> cues = EnumSet.noneOf(Cue.class);
        if (!primed) {
            primed = true;
            token = designated;
            state = held;
            return cues;
        }
        if (designated != token) {
            if (designated == NONE) {
                lost = token;
                lostAt = nowMs;
                previous = NONE;
                cues.add(Cue.LOST);
            } else {
                previous = token;
                designatedAt = nowMs;
                cues.add(Cue.DESIGNATED);
            }
            token = designated;
            state = held;
            if (held == LockState.LOCKED && designated != NONE) {
                lockedAt = nowMs;
            }
            return cues;
        }
        if (held != state) {
            if (held == LockState.LOCKED) {
                lockedAt = nowMs;
                cues.add(Cue.LOCKED);
            } else if (held == LockState.DEGRADED) {
                cues.add(Cue.DEGRADED);
            } else if ((held == LockState.BROKEN || held == LockState.RELEASED) && token != NONE
                    && (state == LockState.LOCKED || state == LockState.DEGRADED)) {
                lost = token;
                lostAt = nowMs;
                cues.add(Cue.LOST);
            }
            state = held;
        }
        return cues;
    }

    /** @return the designated contact, or {@link #NONE} */
    public long token() {
        return token;
    }

    /** @return the contact the reticle flies from, or {@link #NONE} when it flies in from nowhere */
    public long previous() {
        return previous;
    }

    /** @return the contact whose lock was last lost, or {@link #NONE} */
    public long lost() {
        return lost;
    }

    /**
     * @param nowMs the frame's time
     * @return how far the reticle has flown to the designated contact, 0 to 1, eased
     */
    public double fly(long nowMs) {
        double x = clamp((nowMs - designatedAt) / (double) FLY_MS);
        return x * x * (3.0 - 2.0 * x);
    }

    /**
     * @param nowMs the frame's time
     * @return the brackets' size against their settled size: from 2.8 down to 1, overshooting once
     */
    public double slam(long nowMs) {
        double x = clamp((nowMs - designatedAt) / (double) SLAM_MS);
        if (x >= 1.0) {
            return 1.0;
        }
        double c1 = 1.70158;
        double c3 = c1 + 1.0;
        double back = 1.0 + c3 * Math.pow(x - 1.0, 3) + c1 * Math.pow(x - 1.0, 2);
        return 1.0 + (1.0 - back) * 1.8;
    }

    /**
     * @param nowMs the frame's time
     * @return how far the snap of a made lock has run, 0 to 1, or -1 when none is showing
     */
    public double snap(long nowMs) {
        long age = nowMs - lockedAt;
        return age < 0 || age >= SNAP_MS ? -1.0 : age / (double) SNAP_MS;
    }

    /**
     * @param nowMs the frame's time
     * @return how far the shards of a lost lock have flown, 0 to 1, or -1 when none are showing
     */
    public double shatter(long nowMs) {
        long age = nowMs - lostAt;
        return age < 0 || age >= SHATTER_MS ? -1.0 : age / (double) SHATTER_MS;
    }

    /**
     * @param nowMs the frame's time
     * @return milliseconds since the designation last changed; large when it never has
     */
    public long sinceDesignated(long nowMs) {
        return nowMs - designatedAt;
    }

    private static double clamp(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }
}
