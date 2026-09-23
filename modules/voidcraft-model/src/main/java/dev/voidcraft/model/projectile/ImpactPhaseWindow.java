package dev.voidcraft.model.projectile;

/**
 * One layer's timing inside a staggered impact-effect sequence: the tick offset, relative to the
 * sequence's own start, at which the layer begins and ends.
 *
 * <p>Issue #155 asks for a "layered sequence with staggered lifetimes" — flash, then sparks and
 * debris, then the expanding explosion, then brief residue — rather than one effect that fades as
 * a whole. Each layer therefore owns its own window, and {@link ImpactEffectStyle} composes four
 * of them per {@link ImpactPresentationKind} rather than a single lifetime shared by everything a
 * sequence draws. Windows may overlap (a spark burst starting before the flash has fully faded is
 * exactly what reads as one continuous reaction rather than four separate slides), and a window
 * whose start equals its end is a layer a presentation skips entirely — that is how {@link
 * ImpactPresentationKind#MISS} omits the spark burst and the explosion ring an {@link
 * ImpactPresentationKind#IMPACT} draws, without a second enum or a null.
 *
 * @param startTicks the tick, relative to the sequence's start, at which this layer begins
 * @param endTicks the tick, relative to the sequence's start, at which this layer ends; equal to
 *     {@code startTicks} for a layer this presentation never draws
 */
public record ImpactPhaseWindow(double startTicks, double endTicks) {

    public ImpactPhaseWindow {
        if (!Double.isFinite(startTicks) || startTicks < 0.0) {
            throw new IllegalArgumentException("startTicks must be finite and non-negative, got " + startTicks);
        }
        if (!Double.isFinite(endTicks) || endTicks < startTicks) {
            throw new IllegalArgumentException(
                    "endTicks must be finite and at least startTicks, got " + endTicks + " < " + startTicks);
        }
    }

    /**
     * Whether this layer is ever drawn at all. A zero-duration window is how a presentation kind
     * omits a layer entirely, rather than by a null or a second enum.
     *
     * @return true when {@link #startTicks()} equals {@link #endTicks()}
     */
    public boolean isEmpty() {
        return endTicks <= startTicks;
    }

    /**
     * Whether this layer is live at the given elapsed time.
     *
     * @param elapsedTicks ticks (plus partial tick) since the sequence started
     * @return true when the layer is non-empty and {@code elapsedTicks} falls in {@code
     *     [startTicks, endTicks)}
     */
    public boolean isActive(double elapsedTicks) {
        return !isEmpty() && elapsedTicks >= startTicks && elapsedTicks < endTicks;
    }

    /**
     * How far through this layer's own window the given elapsed time is, clamped to {@code [0, 1]}.
     *
     * @param elapsedTicks ticks (plus partial tick) since the sequence started
     * @return {@code 0.0} for an empty window or before it starts, {@code 1.0} once it has ended,
     *     and the linear fraction between
     */
    public double progress(double elapsedTicks) {
        if (isEmpty()) {
            return 0.0;
        }
        double fraction = (elapsedTicks - startTicks) / (endTicks - startTicks);
        return Math.max(0.0, Math.min(1.0, fraction));
    }
}
