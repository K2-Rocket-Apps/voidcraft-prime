package dev.voidcraft.client.pointdefense;

import dev.voidcraft.model.pointdefense.PointDefenseTracerStyle;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The client's bounded set of point-defense bursts currently visible.
 *
 * <p>Pure and engine-agnostic on purpose, like {@code WeaponTracerEffects}, and <b>a separate store
 * from it on purpose</b>. Issue #156 requires that point-defense tracers be capped apart from the
 * main battery's so that a busy array cannot evict every beam. That is made true here by
 * construction rather than by a per-class quota inside one shared store: a burst is only ever held
 * here, so however fast it arrives the only thing it can evict is another burst. The test that
 * holds this against the real shared client state lives beside that state.
 *
 * <p><b>What bounds the work.</b> Insertion order is tick order, so the oldest burst is always at
 * the head and accepting past the cap evicts from the head. Pruning is a full pass bounded by the
 * cap, not by the fire rate, so per-frame cost is a function of
 * {@link PointDefenseTracerStyle#MAX_ACTIVE_BURSTS} and never of how fast an array is firing.
 *
 * <p>Single-threaded by contract: the client render thread owns an instance.
 */
public final class PointDefenseTracerEffects {

    private final int maxActiveBursts;
    private final Deque<PointDefenseBurst> active = new ArrayDeque<>();

    /**
     * @param maxActiveBursts the most bursts ever held live at once, positive
     */
    public PointDefenseTracerEffects(int maxActiveBursts) {
        if (maxActiveBursts <= 0) {
            throw new IllegalArgumentException("maxActiveBursts must be positive, got " + maxActiveBursts);
        }
        this.maxActiveBursts = maxActiveBursts;
    }

    /** A store with the shipped default bound. */
    public PointDefenseTracerEffects() {
        this(PointDefenseTracerStyle.MAX_ACTIVE_BURSTS);
    }

    /**
     * Records one committed shot as a new, independent burst.
     *
     * @param shipId the renderer's identity for the firing ship
     * @param origin the mount's ship-local firing point
     * @param target where the engaged round was, in the same ship-local space
     * @param hit whether the server committed the shot as stopping the round
     * @param nowTick the current client tick
     * @return true when the shot was stored, false when it could not be drawn and was dropped
     */
    public boolean accept(long shipId, ModelPoint origin, ModelPoint target, boolean hit, long nowTick) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(target, "target");
        Optional<PointDefenseBurst> burst = PointDefenseBurst.launch(shipId, origin, target, hit, nowTick);
        if (burst.isEmpty()) {
            return false;
        }
        prune(nowTick);
        while (active.size() >= maxActiveBursts) {
            active.pollFirst();
        }
        active.addLast(burst.get());
        return true;
    }

    /**
     * Every burst a renderer should draw this frame.
     *
     * @param nowTick the current client tick
     * @return the live bursts, oldest first
     */
    public List<PointDefenseBurst> bursts(long nowTick) {
        prune(nowTick);
        return List.copyOf(active);
    }

    /**
     * How many bursts are live right now.
     *
     * @param nowTick the current client tick
     * @return the live count, never above the configured cap
     */
    public int activeCount(long nowTick) {
        prune(nowTick);
        return active.size();
    }

    /** Drops every burst, for a disconnect or a dimension change. */
    public void clear() {
        active.clear();
    }

    private void prune(long nowTick) {
        active.removeIf(burst -> burst.expired(nowTick));
    }
}
