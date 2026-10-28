package dev.voidcraft.model.helm;

import dev.voidcraft.model.space.DimensionKey;
import java.util.Objects;

/**
 * Which way the Helm flies a ship: in a dimension with gravity or in one without. It is never chosen by
 * the pilot; it follows from where the ship is ({@link DimensionGravity}).
 *
 * <p>In {@link #ATMOSPHERE} the hover assist carries her weight, holds her altitude and lets her coast
 * horizontally, as she would under any drag-free sky. In {@link #SPACE} there is no weight to carry and
 * nothing that would ever slow her, so the same assist holds her still: the climb hold pushes up or down
 * on whatever thrusters point that way, and with no translation key held her speed across the world is
 * damped to rest too. A climb in space stops where the pilot lets go, exactly as it does in the overworld.
 */
public enum FlightEnvironment {
    /** Under gravity: weight support, altitude hold, horizontal coasting. */
    ATMOSPHERE,
    /** Weightless: no weight support, and with no key held the hold keeps her at rest. */
    SPACE;

    /**
     * @param dimension a dimension
     * @return how the Helm flies a ship there
     */
    public static FlightEnvironment of(DimensionKey dimension) {
        Objects.requireNonNull(dimension, "dimension");
        return DimensionGravity.metresPerSecondSquared(dimension) == 0.0 ? SPACE : ATMOSPHERE;
    }
}
