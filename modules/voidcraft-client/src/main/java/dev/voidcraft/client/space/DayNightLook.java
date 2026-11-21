package dev.voidcraft.client.space;

import dev.voidcraft.model.celestial.BodyPresentation;

/**
 * How a body's day turns to night, worked out from the traits it already has (Issue #40's day and night).
 *
 * <p>A body is lit from its star and turns, so its day side and night side sweep across its face on their own; what
 * data decides is how they meet and what the night keeps:
 * <ul>
 *   <li><b>the night side's light</b> is stated by the body's look (its {@code day_night}), and defaults to a dim
 *       shape against black;</li>
 *   <li><b>the terminator's width</b> follows the atmosphere: air scatters light round the limb, so a thick
 *       atmosphere gives a broad twilight and no air gives a hard line, as on a moon.</li>
 * </ul>
 * Deriving the width from the atmosphere costs no wire byte, and an unstated look gets the right one for what the body
 * is made of.
 *
 * @param nightLight the light the night side keeps, as a fraction of daylight
 * @param terminatorFrom the cosine of the angle to the star at which the day begins to rise from the night
 * @param terminatorTo the cosine at which the day is full
 */
public record DayNightLook(double nightLight, double terminatorFrom, double terminatorTo) {

    /** A hard terminator's edges, for no air. */
    static final double HARD_FROM = -0.04;
    static final double HARD_TO = 0.20;

    /** How far a full atmosphere widens each edge. */
    static final double SOFT_FROM_EXTRA = -0.08;
    static final double SOFT_TO_EXTRA = 0.40;

    /**
     * @param look the body's presentation
     * @return its day and night
     */
    public static DayNightLook of(BodyPresentation look) {
        double air = look.atmosphereDensity() / 255.0 * Math.min(1.0, look.atmosphereThickness() / 12.0);
        return new DayNightLook(look.nightLightFraction(), HARD_FROM + SOFT_FROM_EXTRA * air,
                HARD_TO + SOFT_TO_EXTRA * air);
    }
}
