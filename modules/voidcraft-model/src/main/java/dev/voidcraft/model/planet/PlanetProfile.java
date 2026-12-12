package dev.voidcraft.model.planet;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.space.DimensionKey;
import java.util.Objects;

/**
 * How one real or fictional body's surface world is generated and how heavy it is (ADR-0176).
 *
 * <p>Every Sol body shares Earth's scale: Earth is drawn with a 145 km half-extent for a 6,371 km radius
 * (ADR-0126, ADR-0163), so one block is {@link #EARTH_SCALE_DIVISOR} real metres, horizontally and vertically. A
 * profile may exaggerate height ({@code verticalExaggeration}) but never width, because width fixes where a ship in
 * space lands.
 *
 * @param id the profile's short id, also the terrain-set directory name ("luna", "mars")
 * @param body the celestial body this profile generates
 * @param surface the surface dimension it generates
 * @param realRadiusMetres the body's real mean radius
 * @param verticalExaggeration multiplies real relief; 1.0 is true scale
 * @param gravityFactor surface gravity relative to Earth's (Luna 0.165, Mars 0.379)
 * @param minY the dimension's lowest block
 * @param height the dimension's height in blocks (a multiple of 16)
 * @param longitudeOffsetDegrees the east longitude placed at body +X, chosen to centre landmarks on faces
 * @param reliefLowMetres the lowest real point (below the reference surface, negative)
 * @param reliefHighMetres the highest real point
 * @param atmosphereMetres the binding's atmosphere band thickness in world metres; 0 for an airless body
 * @param surfacePressurePascals the open air's pressure at the datum (Mars about 610 Pa, Luna 0)
 * @param jumpCapBlocks the highest a player may jump here, in blocks
 * @param detailSeed seeds procedural detail, so one body is the same on every server
 * @param drawnRadiusMetres the half-extent the space pack draws the body at, in world metres; 0 means the surface
 *     half-extent itself. A body drawn smaller in space (Luna, ADR-0176 D5a) maps a landing proportionally.
 */
public record PlanetProfile(String id, CelestialKey body, DimensionKey surface, double realRadiusMetres,
        double verticalExaggeration, double gravityFactor, int minY, int height, double longitudeOffsetDegrees,
        double reliefLowMetres, double reliefHighMetres, double atmosphereMetres, double surfacePressurePascals,
        double jumpCapBlocks, long detailSeed, double drawnRadiusMetres) {

    /** Earth's real radius over its drawn half-extent: one block is this many real metres. */
    public static final double EARTH_SCALE_DIVISOR = 6_371_000.0 / 145_000.0;

    /** The least open-air pressure a person can breathe unaided; Earth's sea level is 101,325 Pa. */
    public static final double BREATHABLE_PASCALS = 60_000;

    /** ADR-0163's chart datum: chart height 0 is this world Y. */
    public static final int DATUM_Y = PlanetBinding.SURFACE_DATUM_Y;

    public PlanetProfile {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(surface, "surface");
        if (!id.matches("[a-z0-9_]+")) {
            throw new IllegalArgumentException("profile id must be lower-case letters, digits and underscores");
        }
        if (!(realRadiusMetres > 0) || !(verticalExaggeration > 0) || !(gravityFactor >= 0)
                || !Double.isFinite(realRadiusMetres) || !Double.isFinite(verticalExaggeration)) {
            throw new IllegalArgumentException("radius, exaggeration and gravity must be finite and positive");
        }
        if (height <= 0 || height % 16 != 0 || minY % 16 != 0 || minY < -2032 || minY + height > 2032) {
            throw new IllegalArgumentException("world height must be a positive multiple of 16 within -2032..2032");
        }
        if (!(reliefLowMetres <= 0) || !(reliefHighMetres >= 0) || !(atmosphereMetres >= 0)
                || !(surfacePressurePascals >= 0)
                || !(jumpCapBlocks > 0) || !(drawnRadiusMetres >= 0) || !Double.isFinite(drawnRadiusMetres)) {
            throw new IllegalArgumentException("invalid relief, atmosphere or jump cap");
        }
        if (lowestSurfaceY(reliefLowMetres, verticalExaggeration) - 16 < minY
                || DATUM_Y + reliefHighMetres / EARTH_SCALE_DIVISOR * verticalExaggeration + 64 > minY + height) {
            throw new IllegalArgumentException("the world is not tall enough for this body's relief");
        }
    }

    private static double lowestSurfaceY(double low, double exaggeration) {
        return DATUM_Y + low / EARTH_SCALE_DIVISOR * exaggeration;
    }

    /**
     * @return the binding half-extent R: the real radius at Earth's scale, rounded to whole metres (blocks). The space
     *     pack draws the body at exactly this half-extent, so a ship over a point in space lands on that point.
     */
    public double radiusBlocks() {
        return Math.round(realRadiusMetres / EARTH_SCALE_DIVISOR);
    }

    /** @return the half-extent the body is drawn at in space: the surface half-extent unless the profile says less */
    public double drawnRadius() {
        return drawnRadiusMetres > 0 ? drawnRadiusMetres : radiusBlocks();
    }

    /** @return blocks above the datum for a real height above the body's reference surface */
    public double blocksFor(double realMetres) {
        return realMetres / EARTH_SCALE_DIVISOR * verticalExaggeration;
    }

    /** @return the world Y of a real height */
    public double surfaceY(double realMetres) {
        return DATUM_Y + blocksFor(realMetres);
    }

    /** @return the highest chart height terrain reaches, which the surface flight band must clear */
    public double reliefCeilingBlocks() {
        return blocksFor(reliefHighMetres);
    }

    /** @return whether a person breathes this world's open air without a suit */
    public boolean breathable() {
        return surfacePressurePascals >= BREATHABLE_PASCALS;
    }

    /** @return the world's top, exclusive */
    public int maxY() {
        return minY + height;
    }
}
