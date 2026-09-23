package dev.voidcraft.domain.viewscreen;

/**
 * Fixed physical tuning for one hull-camera component type.
 *
 * @param powerDrawWatts continuous demand added to the authoritative power solve
 * @param degradedBelowPermille integrity below which a powered camera has degraded presentation
 */
public record HullCameraTuning(int powerDrawWatts, int degradedBelowPermille) {

    public HullCameraTuning {
        if (powerDrawWatts < 0) {
            throw new IllegalArgumentException("camera power draw must not be negative");
        }
        if (degradedBelowPermille < 1 || degradedBelowPermille > 1000) {
            throw new IllegalArgumentException("camera degradation threshold must be in 1..1000");
        }
    }
}
