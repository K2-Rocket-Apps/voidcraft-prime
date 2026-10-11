package dev.voidcraft.model.content;

import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;

/**
 * The ion current, the first anomaly (ADR-0109 D10): how hard it pushes, where, and which way.
 *
 * <p><b>Strength.</b> 0.3 m/s^2, the approved value, acting on a weightless player and on nothing else. Hull effects
 * are deferred, because hull forces go through the Ship API.
 *
 * <p><b>Field.</b> A sphere about the object's centre whose radius is the object's own (the default pack's is the
 * approved 96 m). A player is in it at <i>exactly</i> its radius and not a metre beyond, and the same test decides
 * discovery and the push, so the two cannot disagree.
 *
 * <p><b>Direction.</b> A pure function of the object's seed, so every server, every restart and every client that
 * could compute it agree: one angle from one hash, as a unit vector in the horizontal plane. It is horizontal on
 * purpose. A player in space has no thrust (ADR-0107), so a vertical term would carry a drifting player into the void
 * below the void line (y = -128 on a 384 m dimension, y = -448 on ADR-0113's 1,024 m one) in tens of seconds,
 * killing them with an effect meant to be weak; a horizontal current keeps them in the build slab.
 * {@code StrictMath} makes the angle's cosine and sine identical on every JVM.
 */
public final class IonCurrent {

    /** The approved strength. */
    public static final double STRENGTH_METRES_PER_SECOND_SQUARED = 0.3;

    /** The strength in the unit the server's tick works in: metres per tick, per tick. */
    public static final double STRENGTH_PER_TICK_SQUARED = STRENGTH_METRES_PER_SECOND_SQUARED / (20.0 * 20.0);

    private static final long DIRECTION_SALT = 0x696F6E2D63757272L;

    private IonCurrent() {
    }

    /**
     * @param seed the anomaly's seed
     * @return a unit vector in the horizontal plane, the same for the same seed on every JVM
     */
    public static WorldVector direction(long seed) {
        double angle = 2.0 * Math.PI * ContentRandom.unit(ContentRandom.mix(seed ^ DIRECTION_SALT));
        return new WorldVector(StrictMath.cos(angle), 0.0, StrictMath.sin(angle));
    }

    /**
     * @param seed the anomaly's seed
     * @return the velocity change per tick, in metres per tick, of a weightless player inside the field
     */
    public static WorldVector accelerationPerTick(long seed) {
        return direction(seed).scaled(STRENGTH_PER_TICK_SQUARED);
    }

    /**
     * @param centre the anomaly's centre
     * @param radiusMetres the field's radius
     * @param point a position
     * @return whether the point is in the field: at most the radius from the centre. A non-finite point is not.
     */
    public static boolean contains(WorldPoint centre, long radiusMetres, WorldPoint point) {
        double distance = centre.distanceTo(point);
        return distance <= radiusMetres;
    }
}
