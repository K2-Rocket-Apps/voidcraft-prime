package dev.voidcraft.client.pointdefense;

import dev.voidcraft.model.pointdefense.InterceptFlashStyle;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The client's bounded set of point-defense kill flashes currently visible.
 *
 * <p>Pure and engine-agnostic, like {@code WeaponTracerEffects}. A flash is created only from a
 * server-committed interception and is drawn at the committed position: this store decides nothing
 * about whether a round was stopped, it only remembers where the server said one was.
 *
 * <p><b>One round, one flash.</b> Issue #156 requires that the interception flash and a hull-impact
 * explosion never both fire for one round. The server commits exactly one terminal moment per round,
 * and the client store that hears it routes an interception here and nothing else, so the two are
 * exclusive by construction. This store adds the defensive half: it remembers which rounds it has
 * already flashed, for longer than a flash lives, and refuses a repeat. A duplicate delivery of the
 * same kill, or a late one, is dropped rather than shown twice.
 *
 * <p><b>What bounds the work.</b> The live cap and the remembered-round window are both fixed, so
 * per-frame and per-event cost never depend on how many rounds are shot down.
 *
 * <p>Single-threaded by contract: the client render thread owns an instance.
 */
public final class InterceptFlashEffects {

    /**
     * How many rounds are remembered as already flashed. Comfortably more than could be shot down
     * within a duplicate's plausible delay, and bounded so a long session does not grow it.
     */
    static final int MAX_REMEMBERED_ROUNDS = 256;

    private final int maxActiveFlashes;
    private final Deque<Flash> active = new ArrayDeque<>();
    private final Set<Long> flashedRounds = new LinkedHashSet<>();

    /**
     * @param maxActiveFlashes the most flashes ever held live at once, positive
     */
    public InterceptFlashEffects(int maxActiveFlashes) {
        if (maxActiveFlashes <= 0) {
            throw new IllegalArgumentException(
                    "maxActiveFlashes must be positive, got " + maxActiveFlashes);
        }
        this.maxActiveFlashes = maxActiveFlashes;
    }

    /** A store with the shipped default bound. */
    public InterceptFlashEffects() {
        this(InterceptFlashStyle.MAX_ACTIVE_FLASHES);
    }

    /**
     * Records one committed interception as a flash.
     *
     * @param projectileVisualId the intercepted round's visual id
     * @param worldX the committed interception position, world x
     * @param worldY the committed interception position, world y
     * @param worldZ the committed interception position, world z
     * @param nowTick the current client tick
     * @return true when a flash was created; false for a non-finite position, or a round that has
     *     already been flashed
     */
    public boolean accept(long projectileVisualId, double worldX, double worldY, double worldZ, long nowTick) {
        if (!Double.isFinite(worldX) || !Double.isFinite(worldY) || !Double.isFinite(worldZ)) {
            return false;
        }
        if (!flashedRounds.add(projectileVisualId)) {
            return false;
        }
        if (flashedRounds.size() > MAX_REMEMBERED_ROUNDS) {
            Iterator<Long> oldest = flashedRounds.iterator();
            oldest.next();
            oldest.remove();
        }
        prune(nowTick);
        while (active.size() >= maxActiveFlashes) {
            active.pollFirst();
        }
        active.addLast(new Flash(projectileVisualId, worldX, worldY, worldZ, nowTick));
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

    /** Drops every flash and forgets every round, for a disconnect or a dimension change. */
    public void clear() {
        active.clear();
        flashedRounds.clear();
    }

    private void prune(long nowTick) {
        active.removeIf(flash -> flash.expired(nowTick));
    }

    /**
     * One live kill flash.
     *
     * @param projectileVisualId the intercepted round's visual id
     * @param worldX the committed interception position, world x
     * @param worldY the committed interception position, world y
     * @param worldZ the committed interception position, world z
     * @param startTick the client tick this flash was accepted
     */
    public record Flash(long projectileVisualId, double worldX, double worldY, double worldZ, long startTick) {

        private boolean expired(long nowTick) {
            return nowTick - startTick >= InterceptFlashStyle.LIFETIME_TICKS;
        }

        /**
         * How much of the flash's life is left, for fade-out.
         *
         * @param nowTick the current client tick
         * @param partialTick the fraction of the current tick already elapsed, {@code [0, 1]}
         * @return {@code 1.0} at the kill, {@code 0.0} once expired
         */
        public double remainingFraction(long nowTick, double partialTick) {
            double elapsed = (nowTick - startTick) + partialTick;
            return Math.max(0.0, Math.min(1.0, 1.0 - elapsed / InterceptFlashStyle.LIFETIME_TICKS));
        }
    }
}
