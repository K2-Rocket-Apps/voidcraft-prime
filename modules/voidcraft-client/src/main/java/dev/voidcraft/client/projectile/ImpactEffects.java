package dev.voidcraft.client.projectile;

import dev.voidcraft.model.projectile.ImpactEffectStyle;
import dev.voidcraft.model.projectile.ImpactPresentationKind;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The client's bounded set of live layered impact-effect sequences: Issue #155's flash, spark and
 * debris, expanding explosion, and residue, tied to a committed {@code IMPACT} or {@code MISS}
 * causal event.
 *
 * <p>Pure and engine-agnostic on purpose, exactly like {@code TorpedoTrailEffects} and {@code
 * LaunchFlashEffects}: it names no Minecraft and no rendering type, so the whole cap, coalescing,
 * and staggered-lifetime policy is unit-testable with no game running. A sequence is created only
 * from a server-committed terminal event and is drawn at the committed position; this store decides
 * nothing about whether a round struck a hull or fizzled out, only how to show it once told.
 *
 * <p><b>One round, one sequence, deduplicated.</b> A terminal event is sent once, but a network
 * layer can still redeliver one, exactly the scenario {@code InterceptFlashEffects.flashedRounds}
 * already guards against; this store keeps the same guard, so a duplicate or late delivery for a
 * round that already produced a sequence is dropped rather than drawing a second one.
 *
 * <p><b>Coalescing, not stacking.</b> Issue #155 requires that impacts landing in the same place
 * within a short window produce one intensified sequence rather than a stack: a genuinely new hit
 * — a different round, not a redelivery of the one already deduplicated above — that lands within
 * {@link ImpactEffectStyle#COALESCE_RADIUS_METRES} of a live sequence of the same {@link
 * ImpactPresentationKind}, within {@link ImpactEffectStyle#COALESCE_WINDOW_TICKS} of that
 * sequence's most recent hit, is absorbed into it: the sequence's position moves to the new hit,
 * its scale becomes the stronger of the two, and its intensity level rises — all without resetting
 * its own clock, which is what stops a fast salvo restarting the flash and strobing. The window
 * slides with the latest hit, mirroring {@code ShieldImpactEffects}'s own reasoning for why an
 * anchored window would strobe under sustained fire.
 *
 * <p><b>What bounds the work.</b> The live cap is fixed ({@link ImpactEffectStyle#MAX_ACTIVE_SEQUENCES}),
 * so a salvo past it drops the oldest sequence rather than queueing new ones — "degrade gracefully"
 * as the issue's performance section requires. Pruning is a single full pass, since a coalesced
 * sequence can outlive one created after it (its clock never resets, but a later, un-coalesced
 * sequence still ages independently), so a head-only walk would not be safe here even though
 * insertion order is otherwise oldest-first.
 *
 * <p>Single-threaded by contract: the client tick thread owns an instance.
 */
public final class ImpactEffects {

    private final int maxActiveSequences;
    private final Deque<Sequence> active = new ArrayDeque<>();
    private final Set<Long> firedRounds = new LinkedHashSet<>();

    /**
     * @param maxActiveSequences the most sequences ever held live at once, positive
     */
    public ImpactEffects(int maxActiveSequences) {
        if (maxActiveSequences <= 0) {
            throw new IllegalArgumentException(
                    "maxActiveSequences must be positive, got " + maxActiveSequences);
        }
        this.maxActiveSequences = maxActiveSequences;
    }

    /** A store with the shipped default bound. */
    public ImpactEffects() {
        this(ImpactEffectStyle.MAX_ACTIVE_SEQUENCES);
    }

    /**
     * Records one committed terminal event as a new sequence, or coalesces it into a live one.
     *
     * @param projectileVisualId the round's visual id
     * @param kind which presentation this moment draws
     * @param munitionKindOrdinal the round's munition-kind ordinal, used only to read a warhead
     *     scale from {@link ImpactEffectStyle#warheadScaleForOrdinal}; an unrecognised or unknown
     *     ordinal draws at the smaller, conservative scale rather than being refused
     * @param worldX the committed event position, world x
     * @param worldY the committed event position, world y
     * @param worldZ the committed event position, world z
     * @param nowTick the current client tick
     * @return true when a sequence now exists for this event, either freshly created or absorbed
     *     into a running one; false for a non-finite position or a round this store already showed
     */
    public boolean accept(
            long projectileVisualId,
            ImpactPresentationKind kind,
            int munitionKindOrdinal,
            double worldX,
            double worldY,
            double worldZ,
            long nowTick) {
        Objects.requireNonNull(kind, "kind");
        if (!Double.isFinite(worldX) || !Double.isFinite(worldY) || !Double.isFinite(worldZ)) {
            return false;
        }
        if (!firedRounds.add(projectileVisualId)) {
            return false;
        }
        if (firedRounds.size() > ImpactEffectStyle.MAX_REMEMBERED_ROUNDS) {
            Iterator<Long> oldest = firedRounds.iterator();
            oldest.next();
            oldest.remove();
        }
        prune(nowTick);
        double warheadScale = ImpactEffectStyle.warheadScaleForOrdinal(munitionKindOrdinal);
        Iterator<Sequence> iterator = active.iterator();
        while (iterator.hasNext()) {
            Sequence candidate = iterator.next();
            if (candidate.coalescesWith(kind, worldX, worldY, worldZ, nowTick)) {
                iterator.remove();
                // Re-inserted at the tail: this sequence was just updated, so it is the last to be
                // evicted, the same idiom ProjectileTracks.tracks and TorpedoTrailEffects use.
                active.addLast(candidate.absorbing(worldX, worldY, worldZ, warheadScale, nowTick));
                return true;
            }
        }
        while (active.size() >= maxActiveSequences) {
            active.pollFirst();
        }
        active.addLast(Sequence.fresh(projectileVisualId, kind, worldX, worldY, worldZ, warheadScale, nowTick));
        return true;
    }

    /**
     * Every sequence a renderer should draw this frame, oldest first.
     *
     * @param nowTick the current client tick
     * @return the live sequences
     */
    public List<Sequence> sequences(long nowTick) {
        prune(nowTick);
        return List.copyOf(active);
    }

    /**
     * How many sequences are live right now.
     *
     * @param nowTick the current client tick
     * @return the live count, never above the configured cap
     */
    public int activeCount(long nowTick) {
        prune(nowTick);
        return active.size();
    }

    /** Drops every sequence and every remembered round, for a disconnect or joining a world. */
    public void clear() {
        active.clear();
        firedRounds.clear();
    }

    private void prune(long nowTick) {
        active.removeIf(sequence -> sequence.expired(nowTick));
    }

    /**
     * One live layered impact sequence.
     *
     * @param projectileVisualId the round whose terminal event created this sequence; unchanged by
     *     later coalescing
     * @param kind which presentation this sequence draws
     * @param worldX the sequence's current anchor, world x; moves to the latest coalesced hit
     * @param worldY the sequence's current anchor, world y
     * @param worldZ the sequence's current anchor, world z
     * @param warheadScale the strongest warhead scale among every hit coalesced into this sequence
     * @param intensityLevel how many hits have coalesced into this sequence, at least 1
     * @param startTick the client tick this sequence was created; never changed by coalescing, so
     *     its own clock never resets
     * @param lastHitTick the client tick of the most recent hit coalesced into this sequence; what
     *     the coalesce window slides against
     */
    public record Sequence(
            long projectileVisualId,
            ImpactPresentationKind kind,
            double worldX,
            double worldY,
            double worldZ,
            double warheadScale,
            int intensityLevel,
            long startTick,
            long lastHitTick) {

        public Sequence {
            Objects.requireNonNull(kind, "kind");
            if (!Double.isFinite(warheadScale) || warheadScale <= 0.0) {
                throw new IllegalArgumentException(
                        "warheadScale must be finite and positive, got " + warheadScale);
            }
            if (intensityLevel < 1) {
                throw new IllegalArgumentException("intensityLevel must be at least 1, got " + intensityLevel);
            }
        }

        /**
         * The scale a renderer should draw this sequence's layers at: the warhead scale, boosted by
         * however many hits have coalesced into it.
         *
         * @return the effective scale, always positive
         */
        public double effectiveScale() {
            return warheadScale * ImpactEffectStyle.intensityScale(intensityLevel);
        }

        /**
         * Ticks (plus partial tick) since this sequence started, never negative.
         *
         * @param nowTick the current client tick
         * @param partialTick the fraction of the current tick already elapsed, {@code [0, 1]}
         * @return the elapsed time
         */
        public double elapsedTicks(long nowTick, double partialTick) {
            return Math.max(0.0, (nowTick - startTick) + partialTick);
        }

        /**
         * Whether this sequence has run past every one of its layers and should be dropped.
         *
         * @param nowTick the current client tick
         * @return true once past {@link ImpactEffectStyle#totalLifetimeTicks}
         */
        public boolean expired(long nowTick) {
            return nowTick - startTick >= Math.ceil(ImpactEffectStyle.totalLifetimeTicks(kind));
        }

        private static Sequence fresh(
                long projectileVisualId,
                ImpactPresentationKind kind,
                double worldX,
                double worldY,
                double worldZ,
                double warheadScale,
                long nowTick) {
            return new Sequence(
                    projectileVisualId, kind, worldX, worldY, worldZ, warheadScale, 1, nowTick, nowTick);
        }

        /**
         * Whether a new hit of the given kind, position, and tick coalesces into this sequence
         * rather than starting its own.
         */
        private boolean coalescesWith(
                ImpactPresentationKind otherKind, double x, double y, double z, long nowTick) {
            if (kind != otherKind || expired(nowTick)) {
                return false;
            }
            if (nowTick - lastHitTick > ImpactEffectStyle.COALESCE_WINDOW_TICKS) {
                return false;
            }
            double dx = worldX - x;
            double dy = worldY - y;
            double dz = worldZ - z;
            double radius = ImpactEffectStyle.COALESCE_RADIUS_METRES;
            return dx * dx + dy * dy + dz * dz <= radius * radius;
        }

        /**
         * This sequence with a new hit folded in: the anchor moves to the new hit, the scale
         * becomes the stronger of the two, and the intensity rises — but {@link #startTick} is kept,
         * which is the whole point: it is what stops a fast salvo restarting the sequence's flash.
         */
        private Sequence absorbing(double x, double y, double z, double newWarheadScale, long hitTick) {
            int nextIntensity = Math.min(ImpactEffectStyle.MAX_INTENSITY_LEVEL, intensityLevel + 1);
            double strongerScale = Math.max(warheadScale, newWarheadScale);
            return new Sequence(
                    projectileVisualId, kind, x, y, z, strongerScale, nextIntensity, startTick, hitTick);
        }
    }
}
