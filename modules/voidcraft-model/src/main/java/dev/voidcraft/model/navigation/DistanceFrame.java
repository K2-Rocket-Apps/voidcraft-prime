package dev.voidcraft.model.navigation;

/**
 * Which frame a leg's distance is measured in (ADR-0169 D5). Every distance names one.
 *
 * <p><b>Append-only.</b>
 */
public enum DistanceFrame {

    /**
     * Metres flown through {@code voidcraft:space} or a surface world: the system's registry distance divided by its
     * {@code metres_per_world_metre} (ADR-0025 D3). What a ship actually crosses.
     */
    WORLD_METRES,

    /** Celestial registry metres (ADR-0025 D3): the true astronomical distance a warp leg spans. */
    CELESTIAL_METRES
}
