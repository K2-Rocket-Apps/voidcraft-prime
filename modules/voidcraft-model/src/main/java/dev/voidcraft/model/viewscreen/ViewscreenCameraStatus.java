package dev.voidcraft.model.viewscreen;

import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;
import java.util.Optional;

/**
 * The bounded server answer for one viewscreen's selected hull camera.
 *
 * <p>The coordinate is ship-local: a client combines it with the current rendered ship transform
 * at draw time. It is not a world-space target and cannot cause the client to load or track any
 * additional chunk.
 *
 * @param signal server-authoritative presentation state
 * @param camera selected component identity and local cell, empty when no link remains
 */
public record ViewscreenCameraStatus(
        ViewscreenSignalState signal, Optional<Camera> camera) {

    public ViewscreenCameraStatus {
        Objects.requireNonNull(signal, "signal");
        Objects.requireNonNull(camera, "camera");
        if (signal != ViewscreenSignalState.NO_SIGNAL && camera.isEmpty()) {
            throw new IllegalArgumentException("a non-empty signal state needs a linked camera");
        }
    }

    /** A stable selected component and its ship-local cell. */
    public record Camera(long componentKey, BlockCell cell) {

        public Camera {
            if (componentKey <= 0L) {
                throw new IllegalArgumentException("camera component key must be positive");
            }
            Objects.requireNonNull(cell, "cell");
        }
    }

    /** A screen with no usable linked camera. */
    public static ViewscreenCameraStatus noSignal() {
        return new ViewscreenCameraStatus(ViewscreenSignalState.NO_SIGNAL, Optional.empty());
    }
}
