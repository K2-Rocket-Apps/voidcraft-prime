package dev.voidcraft.client.weapon;

import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Objects;

/**
 * The client's bounded set of beam tracers currently visible.
 *
 * <p>Pure and engine-agnostic on purpose — it names no Minecraft and no Valkyrien Skies type — so
 * the whole lifetime/cap policy is unit-testable with no game running. Unlike
 * {@code ShieldImpactEffects}, a tracer is never coalesced: two shots a heartbeat apart are two
 * distinct beams a viewer should see as two distinct beams, not one that got brighter.
 *
 * <p><b>What bounds the work.</b> Insertion order is tick order, so the oldest tracer is always at
 * the head of the queue; accepting past {@code maxActiveTotal} evicts exactly one tracer from the
 * head, and pruning stops at the first unexpired tracer since every tracer shares one lifetime.
 * Per-frame cost is therefore a function of the configured cap, never of fire rate.
 *
 * <p>Single-threaded by contract: the client render thread owns an instance.
 */
public final class WeaponTracerEffects {

    private static final int DEFAULT_MAX_ACTIVE_TOTAL = 24;
    private static final long DEFAULT_LIFETIME_TICKS = 6;

    private final int maxActiveTotal;
    private final long lifetimeTicks;
    private final Deque<Tracer> active = new ArrayDeque<>();

    /**
     * @param maxActiveTotal the most tracers ever held live at once, positive
     * @param lifetimeTicks how many client ticks a tracer stays visible, positive
     */
    public WeaponTracerEffects(int maxActiveTotal, long lifetimeTicks) {
        if (maxActiveTotal <= 0) {
            throw new IllegalArgumentException("maxActiveTotal must be positive, got " + maxActiveTotal);
        }
        if (lifetimeTicks <= 0) {
            throw new IllegalArgumentException("lifetimeTicks must be positive, got " + lifetimeTicks);
        }
        this.maxActiveTotal = maxActiveTotal;
        this.lifetimeTicks = lifetimeTicks;
    }

    /** A store with the shipped default bounds. */
    public WeaponTracerEffects() {
        this(DEFAULT_MAX_ACTIVE_TOTAL, DEFAULT_LIFETIME_TICKS);
    }

    /**
     * Records one resolved fire attempt as a new, independent tracer.
     *
     * @param shipId the renderer's identity for the firing ship
     * @param origin the mount's ship-local firing point
     * @param endpoint the ray's ship-local terminus, hit or max-range miss
     * @param hit whether the shot found a solid cell
     * @param weaponKindOrdinal the mount's {@code WeaponKind} ordinal, for tracer style
     * @param nowTick the current client tick
     */
    public void accept(
            long shipId, ModelPoint origin, ModelPoint endpoint, boolean hit,
            int weaponKindOrdinal, long nowTick) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(endpoint, "endpoint");
        prune(nowTick);
        while (active.size() >= maxActiveTotal) {
            active.pollFirst();
        }
        active.addLast(new Tracer(shipId, origin, endpoint, hit, weaponKindOrdinal, nowTick, lifetimeTicks));
    }

    /**
     * Every tracer a renderer should draw this frame.
     *
     * @param nowTick the current client tick
     * @return the live tracers, oldest first
     */
    public List<Tracer> tracers(long nowTick) {
        prune(nowTick);
        return List.copyOf(active);
    }

    /**
     * How many tracers are live right now.
     *
     * @param nowTick the current client tick
     * @return the live count, never above the configured cap
     */
    public int activeCount(long nowTick) {
        prune(nowTick);
        return active.size();
    }

    /** Drops every tracer, for a disconnect or a dimension change. */
    public void clear() {
        active.clear();
    }

    private void prune(long nowTick) {
        while (!active.isEmpty() && active.peekFirst().expired(nowTick)) {
            active.pollFirst();
        }
    }

    /**
     * One live beam tracer.
     *
     * @param shipId the firing ship's identity
     * @param origin the mount's ship-local firing point
     * @param endpoint the ray's ship-local terminus
     * @param hit whether the shot found a solid cell
     * @param weaponKindOrdinal the mount's {@code WeaponKind} ordinal
     * @param startTick the client tick this tracer was accepted
     * @param lifetimeTicks how many ticks this tracer stays visible
     */
    public record Tracer(
            long shipId,
            ModelPoint origin,
            ModelPoint endpoint,
            boolean hit,
            int weaponKindOrdinal,
            long startTick,
            long lifetimeTicks) {

        public Tracer {
            Objects.requireNonNull(origin, "origin");
            Objects.requireNonNull(endpoint, "endpoint");
            if (lifetimeTicks <= 0) {
                throw new IllegalArgumentException(
                        "lifetimeTicks must be positive, got " + lifetimeTicks);
            }
        }

        private boolean expired(long nowTick) {
            return nowTick - startTick >= lifetimeTicks;
        }

        /**
         * How much of this tracer's life is left, for fade-out.
         *
         * @param nowTick the current client tick
         * @param partialTick the fraction of the current tick already elapsed, {@code [0, 1]}
         * @return {@code 1.0} at spawn, {@code 0.0} once expired
         */
        public double remainingFraction(long nowTick, double partialTick) {
            double elapsed = (nowTick - startTick) + partialTick;
            return Math.max(0.0, Math.min(1.0, 1.0 - elapsed / lifetimeTicks));
        }
    }
}
