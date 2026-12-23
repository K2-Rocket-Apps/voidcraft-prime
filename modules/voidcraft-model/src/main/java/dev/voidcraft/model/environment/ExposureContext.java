package dev.voidcraft.model.environment;

import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Everything about a sample besides the summed starlight.
 *
 * @param beltNanoGrayPerSecond trapped particles outside the hull, before shields and hull
 * @param flare the flare of the brightest flaring star, warned or erupting
 * @param shadowPermille how much of the starlight a planet blocks
 * @param towardX unit vector from the ship to the brightest star, world axes; zero when there is none
 * @param towardY as {@code towardX}
 * @param towardZ as {@code towardX}
 * @param ambientCelsius the air around the hull on a world; empty in space, where comfort is the base
 */
public record ExposureContext(
        double beltNanoGrayPerSecond,
        Optional<FlareStatus> flare,
        int shadowPermille,
        double towardX,
        double towardY,
        double towardZ,
        OptionalDouble ambientCelsius) {

    /** Open space with nothing special about it. */
    public static final ExposureContext NONE =
            new ExposureContext(0.0, Optional.empty(), 0, 0.0, 0.0, 0.0, OptionalDouble.empty());

    public ExposureContext {
        Objects.requireNonNull(flare, "flare");
        Objects.requireNonNull(ambientCelsius, "ambientCelsius");
        if (!Double.isFinite(beltNanoGrayPerSecond) || beltNanoGrayPerSecond < 0.0) {
            throw new IllegalArgumentException("belt rate must be finite and non-negative");
        }
        if (shadowPermille < 0 || shadowPermille > 1_000) {
            throw new IllegalArgumentException("shadowPermille must be in [0, 1000], got " + shadowPermille);
        }
    }

    /** Whether there is a star to face. */
    public boolean hasDirection() {
        return towardX != 0.0 || towardY != 0.0 || towardZ != 0.0;
    }
}
