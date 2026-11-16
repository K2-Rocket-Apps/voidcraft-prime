package dev.voidcraft.model.celestial;

import java.util.Objects;

/**
 * How content data says a celestial body looks and turns (ADR-0126 D1). Server-side data: the
 * client never receives this record, only the {@link BodyPresentation} the server derives from it.
 *
 * <p><b>The visual radius.</b> Sol is compressed 100,000:1, so Earth's true world radius is about
 * 64 m and it would be a sub-pixel point from anywhere a player stands. A body may therefore name a
 * <i>visual</i> radius, in the same registry metres as its {@code radius_m}, which the sky uses for
 * its apparent size at <b>every</b> distance. One radius at every distance is what keeps an approach
 * consistent: the body grows by perspective alone and never swaps size at a level-of-detail boundary.
 * It is a presentation radius only. Nothing collides with it, and no surface exists inside it
 * (Issues #39 and #41).
 *
 * @param visualRadiusMetres the radius the sky draws, in registry metres; zero means the true radius
 * @param rotationPeriodTicks one turn about the spin axis, in ticks; zero means the body does not turn
 * @param rotationPhaseTicks where in its turn the body is at tick zero
 * @param axialTiltMilliradians the spin axis's tilt from world up, toward +Z
 * @param category what the surface is drawn as
 * @param atmosphereRgb the atmosphere's colour, {@code 0xRRGGBB}
 * @param atmosphereDensityPermille how opaque the atmosphere's glow is, 0 (none) to 1000
 * @param atmosphereThicknessPermille how far the atmosphere reaches above the surface, in thousandths of
 *     the radius, 0 to 500
 * @param cloudCoverPermille how much of the surface clouds hide, 0 to 1000
 * @param ringInnerPermille the ring's inner edge in thousandths of the radius; zero when there is no ring
 * @param ringOuterPermille the ring's outer edge in thousandths of the radius
 * @param ringRgb the ring's colour, {@code 0xRRGGBB}
 * @param nightLightPermille the light the night side keeps, in thousandths of full daylight, 0 to
 *     {@link #MAX_NIGHT_LIGHT_PERMILLE}: starlight and the glow of nearer bodies the sky does not trace (Issue #40
 *     day and night). The wire carries it in steps of {@link #NIGHT_LIGHT_STEP_PERMILLE}
 */
public record BodyLook(
        long visualRadiusMetres,
        long rotationPeriodTicks,
        long rotationPhaseTicks,
        int axialTiltMilliradians,
        SurfaceCategory category,
        int atmosphereRgb,
        int atmosphereDensityPermille,
        int atmosphereThicknessPermille,
        int cloudCoverPermille,
        int ringInnerPermille,
        int ringOuterPermille,
        int ringRgb,
        int nightLightPermille) {

    /** What the night side keeps when content names nothing: a dim shape against black, never a hole in it. */
    public static final int DEFAULT_NIGHT_LIGHT_PERMILLE = 75;

    /** The brightest night side a look may name. */
    public static final int MAX_NIGHT_LIGHT_PERMILLE = 375;

    /** The wire step of a night side's light: sixteen steps cover the range. */
    public static final int NIGHT_LIGHT_STEP_PERMILLE = 25;

    /** The largest atmosphere, in thousandths of the radius. */
    public static final int MAX_ATMOSPHERE_THICKNESS_PERMILLE = 500;

    /** The farthest a ring may reach, in thousandths of the radius. */
    public static final int MAX_RING_PERMILLE = 5_000;

    /** The longest turn: what the sky's wire can carry, 16,777,215 ticks, about 233 hours. */
    public static final long MAX_ROTATION_PERIOD_TICKS = 0xFFFFFFL;

    /** The tilt limit: a half turn either way. */
    public static final int MAX_TILT_MILLIRADIANS = 3_142;

    /**
     * A look with the default night side.
     *
     * @param visualRadiusMetres the radius the sky draws; zero means the true radius
     * @param rotationPeriodTicks one turn, in ticks; zero means no turn
     * @param rotationPhaseTicks where in its turn the body is at tick zero
     * @param axialTiltMilliradians the spin axis's tilt
     * @param category what the surface is drawn as
     * @param atmosphereRgb the atmosphere's colour
     * @param atmosphereDensityPermille how opaque the atmosphere's glow is
     * @param atmosphereThicknessPermille how far the atmosphere reaches
     * @param cloudCoverPermille how much of the surface clouds hide
     * @param ringInnerPermille the ring's inner edge, or zero
     * @param ringOuterPermille the ring's outer edge
     * @param ringRgb the ring's colour
     */
    public BodyLook(long visualRadiusMetres, long rotationPeriodTicks, long rotationPhaseTicks,
            int axialTiltMilliradians, SurfaceCategory category, int atmosphereRgb, int atmosphereDensityPermille,
            int atmosphereThicknessPermille, int cloudCoverPermille, int ringInnerPermille, int ringOuterPermille,
            int ringRgb) {
        this(visualRadiusMetres, rotationPeriodTicks, rotationPhaseTicks, axialTiltMilliradians, category,
                atmosphereRgb, atmosphereDensityPermille, atmosphereThicknessPermille, cloudCoverPermille,
                ringInnerPermille, ringOuterPermille, ringRgb, DEFAULT_NIGHT_LIGHT_PERMILLE);
    }

    public BodyLook {
        Objects.requireNonNull(category, "category");
        if (visualRadiusMetres < 0 || visualRadiusMetres > CelestialBody.MAX_RADIUS_METRES) {
            throw new IllegalArgumentException("visual radius must be in [0, " + CelestialBody.MAX_RADIUS_METRES
                    + "], got " + visualRadiusMetres);
        }
        if (rotationPeriodTicks < 0 || rotationPeriodTicks > MAX_ROTATION_PERIOD_TICKS
                || rotationPeriodTicks > 0 && rotationPeriodTicks < 4) {
            throw new IllegalArgumentException("rotation period must be 0 or 4 to " + MAX_ROTATION_PERIOD_TICKS
                    + " ticks, got " + rotationPeriodTicks);
        }
        if (rotationPhaseTicks < 0) {
            throw new IllegalArgumentException("rotation phase must not be negative, got " + rotationPhaseTicks);
        }
        if (Math.abs(axialTiltMilliradians) > MAX_TILT_MILLIRADIANS) {
            throw new IllegalArgumentException("axial tilt must be within a half turn, got " + axialTiltMilliradians);
        }
        rgb("atmosphere colour", atmosphereRgb);
        rgb("ring colour", ringRgb);
        range("atmosphere density", atmosphereDensityPermille, 0, 1_000);
        range("atmosphere thickness", atmosphereThicknessPermille, 0, MAX_ATMOSPHERE_THICKNESS_PERMILLE);
        range("cloud cover", cloudCoverPermille, 0, 1_000);
        range("night light", nightLightPermille, 0, MAX_NIGHT_LIGHT_PERMILLE);
        if (ringInnerPermille != 0 || ringOuterPermille != 0) {
            range("ring inner edge", ringInnerPermille, 1_000, MAX_RING_PERMILLE);
            range("ring outer edge", ringOuterPermille, 1_000, MAX_RING_PERMILLE);
            if (ringOuterPermille <= ringInnerPermille) {
                throw new IllegalArgumentException("a ring's outer edge must be beyond its inner edge");
            }
        }
    }

    /**
     * The look a body has when content names none: its true radius, no turn, no atmosphere.
     *
     * @param kind what the body is
     * @return the plain look
     */
    public static BodyLook plain(CelestialKind kind) {
        return new BodyLook(0L, 0L, 0L, 0, SurfaceCategory.defaultFor(kind), 0, 0, 0, 0, 0, 0, 0,
                DEFAULT_NIGHT_LIGHT_PERMILLE);
    }

    /** @return whether the body has a ring */
    public boolean hasRing() {
        return ringOuterPermille > 0;
    }

    /**
     * @param trueRadiusMetres the body's own radius
     * @return the radius the sky draws: the visual radius when one is named, otherwise the true one
     */
    public long drawnRadiusMetres(long trueRadiusMetres) {
        return visualRadiusMetres > 0 ? visualRadiusMetres : trueRadiusMetres;
    }

    /**
     * How far the drawn body reaches, atmosphere and ring included, in registry metres: what must stay
     * clear of every other body and every place content is built.
     *
     * <p>A body is drawn as a cube whose <i>inscribed</i> radius is the drawn radius, and it turns, so its corners
     * sweep a sphere {@code √3} times as far out, and its air's corners {@code √3} times the air's reach. That sphere
     * is the extent; a ring is a flat disc and reaches only its own outer edge. (The first version used the inscribed
     * radius, and a capture at 1.3 R stood inside one of Earth's corners.)
     *
     * @param trueRadiusMetres the body's own radius
     * @return the outer extent
     */
    public long outerExtentMetres(long trueRadiusMetres) {
        long drawn = drawnRadiusMetres(trueRadiusMetres);
        double cube = CORNER * (1_000 + atmosphereThicknessPermille);
        double reach = Math.max(cube, hasRing() ? ringOuterPermille : 0);
        // drawn is at most 2e12 and reach under 5,200: past 2^53, a double can be a metre out, which no clearance
        // notices; ceil keeps it from ever coming out short by more than that.
        return (long) Math.ceil(drawn * reach / 1_000.0);
    }

    /** How far a cube's corner reaches past its inscribed radius. */
    private static final double CORNER = Math.sqrt(3.0);

    private static void rgb(String name, int value) {
        if (value < 0 || value > 0xFFFFFF) {
            throw new IllegalArgumentException(name + " must be 0xRRGGBB, got " + Integer.toHexString(value));
        }
    }

    private static void range(String name, int value, int min, int max) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(name + " must be in [" + min + ", " + max + "], got " + value);
        }
    }
}
