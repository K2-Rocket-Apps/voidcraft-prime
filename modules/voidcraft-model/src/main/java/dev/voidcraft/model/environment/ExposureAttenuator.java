package dev.voidcraft.model.environment;

/**
 * Something between the stars and a ship: a shelter field today, a planet's shadow or a station's
 * screen later. It reduces what reaches the ship and records why; it never changes the star.
 */
@FunctionalInterface
public interface ExposureAttenuator {

    /** Nothing in the way. */
    ExposureAttenuator NONE = (exposure, x, y, z, celestialTick) -> exposure;

    /**
     * The exposure after screening.
     *
     * @param exposure what the stars deliver to this point
     * @param x world metres
     * @param y world metres
     * @param z world metres
     * @param celestialTick the sky's clock, for moving screens
     * @return the same instance when nothing screens this point
     */
    StellarExposure attenuate(StellarExposure exposure, double x, double y, double z, long celestialTick);

    /**
     * This screen, then another.
     *
     * @param next the second screen
     * @return the composition
     */
    default ExposureAttenuator andThen(ExposureAttenuator next) {
        return (exposure, x, y, z, tick) ->
                next.attenuate(attenuate(exposure, x, y, z, tick), x, y, z, tick);
    }
}
