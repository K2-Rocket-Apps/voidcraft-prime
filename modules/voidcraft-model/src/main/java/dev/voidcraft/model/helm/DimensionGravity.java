package dev.voidcraft.model.helm;

import dev.voidcraft.model.space.DimensionKey;
import java.util.Objects;

/**
 * The gravity a ship is integrated under, by dimension.
 *
 * <p>Valkyrien Skies reads gravity per dimension from {@code vs_dimension_parameters} data: Minecraft's
 * ten metres a second squared in the overworld, the Nether and the End, and — since Issue #37 gave it
 * that file — none in ADR-0025's {@code voidcraft:space}. The Helm's weight support has to cancel the
 * same gravity the engine applies, so it asks here rather than assuming the overworld's: Issue #37's
 * live run found a hull in space climbing at 9 m/s on a feed-forward that carried a weight that was no
 * longer there.
 */
public final class DimensionGravity {

    /** ADR-0025's one space dimension, where Valkyrien Skies applies no gravity. */
    public static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");

    private DimensionGravity() {
    }

    /**
     * @param dimension a dimension
     * @return its gravity's magnitude, metres per second squared, straight down
     */
    public static double metresPerSecondSquared(DimensionKey dimension) {
        Objects.requireNonNull(dimension, "dimension");
        return SPACE.equals(dimension) ? 0.0 : AssistGains.GRAVITY_METRES_PER_SECOND_SQUARED;
    }
}
