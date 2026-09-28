package dev.voidcraft.model.viewscreen;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.Objects;
import java.util.Optional;

/**
 * The bounded server answer for one viewscreen: the ship's main viewer as it stands, and the camera
 * the view is taken from (ADR-0078 D4, superseding ADR-0046 D1's per-panel link).
 *
 * <p>The camera's coordinate is ship-local: a client combines it with the current rendered ship
 * transform at draw time. It is not a world-space target and cannot cause the client to load or track
 * any additional chunk. The component key is for the server's own use and is never synchronised to a
 * client: a screen shows a view, and a view is named by its sector.
 *
 * @param viewer what the ship's viewer shows and what each sector can show
 * @param camera the camera a sector view is taken from, empty for the chase view or when the sector
 *     has no camera at all
 */
public record ViewscreenFeed(ViewerStatus viewer, Optional<Camera> camera) {

    public ViewscreenFeed {
        Objects.requireNonNull(viewer, "viewer");
        Objects.requireNonNull(camera, "camera");
        if (viewer.view() != ViewerView.CHASE && viewer.signal() != ViewscreenSignalState.NO_SIGNAL
                && camera.isEmpty()) {
            throw new IllegalArgumentException("a sector view with a picture needs a camera");
        }
        if (viewer.view() == ViewerView.CHASE && camera.isPresent()) {
            throw new IllegalArgumentException("the chase view is not taken from a hull camera");
        }
    }

    /**
     * The signal the screen publishes.
     *
     * @return the view's signal
     */
    public ViewscreenSignalState signal() {
        return viewer.signal();
    }

    /**
     * A screen whose ship could not be resolved at all.
     *
     * @return a forward view with no signal and no camera anywhere
     */
    public static ViewscreenFeed noSignal() {
        ViewerSectorState[] none = new ViewerSectorState[ViewerSector.values().length];
        java.util.Arrays.fill(none, ViewerSectorState.ABSENT);
        return new ViewscreenFeed(new ViewerStatus(ViewerView.FWD, false, false, ViewerSelection.MIN_ZOOM,
                ViewscreenSignalState.NO_SIGNAL, none), Optional.empty());
    }

    /**
     * The camera a view is taken from.
     *
     * @param componentKey the server's component key; server-side only
     * @param cell the camera's ship-local cell
     * @param facing which way its block was placed: its optical axis
     */
    public record Camera(long componentKey, BlockCell cell, BlockFacing facing) {

        public Camera {
            if (componentKey <= 0L) {
                throw new IllegalArgumentException("camera component key must be positive");
            }
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(facing, "facing");
        }

        /**
         * The sector the camera looks into.
         *
         * @return its sector
         */
        public ViewerSector sector() {
            return ViewerSector.of(facing);
        }
    }
}
