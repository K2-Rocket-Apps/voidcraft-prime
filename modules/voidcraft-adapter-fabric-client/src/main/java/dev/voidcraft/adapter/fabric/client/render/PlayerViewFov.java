package dev.voidcraft.adapter.fabric.client.render;

import dev.voidcraft.client.hud.ViewZoom;

/**
 * The field of view the player's own world render actually used this frame, and the magnification a
 * Tactical view applies to it.
 *
 * <p>{@code GameRenderer.getFov} is where the world's field of view is decided — the player's setting,
 * the eased field-of-view modifier, the underwater narrowing — and a client mixin reads its answer here
 * as it is returned, after applying {@link #zoom}. The conformal overlay then projects with exactly the
 * number the world was projected with, rather than rebuilding it from settings a frame late; and a zoom
 * narrows the world and the marks together, so a marker cannot drift off its target at any
 * magnification.
 *
 * <p>Render thread only. The zoom is set only while the Tactical console's View mode is showing and is
 * put back to 1x when it closes; the first-person hand's own field of view is never zoomed.
 */
public final class PlayerViewFov {

    private static int zoom = ViewZoom.minimum();
    private static double lastWorldFovDegrees = Double.NaN;

    private PlayerViewFov() {
    }

    /**
     * Applies the magnification to a world field of view and remembers the result.
     *
     * @param worldFovDegrees what {@code getFov} decided
     * @return the field of view to render with
     */
    public static double apply(double worldFovDegrees) {
        double rendered = worldFovDegrees;
        if (zoom > 1 && worldFovDegrees > 0.0 && worldFovDegrees < 180.0) {
            rendered = ViewZoom.fovDegrees(worldFovDegrees, zoom);
        }
        lastWorldFovDegrees = rendered;
        return rendered;
    }

    /** @return the field of view the last world render used, or NaN before the first */
    public static double lastWorldFovDegrees() {
        return lastWorldFovDegrees;
    }

    /** @return the magnification applied to the player's view */
    public static int zoom() {
        return zoom;
    }

    /**
     * Sets the magnification applied to the player's view.
     *
     * @param magnification one of {@link ViewZoom}'s levels; 1 for none
     */
    public static void zoom(int magnification) {
        zoom = Math.max(ViewZoom.minimum(), Math.min(ViewZoom.maximum(), magnification));
    }
}
