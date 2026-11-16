package dev.voidcraft.model.celestial;

import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;

/**
 * How a client draws one celestial body: its surface, its atmosphere, its ring, how it is turned
 * and which way its star lies (ADR-0126 D2). Sent beside a {@link CelestialProjection}.
 *
 * <p><b>Nothing here is a position.</b> Like the projection it rides on, it carries directions,
 * an angle, a rate and small looks, never a coordinate or a distance:
 * <ul>
 *   <li>{@code spinAxis} is a body's own axis in world axes, the same for every observer;
 *   <li>{@code sunward} is the direction from the body to its star. With the observer's own
 *       directions to both, it closes a triangle whose scale is already set by the apparent size,
 *       which ADR-0025 accepted as a range cue by nature; it adds a shape, not a range;
 *   <li>{@code depthRank} orders the presented bodies of one sky from farthest (0) to nearest. An
 *       order is coarser than the apparent size that already ranks most bodies.
 * </ul>
 *
 * <p>The looks are bytes so the wire stays small: each scale is stated beside its field.
 *
 * @param category what the surface is drawn as
 * @param spinAxis the body's spin axis, a unit vector in world axes, tilted from up toward +Z or -Z only
 * @param spinAngleRadians how far the body has turned about its axis at game tick zero, in [0, 2π); at game tick
 *     {@code t} it has turned {@code spinAngleRadians + spinRadiansPerTick * t}, so a client turns it by its own synced
 *     game time and never by when a sky happened to arrive
 * @param spinRadiansPerTick how fast it turns, never negative (a retrograde body is tilted past a quarter turn);
 *     the client turns the body by this for every game tick
 * @param sunward the unit direction from the body to its star; empty for a star, or a body with none
 * @param depthRank 0 for the farthest presented body of the sky, rising toward the observer
 * @param atmosphereRgb the atmosphere's colour, {@code 0xRRGGBB}
 * @param atmosphereDensity the atmosphere's opacity, 0 (none) to 255
 * @param atmosphereThickness its reach above the surface: {@code radius * value / 510}, so 255 is half a radius
 * @param cloudCover how much cloud covers the surface, 0 to 255
 * @param ringInner the ring's inner edge: {@code radius * value / 50}; zero when there is no ring
 * @param ringOuter the ring's outer edge, on the same scale
 * @param ringRgb the ring's colour, {@code 0xRRGGBB}
 * @param nightLight the light the night side keeps, in {@link BodyLook#NIGHT_LIGHT_STEP_PERMILLE}ths of daylight,
 *     0 to {@link #MAX_NIGHT_LIGHT}; the wire carries it in four bits beside the surface (Issue #40)
 */
public record BodyPresentation(
        SurfaceCategory category,
        WorldVector spinAxis,
        double spinAngleRadians,
        double spinRadiansPerTick,
        Optional<WorldVector> sunward,
        int depthRank,
        int atmosphereRgb,
        int atmosphereDensity,
        int atmosphereThickness,
        int cloudCover,
        int ringInner,
        int ringOuter,
        int ringRgb,
        int nightLight) {

    /** The brightest night side the wire can carry, in steps. */
    public static final int MAX_NIGHT_LIGHT = 15;

    /** The night side a presentation has when none is stated: {@link BodyLook#DEFAULT_NIGHT_LIGHT_PERMILLE}. */
    public static final int DEFAULT_NIGHT_LIGHT =
            BodyLook.DEFAULT_NIGHT_LIGHT_PERMILLE / BodyLook.NIGHT_LIGHT_STEP_PERMILLE;

    /**
     * A presentation with the default night side.
     *
     * @param category what the surface is drawn as
     * @param spinAxis the spin axis
     * @param spinAngleRadians the angle at game tick zero
     * @param spinRadiansPerTick the rate
     * @param sunward the direction to the star, if any
     * @param depthRank the order by distance
     * @param atmosphereRgb the atmosphere's colour
     * @param atmosphereDensity the atmosphere's opacity
     * @param atmosphereThickness the atmosphere's reach
     * @param cloudCover the cloud cover
     * @param ringInner the ring's inner edge
     * @param ringOuter the ring's outer edge
     * @param ringRgb the ring's colour
     */
    public BodyPresentation(SurfaceCategory category, WorldVector spinAxis, double spinAngleRadians,
            double spinRadiansPerTick, Optional<WorldVector> sunward, int depthRank, int atmosphereRgb,
            int atmosphereDensity, int atmosphereThickness, int cloudCover, int ringInner, int ringOuter,
            int ringRgb) {
        this(category, spinAxis, spinAngleRadians, spinRadiansPerTick, sunward, depthRank, atmosphereRgb,
                atmosphereDensity, atmosphereThickness, cloudCover, ringInner, ringOuter, ringRgb,
                DEFAULT_NIGHT_LIGHT);
    }

    /** How far a unit vector may drift from unit length before it is refused. */
    public static final double UNIT_TOLERANCE = 1.0e-5;

    /**
     * The most bodies one sky presents. Sol has five; more are drawn as plain discs, largest kept, so the sky's worst
     * case stays inside ADR-0003's mean budget ({@code SkyProjectionCodec#MAX_PRESENTATIONS_BYTES}).
     */
    public static final int MAX_PER_SKY = 7;

    /** The fastest turn accepted: a quarter turn a tick is already a blur. */
    public static final double MAX_SPIN_RADIANS_PER_TICK = Math.PI / 2.0;

    public BodyPresentation {
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(spinAxis, "spinAxis");
        Objects.requireNonNull(sunward, "sunward");
        unit("spin axis", spinAxis);
        if (Math.abs(spinAxis.x()) > UNIT_TOLERANCE) {
            throw new IllegalArgumentException("a spin axis tilts from up toward +Z or -Z only, got x " + spinAxis.x());
        }
        sunward.ifPresent(direction -> unit("sunward", direction));
        if (!Double.isFinite(spinAngleRadians) || spinAngleRadians < 0.0 || spinAngleRadians >= 2.0 * Math.PI + 1e-6) {
            throw new IllegalArgumentException("spin angle must be in [0, 2π), got " + spinAngleRadians);
        }
        if (!Double.isFinite(spinRadiansPerTick) || spinRadiansPerTick < 0.0
                || spinRadiansPerTick > MAX_SPIN_RADIANS_PER_TICK) {
            throw new IllegalArgumentException("spin rate is out of range: " + spinRadiansPerTick);
        }
        unsignedByte("depth rank", depthRank);
        rgb("atmosphere colour", atmosphereRgb);
        rgb("ring colour", ringRgb);
        unsignedByte("atmosphere density", atmosphereDensity);
        unsignedByte("atmosphere thickness", atmosphereThickness);
        unsignedByte("cloud cover", cloudCover);
        unsignedByte("ring inner edge", ringInner);
        unsignedByte("ring outer edge", ringOuter);
        if (nightLight < 0 || nightLight > MAX_NIGHT_LIGHT) {
            throw new IllegalArgumentException(
                    "night light must be in [0, " + MAX_NIGHT_LIGHT + "], got " + nightLight);
        }
        if ((ringInner == 0) != (ringOuter == 0) || ringOuter != 0 && ringOuter <= ringInner) {
            throw new IllegalArgumentException("a ring needs an inner edge inside a larger outer edge");
        }
    }

    /**
     * The presentation a server builds from content data.
     *
     * @param look the body's content look
     * @param spinAxis the spin axis in world axes
     * @param spinAngleRadians the angle at game tick zero
     * @param spinRadiansPerTick the rate
     * @param sunward the direction to the body's star, if it has one
     * @param depthRank the body's order by distance in this sky
     * @return the presentation
     */
    public static BodyPresentation of(BodyLook look, WorldVector spinAxis, double spinAngleRadians,
            double spinRadiansPerTick, Optional<WorldVector> sunward, int depthRank) {
        Objects.requireNonNull(look, "look");
        return new BodyPresentation(look.category(), spinAxis, spinAngleRadians, spinRadiansPerTick, sunward,
                Math.min(255, Math.max(0, depthRank)), look.atmosphereRgb(),
                (int) Math.round(look.atmosphereDensityPermille() * 255.0 / 1_000.0),
                (int) Math.round(look.atmosphereThicknessPermille() * 510.0 / 1_000.0),
                (int) Math.round(look.cloudCoverPermille() * 255.0 / 1_000.0),
                look.hasRing() ? ringInner(look) : 0,
                look.hasRing() ? Math.max(ringInner(look) + 1, Math.min(255, look.ringOuterPermille() / 20)) : 0,
                look.ringRgb(), Math.min(MAX_NIGHT_LIGHT, (int) Math.round(
                        look.nightLightPermille() / (double) BodyLook.NIGHT_LIGHT_STEP_PERMILLE)));
    }

    /** A ring's inner edge in the wire's steps (a fiftieth of the radius), leaving room for an outer edge beyond it. */
    private static int ringInner(BodyLook look) {
        return Math.max(1, Math.min(254, look.ringInnerPermille() / 20));
    }

    /**
     * @param rank a new depth rank
     * @return this presentation at that rank
     */
    public BodyPresentation withDepthRank(int rank) {
        return new BodyPresentation(category, spinAxis, spinAngleRadians, spinRadiansPerTick, sunward,
                Math.min(255, Math.max(0, rank)), atmosphereRgb, atmosphereDensity, atmosphereThickness, cloudCover,
                ringInner, ringOuter, ringRgb, nightLight);
    }

    /** @return the light the night side keeps, as a fraction of daylight */
    public double nightLightFraction() {
        return nightLight * BodyLook.NIGHT_LIGHT_STEP_PERMILLE / 1_000.0;
    }

    /** @return the atmosphere's reach above the surface as a fraction of the radius */
    public double atmosphereFraction() {
        return atmosphereThickness / 510.0;
    }

    /** @return whether a ring is drawn */
    public boolean hasRing() {
        return ringOuter > 0;
    }

    private static void unit(String name, WorldVector vector) {
        if (Math.abs(vector.length() - 1.0) > UNIT_TOLERANCE) {
            throw new IllegalArgumentException(name + " must be a unit vector, got length " + vector.length());
        }
    }

    private static void rgb(String name, int value) {
        if (value < 0 || value > 0xFFFFFF) {
            throw new IllegalArgumentException(name + " must be 0xRRGGBB");
        }
    }

    private static void unsignedByte(String name, int value) {
        if (value < 0 || value > 255) {
            throw new IllegalArgumentException(name + " must be in [0, 255], got " + value);
        }
    }
}
