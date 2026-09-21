package dev.voidcraft.client.projectile;

import dev.voidcraft.model.projectile.LaunchFlashStyle;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * The client's bounded set of guided-round launch flashes currently visible.
 *
 * <p>Pure and engine-agnostic, like {@code WeaponTracerEffects}. A flash is created only from a
 * server-committed launch and is drawn at the committed position: this store decides nothing about
 * whether a round launched, it only remembers where the server said one did.
 *
 * <p>Unlike {@code InterceptFlashEffects}, a launch is never deduplicated by round id: a server mints
 * a fresh visual id for every launch, so two launches can never legitimately name the same round, and
 * — mirroring {@code WeaponTracerEffects}'s own reasoning for not coalescing tracers — a duplicate
 * delivery of the same launch is not a scenario this store needs to defend against the way {@code
 * InterceptFlashEffects} defends against a race between two different terminal-event code paths.
 *
 * <p><b>What bounds the work.</b> The live cap is fixed, so per-frame and per-event cost never depend
 * on how many rounds are launched.
 *
 * <p>Single-threaded by contract: the client render thread owns an instance.
 */
public final class LaunchFlashEffects {

    private final int maxActiveFlashes;
    private final Deque<Flash> active = new ArrayDeque<>();

    /**
     * @param maxActiveFlashes the most flashes ever held live at once, positive
     */
    public LaunchFlashEffects(int maxActiveFlashes) {
        if (maxActiveFlashes <= 0) {
            throw new IllegalArgumentException(
                    "maxActiveFlashes must be positive, got " + maxActiveFlashes);
        }
        this.maxActiveFlashes = maxActiveFlashes;
    }

    /** A store with the shipped default bound. */
    public LaunchFlashEffects() {
        this(LaunchFlashStyle.MAX_ACTIVE_FLASHES);
    }

    /**
     * Records one committed launch as a flash.
     *
     * @param projectileVisualId the launched round's visual id
     * @param munitionKindOrdinal the round's munition-kind ordinal, carried on the flash so a
     *     renderer can colour it without a second lookup
     * @param worldX the committed launch position, world x
     * @param worldY the committed launch position, world y
     * @param worldZ the committed launch position, world z
     * @param nowTick the current client tick
     * @return true when a flash was created; false for a non-finite position
     */
    public boolean accept(
            long projectileVisualId, int munitionKindOrdinal, double worldX, double worldY,
            double worldZ, long nowTick) {
        if (!Double.isFinite(worldX) || !Double.isFinite(worldY) || !Double.isFinite(worldZ)) {
            return false;
        }
        prune(nowTick);
        while (active.size() >= maxActiveFlashes) {
            active.pollFirst();
        }
        active.addLast(new Flash(projectileVisualId, munitionKindOrdinal, worldX, worldY, worldZ, nowTick));
        return true;
    }

    /**
     * Every flash a renderer should draw this frame.
     *
     * @param nowTick the current client tick
     * @return the live flashes, oldest first
     */
    public List<Flash> flashes(long nowTick) {
        prune(nowTick);
        return List.copyOf(active);
    }

    /**
     * How many flashes are live right now.
     *
     * @param nowTick the current client tick
     * @return the live count, never above the configured cap
     */
    public int activeCount(long nowTick) {
        prune(nowTick);
        return active.size();
    }

    /** Drops every flash, for a disconnect or a dimension change. */
    public void clear() {
        active.clear();
    }

    private void prune(long nowTick) {
        active.removeIf(flash -> flash.expired(nowTick));
    }

    /**
     * One live launch flash.
     *
     * @param projectileVisualId the launched round's visual id
     * @param munitionKindOrdinal the round's munition-kind ordinal
     * @param worldX the committed launch position, world x
     * @param worldY the committed launch position, world y
     * @param worldZ the committed launch position, world z
     * @param startTick the client tick this flash was accepted
     */
    public record Flash(
            long projectileVisualId, int munitionKindOrdinal, double worldX, double worldY,
            double worldZ, long startTick) {

        private boolean expired(long nowTick) {
            return nowTick - startTick >= LaunchFlashStyle.LIFETIME_TICKS;
        }

        /**
         * How much of the flash's life is left, for fade-out.
         *
         * @param nowTick the current client tick
         * @param partialTick the fraction of the current tick already elapsed, {@code [0, 1]}
         * @return {@code 1.0} at the launch, {@code 0.0} once expired
         */
        public double remainingFraction(long nowTick, double partialTick) {
            double elapsed = (nowTick - startTick) + partialTick;
            return Math.max(0.0, Math.min(1.0, 1.0 - elapsed / LaunchFlashStyle.LIFETIME_TICKS));
        }
    }
}
