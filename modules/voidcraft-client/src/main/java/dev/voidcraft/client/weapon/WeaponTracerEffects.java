package dev.voidcraft.client.weapon;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.weapon.WeaponTracerStyle;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The client's bounded set of beam tracers currently visible.
 *
 * <p>Pure and engine-agnostic on purpose — it names no Minecraft and no Valkyrien Skies type — so
 * the whole lifetime/cap policy is unit-testable with no game running. Unlike
 * {@code ShieldImpactEffects}, a tracer is never coalesced: two shots a heartbeat apart are two
 * distinct beams a viewer should see as two distinct beams, not one that got brighter.
 *
 * <p><b>Two clocks, one store.</b> A tracer carries its own beam lifetime <i>and</i> its own,
 * strictly shorter, flash lifetime, both taken from its firing kind's {@link WeaponTracerStyle}, so
 * a spinal discharge burns longer than a turret's and a muzzle flash is gone well before the beam
 * that follows it. Issue #149 kept this as one store rather than adding a second one for the
 * flashes: a flash is a property of the shot that spawned it, and a shot has exactly one entry
 * here, so there stays one cap and one prune loop to reason about.
 *
 * <p><b>What bounds the work.</b> Insertion order is tick order, so the oldest tracer is always at
 * the head of the queue and accepting past {@code maxActiveTotal} evicts from the head. Pruning is
 * a single full pass rather than a walk that stops at the first unexpired entry: with per-kind
 * lifetimes a younger short-lived beam can expire while an older long-lived one is still burning,
 * and a head-only walk would leak it. The pass is bounded by the cap, not by the fire rate, which
 * is the property that actually matters — per-frame cost is a function of
 * {@link WeaponTracerStyle#MAX_ACTIVE_TRACERS}, never of how fast anyone is shooting.
 *
 * <p>Single-threaded by contract: the client render thread owns an instance.
 */
public final class WeaponTracerEffects {

    private final int maxActiveTotal;
    private final Deque<Tracer> active = new ArrayDeque<>();

    /**
     * @param maxActiveTotal the most tracers ever held live at once, positive
     */
    public WeaponTracerEffects(int maxActiveTotal) {
        if (maxActiveTotal <= 0) {
            throw new IllegalArgumentException("maxActiveTotal must be positive, got " + maxActiveTotal);
        }
        this.maxActiveTotal = maxActiveTotal;
    }

    /** A store with the shipped default bound, which is the one the quad budget allows. */
    public WeaponTracerEffects() {
        this(WeaponTracerStyle.MAX_ACTIVE_TRACERS);
    }

    /**
     * Records one resolved fire attempt as a new, independent tracer.
     *
     * @param shipId the renderer's identity for the firing ship
     * @param origin the mount's ship-local firing point
     * @param endpoint the ray's ship-local terminus, hit or max-range miss
     * @param hit whether the shot found a solid cell
     * @param weaponKindOrdinal the mount's {@code WeaponKind} ordinal, which selects the style
     * @param nowTick the current client tick
     */
    public void accept(
            long shipId, ModelPoint origin, ModelPoint endpoint, boolean hit,
            int weaponKindOrdinal, long nowTick) {
        accept(shipId, origin, endpoint, hit, weaponKindOrdinal, nowTick, Optional.empty());
    }

    /**
     * Records one resolved fire attempt, with the world-space span the server resolved it at, which
     * a renderer draws from when it is not rendering the firing ship (ADR-0064).
     *
     * @param shipId the renderer's identity for the firing ship
     * @param origin the mount's ship-local firing point
     * @param endpoint the ray's ship-local terminus, hit or max-range miss
     * @param hit whether the shot found a solid cell
     * @param weaponKindOrdinal the mount's {@code WeaponKind} ordinal, which selects the style
     * @param nowTick the current client tick
     * @param worldSpan the same two points in world space, when the server sent them
     */
    public void accept(
            long shipId, ModelPoint origin, ModelPoint endpoint, boolean hit,
            int weaponKindOrdinal, long nowTick, Optional<WorldSpan> worldSpan) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(worldSpan, "worldSpan");
        Objects.requireNonNull(endpoint, "endpoint");
        WeaponTracerStyle style = WeaponTracerStyle.forOrdinal(weaponKindOrdinal);
        prune(nowTick);
        while (active.size() >= maxActiveTotal) {
            active.pollFirst();
        }
        active.addLast(new Tracer(
                shipId,
                origin,
                endpoint,
                hit,
                weaponKindOrdinal,
                nowTick,
                style.lifetimeTicks(),
                style.flashLifetimeTicks(),
                worldSpan));
    }

    /**
     * A shot's two committed points in world space, as the server resolved them.
     *
     * @param origin the firing point
     * @param endpoint the terminus
     */
    public record WorldSpan(WorldPoint origin, WorldPoint endpoint) {
        public WorldSpan {
            Objects.requireNonNull(origin, "origin");
            Objects.requireNonNull(endpoint, "endpoint");
        }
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
        active.removeIf(tracer -> tracer.expired(nowTick));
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
     * @param lifetimeTicks how many ticks the beam stays visible
     * @param flashLifetimeTicks how many ticks the muzzle and impact flashes stay visible; shorter
     *     than {@code lifetimeTicks}, so the flashes are always gone first
     * @param worldSpan the shot in world space, for a renderer not rendering the firing ship
     */
    public record Tracer(
            long shipId,
            ModelPoint origin,
            ModelPoint endpoint,
            boolean hit,
            int weaponKindOrdinal,
            long startTick,
            long lifetimeTicks,
            long flashLifetimeTicks,
            Optional<WorldSpan> worldSpan) {

        /** The share of a beam's life it burns at full brightness before it starts to fade. */
        public static final double HOLD_SHARE = 0.4;

        public Tracer {
            Objects.requireNonNull(origin, "origin");
            Objects.requireNonNull(endpoint, "endpoint");
            Objects.requireNonNull(worldSpan, "worldSpan");
            if (lifetimeTicks <= 0) {
                throw new IllegalArgumentException(
                        "lifetimeTicks must be positive, got " + lifetimeTicks);
            }
            if (flashLifetimeTicks <= 0 || flashLifetimeTicks > lifetimeTicks) {
                throw new IllegalArgumentException(
                        "flashLifetimeTicks must be positive and no longer than lifetimeTicks, got "
                                + flashLifetimeTicks + " against " + lifetimeTicks);
            }
        }

        private boolean expired(long nowTick) {
            return nowTick - startTick >= lifetimeTicks;
        }

        /**
         * How much of the beam's life is left, for fade-out.
         *
         * @param nowTick the current client tick
         * @param partialTick the fraction of the current tick already elapsed, {@code [0, 1]}
         * @return {@code 1.0} at spawn, {@code 0.0} once expired
         */
        public double remainingFraction(long nowTick, double partialTick) {
            return remaining(nowTick, partialTick, lifetimeTicks);
        }

        /**
         * How bright the beam is drawn: full for the first {@link #HOLD_SHARE} of its life, then fading
         * linearly to nothing at expiry. A beam that fades from its first frame reads as a flicker; one
         * that holds and then fades reads as a discharge.
         *
         * @param nowTick the current client tick
         * @param partialTick the fraction of the current tick already elapsed, {@code [0, 1]}
         * @return {@code 1.0} while held, falling to {@code 0.0} at expiry
         */
        public double beamBrightness(long nowTick, double partialTick) {
            return Math.min(1.0, remainingFraction(nowTick, partialTick) / (1.0 - HOLD_SHARE));
        }

        /**
         * How much of the flashes' shorter life is left, for their own fade-out.
         *
         * @param nowTick the current client tick
         * @param partialTick the fraction of the current tick already elapsed, {@code [0, 1]}
         * @return {@code 1.0} at spawn, {@code 0.0} once the flash has gone — which happens while
         *     the beam it belongs to is still visible
         */
        public double flashRemainingFraction(long nowTick, double partialTick) {
            return remaining(nowTick, partialTick, flashLifetimeTicks);
        }

        private double remaining(long nowTick, double partialTick, long lifetime) {
            double elapsed = (nowTick - startTick) + partialTick;
            return Math.max(0.0, Math.min(1.0, 1.0 - elapsed / lifetime));
        }
    }
}
