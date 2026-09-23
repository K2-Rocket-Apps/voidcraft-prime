package dev.voidcraft.client.projectile;

import dev.voidcraft.model.projectile.TorpedoTrailDetail;
import dev.voidcraft.model.projectile.TorpedoTrailStyle;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The client's bounded set of guided-round exhaust trail points currently visible, across every
 * round in flight at once.
 *
 * <p>Pure and engine-agnostic on purpose, exactly like {@code WeaponTracerEffects}: it names no
 * Minecraft and no rendering type, so the whole cadence/lifetime/cap policy is unit-testable with no
 * game running.
 *
 * <p><b>One global cap, not one per round.</b> Issue #154 requires a single hard bound on the total
 * number of live points summed across every round, so that a large engagement degrades gracefully —
 * every trail gets a little shorter — rather than one round's trail growing without bound while
 * others starve. Insertion order is emission order, so the oldest point anywhere is always at the
 * head of the queue and accepting past {@code maxActivePoints} evicts from the head, exactly as
 * {@code WeaponTracerEffects} evicts tracers.
 *
 * <p><b>Emission is gated per round, independent of the global cap.</b> A round may only lay down a
 * new point once {@link TorpedoTrailStyle#emissionIntervalTicks} have passed since its last one, so a
 * fast client tick rate cannot spend the shared budget faster than the trail is supposed to grow —
 * "per tick, not per frame" is enforced here, against the caller's own tick clock, not against wall
 * time. The per-round cadence is tracked in a map bounded the same way {@code
 * ProjectileTracks.pendingMunitionKinds} is: insertion-ordered and capped, so a round whose sender
 * goes silent costs one entry until an older one is evicted, never unbounded growth.
 *
 * <p><b>A terminal event is a permanent stop, not a cadence reset.</b> {@link #stopEmitting} is
 * called once a round's flight has ended and never lets that round emit again until {@link #clear};
 * it is tracked separately from the cadence map so that forgetting the cadence entry cannot be
 * mistaken for a round that has simply never emitted yet.
 *
 * <p><b>What bounds the work.</b> Pruning is a single full pass rather than a walk that stops at the
 * first unexpired entry, for the same reason {@code WeaponTracerEffects}'s is: points emitted at
 * reduced detail carry a shorter lifetime than points emitted at full detail, so a younger reduced
 * point can expire before an older full-detail one, and a head-only walk would leak it. The pass is
 * bounded by {@code maxActivePoints}, never by round count or fire rate.
 *
 * <p>Single-threaded by contract: the client tick thread owns an instance.
 */
public final class TorpedoTrailEffects {

    private final int maxActivePoints;
    private final Deque<Point> active = new ArrayDeque<>();
    private final Map<Long, Long> lastEmissionTick = new LinkedHashMap<>();
    private final Set<Long> stopped = new LinkedHashSet<>();

    /**
     * @param maxActivePoints the most trail points ever held live at once, across every round,
     *     positive
     */
    public TorpedoTrailEffects(int maxActivePoints) {
        if (maxActivePoints <= 0) {
            throw new IllegalArgumentException("maxActivePoints must be positive, got " + maxActivePoints);
        }
        this.maxActivePoints = maxActivePoints;
    }

    /** A store with the shipped default bound. */
    public TorpedoTrailEffects() {
        this(TorpedoTrailStyle.MAX_ACTIVE_POINTS);
    }

    /**
     * Considers laying down one more trail point for one round, from its current interpolated
     * position.
     *
     * <p>Called once per client tick per live round — never per frame, which is what makes the
     * resulting trail's shape independent of how fast a client is rendering. Whether a point is
     * actually created depends on the round's own emission cadence at the given range: too soon since
     * its last point, or past {@code cullBeyondMetres}, and nothing happens.
     *
     * @param projectileVisualId the round's visual id
     * @param munitionKindOrdinal the round's munition-kind ordinal, carried on the point so a
     *     renderer can colour it without a second lookup
     * @param worldX the round's current interpolated position, world x
     * @param worldY the round's current interpolated position, world y
     * @param worldZ the round's current interpolated position, world z
     * @param distanceFromViewerMetres how far the round is from the viewer right now
     * @param cullBeyondMetres the range at or past which nothing is emitted; the caller passes the
     *     broadcast interest radius, since this module may not name the transport that constant
     *     lives on — {@link TorpedoTrailStyle#MAX_DRAW_RANGE_METRES} is only a restatement of it for
     *     validating {@link TorpedoTrailStyle#REDUCED_BEYOND_METRES} against, never the value used
     *     here
     * @param nowTick the current client tick
     * @return true when a point was laid down
     */
    public boolean observeTick(
            long projectileVisualId,
            int munitionKindOrdinal,
            double worldX,
            double worldY,
            double worldZ,
            double distanceFromViewerMetres,
            double cullBeyondMetres,
            long nowTick) {
        if (stopped.contains(projectileVisualId)) {
            return false;
        }
        if (!Double.isFinite(worldX) || !Double.isFinite(worldY) || !Double.isFinite(worldZ)) {
            return false;
        }
        TorpedoTrailDetail detail = TorpedoTrailDetail.select(
                distanceFromViewerMetres, TorpedoTrailStyle.REDUCED_BEYOND_METRES, cullBeyondMetres);
        if (!detail.emitsPoints()) {
            return false;
        }
        long interval = TorpedoTrailStyle.emissionIntervalTicks(detail);
        Long last = lastEmissionTick.get(projectileVisualId);
        if (last != null && nowTick - last < interval) {
            return false;
        }
        prune(nowTick);
        while (active.size() >= maxActivePoints) {
            active.pollFirst();
        }
        active.addLast(new Point(
                projectileVisualId, munitionKindOrdinal, worldX, worldY, worldZ, nowTick,
                TorpedoTrailStyle.pointLifetimeTicks(detail)));
        rememberEmission(projectileVisualId, nowTick);
        return true;
    }

    /**
     * Stops a round's trail from growing any further, for a terminal event.
     *
     * <p>Deliberately does not touch {@link #active}: an intercepted or impacted round's existing
     * points stay exactly where they were laid down and fade out on their own lifetime, so a viewer
     * still sees the dissipating trail behind a round that no longer exists.
     *
     * <p>Permanent until {@link #clear}, not merely a cadence reset: a round whose sender goes
     * silent normally stops appearing in the caller's per-tick sweep entirely (its track is forgotten
     * in the same moment), but this store's own contract does not lean on that — a stopped round must
     * never emit again through this call alone, since forgetting only its cadence entry would let a
     * stray call read it as a round that has simply never emitted, and emit for it anyway. Bounded the
     * same way {@code InterceptFlashEffects.flashedRounds} is, since a visual id never repeats within
     * one connection's lifetime and {@link #clear} is what starts a new one.
     *
     * @param projectileVisualId the round's visual id
     */
    public void stopEmitting(long projectileVisualId) {
        lastEmissionTick.remove(projectileVisualId);
        if (!stopped.add(projectileVisualId)) {
            return;
        }
        Iterator<Long> oldestFirst = stopped.iterator();
        while (stopped.size() > TorpedoTrailStyle.MAX_STOPPED_ROUNDS && oldestFirst.hasNext()) {
            oldestFirst.next();
            oldestFirst.remove();
        }
    }

    /**
     * Every trail point a renderer should draw this frame, oldest first.
     *
     * @param nowTick the current client tick
     * @return the live points, oldest first
     */
    public List<Point> points(long nowTick) {
        prune(nowTick);
        return List.copyOf(active);
    }

    /**
     * The live points grouped by round, each round's list oldest first, for a renderer to chain into
     * ribbon segments.
     *
     * @param nowTick the current client tick
     * @return the live points, grouped by round
     */
    public Map<Long, List<Point>> pointsByRound(long nowTick) {
        prune(nowTick);
        Map<Long, List<Point>> byRound = new LinkedHashMap<>();
        for (Point point : active) {
            byRound.computeIfAbsent(point.projectileVisualId(), key -> new ArrayList<>()).add(point);
        }
        for (Map.Entry<Long, List<Point>> entry : byRound.entrySet()) {
            entry.setValue(List.copyOf(entry.getValue()));
        }
        return byRound;
    }

    /**
     * How many trail points are live right now, across every round.
     *
     * @param nowTick the current client tick
     * @return the live count, never above the configured cap
     */
    public int activeCount(long nowTick) {
        prune(nowTick);
        return active.size();
    }

    /**
     * Drops every point, every round's emission cadence, and every remembered stop, for a
     * disconnect or reset.
     */
    public void clear() {
        active.clear();
        lastEmissionTick.clear();
        stopped.clear();
    }

    private void prune(long nowTick) {
        active.removeIf(point -> point.expired(nowTick));
    }

    private void rememberEmission(long projectileVisualId, long nowTick) {
        // Re-insert at the tail: this round just emitted, so its cadence entry is the last to be
        // evicted, exactly the ProjectileTracks.tracks re-insertion idiom.
        lastEmissionTick.remove(projectileVisualId);
        lastEmissionTick.put(projectileVisualId, nowTick);
        Iterator<Map.Entry<Long, Long>> oldestFirst = lastEmissionTick.entrySet().iterator();
        while (lastEmissionTick.size() > TorpedoTrailStyle.MAX_TRACKED_ROUNDS && oldestFirst.hasNext()) {
            oldestFirst.next();
            oldestFirst.remove();
        }
    }

    /**
     * One live trail point.
     *
     * @param projectileVisualId the round this point belongs to
     * @param munitionKindOrdinal the round's munition-kind ordinal at the moment this point was laid
     *     down
     * @param worldX the world-space x this point was emitted at
     * @param worldY the world-space y this point was emitted at
     * @param worldZ the world-space z this point was emitted at
     * @param startTick the client tick this point was emitted on
     * @param lifetimeTicks how many ticks this point stays visible, fixed at emission from the
     *     detail level in force at the time
     */
    public record Point(
            long projectileVisualId,
            int munitionKindOrdinal,
            double worldX,
            double worldY,
            double worldZ,
            long startTick,
            long lifetimeTicks) {

        public Point {
            if (lifetimeTicks <= 0) {
                throw new IllegalArgumentException("lifetimeTicks must be positive, got " + lifetimeTicks);
            }
        }

        private boolean expired(long nowTick) {
            return nowTick - startTick >= lifetimeTicks;
        }

        /**
         * How much of this point's life is left, for its tapering, fading ribbon segment.
         *
         * @param nowTick the current client tick
         * @param partialTick the fraction of the current tick already elapsed, {@code [0, 1]}
         * @return {@code 1.0} at emission, {@code 0.0} once expired
         */
        public double remainingFraction(long nowTick, double partialTick) {
            double elapsed = (nowTick - startTick) + partialTick;
            return Math.max(0.0, Math.min(1.0, 1.0 - elapsed / lifetimeTicks));
        }
    }
}
