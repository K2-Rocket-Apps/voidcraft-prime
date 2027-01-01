package dev.voidcraft.client.viewscreen;

import java.util.Arrays;

/**
 * When the hull-camera pass runs: a wall-clock rate per leased picture, at most one pass a frame, and a
 * rate slowed only as far as keeps the pass's share of the client's time under a budget (ADR-0083 D1, as
 * amended by ADR-0092).
 *
 * <p>Issue #215 re-rendered a near panel's picture on every frame and a distant one's on every third, so
 * the cost of the nested world render grew with the frame rate: at 300 frames a second it was 300 world
 * renders a second, and both pooled pictures could render in the same frame. A live profile of the USS
 * Cosco's main bridge put 14% of the render thread in that nested pass, before its GL work. Now:
 *
 * <ul>
 *   <li><b>A rate, not a frame cadence.</b> A picture within {@value ViewscreenRenderPlan#FULL_RATE_DISTANCE_METRES}
 *       m is refreshed at most {@value #NEAR_HZ} times a second, one beyond it at most {@value #DISTANT_HZ}
 *       times — and, as before, only on every {@value ViewscreenRenderPlan#DISTANT_FRAME_INTERVAL}rd frame.
 *       A new lease's first picture is due at once.</li>
 *   <li><b>One pass a frame.</b> When both pooled pictures are due, one renders now and the other next
 *       frame: the more overdue first, and on a tie the one that did not render last, so the two
 *       alternate.</li>
 *   <li><b>A share of the time, not a cost per pass.</b> Every {@value #WINDOW} passes, or every second once
 *       it has {@value #MIN_WINDOW}, the scheduler takes their mean cost and stretches every picture's
 *       interval just far enough that the passes of every leased picture together take at most
 *       {@value #SHARE_PERCENT}% of the time: a 5 ms pass keeps one picture at the full 20 a second, an 8 ms
 *       one gives 12.5, a 20 ms one 5. It never stretches past {@value #FLOOR_HZ} pictures a second, and while
 *       it is stretched no two consecutive frames carry a pass. ADR-0083 halved the rate whenever the p95
 *       was over 4 ms instead, whatever the rate already was, so every pass dearer than 4 ms — the nested
 *       render of a capital hull's surroundings on an ordinary GPU — sat at 2 pictures a second.</li>
 *   <li><b>Every frame while the view itself is the show.</b> Under {@link #setLive live} (a warp) the rate caps are
 *       lifted, for near and distant panels alike and for both pictures in one frame: warp space streaming past at
 *       20 pictures a second reads as a stutter next to windows that move every frame. The share still holds, at
 *       {@value #LIVE_SHARE_FACTOR} times its size, so a dear pass slows the picture rather than the game.</li>
 * </ul>
 *
 * <p>The panel itself is still drawn every frame at the ship's current pose; only the picture on it
 * refreshes at this rate, with its overlay drawn into it from the same pose (ADR-0066 D3). Pure and
 * allocation-free: the renderer calls it once a frame with its two slots. Render thread only.
 */
public final class ViewscreenPassScheduler {

    /** Pictures a second for a near panel, at the full rate. */
    public static final int NEAR_HZ = 20;

    /** Pictures a second for a distant panel, at the full rate. */
    public static final int DISTANT_HZ = 8;

    /** The fewest pictures a second the adaptive rate falls to. */
    public static final int FLOOR_HZ = 2;

    /** A near picture's shortest interval at the full rate: 50 ms. */
    public static final long NEAR_INTERVAL_NANOS = 1_000_000_000L / NEAR_HZ;

    /** A distant picture's shortest interval at the full rate: 125 ms. */
    public static final long DISTANT_INTERVAL_NANOS = 1_000_000_000L / DISTANT_HZ;

    /** The longest interval the adaptive rate stretches to: 500 ms. */
    public static final long FLOOR_INTERVAL_NANOS = 1_000_000_000L / FLOOR_HZ;

    /** The most of the client's time the passes of every leased picture may take together, per cent. */
    public static final int SHARE_PERCENT = 10;

    /** How many times its usual share of the time the pass may take while live. */
    public static final int LIVE_SHARE_FACTOR = 5;

    /** How many passes an adjustment looks at, at most. */
    public static final int WINDOW = 20;

    /** How many passes an adjustment needs before a second is up. */
    public static final int MIN_WINDOW = 5;

    /** How long a window runs before it is judged on fewer than {@link #WINDOW} passes. */
    public static final long WINDOW_NANOS = 1_000_000_000L;

    /** A slot that has no picture yet. */
    public static final long NEVER = Long.MIN_VALUE;

    /** Neither slot is to render. */
    public static final int NONE = -1;

    private final long[] lastPass = new long[ViewscreenRenderPlan.MAX_TARGETS];
    private final long[] window = new long[WINDOW];
    private final long[] sorted = new long[WINDOW];
    private int windowSize;
    private long windowStart;
    /** The interval the pass's cost asks for, zero while it asks for nothing longer than the full rate's. */
    private long costInterval;
    private int leasedSlots = 1;
    private int sharePercent = SHARE_PERCENT;
    private boolean live;
    private long lastMeanNanos;
    private int lastSlot = NONE;
    private long lastPassFrame = Long.MIN_VALUE;
    private double lastP50Ms;
    private double lastP95Ms;
    private double lastMeanMs;

    public ViewscreenPassScheduler() {
        Arrays.fill(lastPass, NEVER);
    }

    private boolean warpSky;

    /** A cut to another sky invalidates both pictures without forgetting the measured frame budget. */
    public void warpSky(boolean inWarp) {
        if (warpSky != inWarp) {
            warpSky = inWarp;
            Arrays.fill(lastPass, NEVER);
        }
    }

    /**
     * A slot was leased to a new panel: its first picture is due at once.
     *
     * @param slot the slot
     */
    public void leased(int slot) {
        lastPass[slot] = NEVER;
    }

    /**
     * How long a picture at a distance waits between refreshes at the current rate.
     *
     * @param distanceMetres the panel's distance
     * @return nanoseconds
     */
    public long interval(double distanceMetres) {
        if (live) {
            return Math.min(FLOOR_INTERVAL_NANOS,
                    lastMeanNanos * leasedSlots * 100L / (sharePercent * LIVE_SHARE_FACTOR));
        }
        long base = distanceMetres <= ViewscreenRenderPlan.FULL_RATE_DISTANCE_METRES
                ? NEAR_INTERVAL_NANOS
                : DISTANT_INTERVAL_NANOS;
        return Math.min(FLOOR_INTERVAL_NANOS, Math.max(base, costInterval));
    }

    /**
     * Whether a leased slot's picture is owed a render this frame.
     *
     * @param slot the slot
     * @param frame the client frame sequence
     * @param nowNanos the frame's time
     * @param distanceMetres its panel's distance
     * @return true when due
     */
    public boolean due(int slot, long frame, long nowNanos, double distanceMetres) {
        long last = lastPass[slot];
        if (last == NEVER) {
            return true;
        }
        if (live) {
            return nowNanos > last && nowNanos - last >= interval(distanceMetres);
        }
        if (distanceMetres > ViewscreenRenderPlan.FULL_RATE_DISTANCE_METRES
                && Math.floorMod(frame, ViewscreenRenderPlan.DISTANT_FRAME_INTERVAL) != 0L) {
            return false;
        }
        return nowNanos - last >= interval(distanceMetres);
    }

    /**
     * The one slot to render this frame, if any.
     *
     * @param frame the client frame sequence
     * @param nowNanos the frame's time
     * @param leased0 whether slot 0 holds a panel
     * @param distance0 slot 0's panel's distance
     * @param leased1 whether slot 1 holds a panel
     * @param distance1 slot 1's panel's distance
     * @return the slot, or {@link #NONE}
     */
    public int pick(long frame, long nowNanos, boolean leased0, double distance0, boolean leased1, double distance1) {
        int newLeasedSlots = Math.max(1, (leased0 ? 1 : 0) + (leased1 ? 1 : 0));
        if (newLeasedSlots != leasedSlots) {
            leasedSlots = newLeasedSlots;
            updateCostInterval();
        }
        boolean due0 = leased0 && due(0, frame, nowNanos, distance0);
        boolean due1 = leased1 && due(1, frame, nowNanos, distance1);
        boolean fresh0 = due0 && lastPass[0] == NEVER;
        boolean fresh1 = due1 && lastPass[1] == NEVER;
        if (fresh0 || fresh1) {
            // A new lease must never show bytes a previous lease left: its first picture comes first.
            if (fresh0 && fresh1) {
                return distance1 < distance0 ? 1 : 0;
            }
            return fresh0 ? 0 : 1;
        }
        if (!live && throttled() && frame - lastPassFrame < 2L) {
            // Throttled: no two consecutive frames carry a pass.
            return NONE;
        }
        if (due0 && due1) {
            double overdue0 = (nowNanos - lastPass[0]) / (double) interval(distance0);
            double overdue1 = (nowNanos - lastPass[1]) / (double) interval(distance1);
            if (overdue0 == overdue1) {
                return lastSlot == 0 ? 1 : 0;
            }
            return overdue0 > overdue1 ? 0 : 1;
        }
        return due0 ? 0 : due1 ? 1 : NONE;
    }

    /**
     * Records a pass and, every {@value #WINDOW} passes or every second, adjusts the rate.
     *
     * @param slot the slot rendered
     * @param frame the client frame sequence
     * @param nowNanos when its pass began
     * @param passNanos how long the pass took
     * @return whether the rate changed
     */
    public boolean rendered(int slot, long frame, long nowNanos, long passNanos) {
        lastPass[slot] = nowNanos;
        lastSlot = slot;
        lastPassFrame = frame;
        if (windowSize == 0) {
            windowStart = nowNanos;
        }
        window[windowSize++] = Math.max(0L, passNanos);
        boolean full = windowSize == WINDOW;
        boolean timely = windowSize >= MIN_WINDOW && nowNanos - windowStart >= WINDOW_NANOS;
        if (!full && !timely) {
            return false;
        }
        int size = windowSize;
        System.arraycopy(window, 0, sorted, 0, size);
        Arrays.sort(sorted, 0, size);
        long total = 0L;
        for (int i = 0; i < size; i++) {
            total += sorted[i];
        }
        long mean = total / size;
        lastP50Ms = sorted[(int) Math.ceil(0.50 * size) - 1] / 1_000_000.0;
        lastP95Ms = sorted[(int) Math.ceil(0.95 * size) - 1] / 1_000_000.0;
        lastMeanMs = mean / 1_000_000.0;
        lastMeanNanos = mean;
        windowSize = 0;
        long before = interval(0.0);
        // Each leased picture refreshes once an interval, so the passes take mean * slots / interval of
        // the time: the interval that holds that to the share, and no longer.
        updateCostInterval();
        return !live && interval(0.0) != before;
    }

    /**
     * Lifts the rate caps, or puts them back: the picture is drawn every frame its cost allows.
     *
     * @param live whether what the picture shows moves every frame and is what the crew are watching
     */
    public void setLive(boolean live) {
        this.live = live;
    }

    /** @return whether the rate caps are lifted */
    public boolean live() {
        return live;
    }

    /** Sets the adaptive target; the two-per-second floor can exceed it for very costly passes. */
    public void setSharePercent(int percent) {
        if (percent < 1 || percent > SHARE_PERCENT) {
            throw new IllegalArgumentException("share must be between 1 and " + SHARE_PERCENT);
        }
        if (sharePercent != percent) {
            sharePercent = percent;
            updateCostInterval();
        }
    }

    /** @return the current adaptive target, as a percentage */
    public int sharePercent() { return sharePercent; }

    private void updateCostInterval() {
        long wanted = lastMeanNanos * leasedSlots * 100L / sharePercent;
        costInterval = wanted <= NEAR_INTERVAL_NANOS ? 0L : Math.min(FLOOR_INTERVAL_NANOS, wanted);
    }

    /** Forgets every slot and the rate, as a change of level does. */
    public void reset() {
        warpSky = false;
        Arrays.fill(lastPass, NEVER);
        windowSize = 0;
        costInterval = 0L;
        leasedSlots = 1;
        live = false;
        lastMeanMs = 0.0;
        lastMeanNanos = 0L;
        lastSlot = NONE;
        lastPassFrame = Long.MIN_VALUE;
        lastP50Ms = 0.0;
        lastP95Ms = 0.0;
    }

    /** @return whether the pass's cost has stretched the near picture's interval past the full rate's */
    public boolean throttled() {
        return !live && costInterval > NEAR_INTERVAL_NANOS;
    }

    /** @return the near rate now, pictures a second */
    public double nearHz() {
        return 1_000_000_000.0 / interval(0.0);
    }

    /** @return the distant rate now, pictures a second */
    public double distantHz() {
        return 1_000_000_000.0 / interval(Double.MAX_VALUE);
    }

    /** @return the last adjustment window's median pass, milliseconds */
    public double lastP50Ms() {
        return lastP50Ms;
    }

    /** @return the last adjustment window's 95th-percentile pass, milliseconds */
    public double lastP95Ms() {
        return lastP95Ms;
    }

    /** @return the last adjustment window's mean pass, milliseconds */
    public double lastMeanMs() {
        return lastMeanMs;
    }
}
