package dev.voidcraft.model.celestial;

import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * What a client is told about one celestial object: a direction, an apparent size, and a level of
 * detail (ADR-0025 D6).
 *
 * <p><b>It deliberately carries no celestial coordinate.</b> A client that knew registry positions
 * could compute a destination and a heading for a place the server has not admitted it to, and
 * ADR-0025 D8 keeps destination choice server-side. A direction and an angular radius are enough
 * to draw the sky and not enough to navigate by fiat.
 *
 * <p><b>It is also how large coordinates stop being a rendering problem.</b> A body 1e13&nbsp;m
 * away has no representable float position; a unit direction and an angle do, at every distance.
 * The client draws it on a shell of its own choosing, so no vertex is ever emitted at a magnitude
 * a {@code float} cannot hold. {@link #distanceWorldMetres} is carried for instruments and for
 * sorting, not as a vertex coordinate.
 *
 * @param key which object this is
 * @param kind what it is, so the client can pick an appearance without a second lookup
 * @param direction a unit vector in world axes from the observer towards the object
 * @param angularRadiusRadians the object's apparent radius; positive
 * @param distanceWorldMetres the projected distance in world metres; positive
 * @param lod how much of it to draw
 */
public record CelestialProjection(
        CelestialKey key,
        CelestialKind kind,
        WorldVector direction,
        double angularRadiusRadians,
        double distanceWorldMetres,
        SpaceLod lod) {

    /** How far a unit direction may drift from unit length before it is refused. */
    public static final double UNIT_TOLERANCE = 1.0e-9;

    public CelestialProjection {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(lod, "lod");
        double length = direction.length();
        if (Math.abs(length - 1.0) > UNIT_TOLERANCE) {
            throw new IllegalArgumentException(
                    "direction must be a unit vector, got length " + length);
        }
        if (!Double.isFinite(angularRadiusRadians) || angularRadiusRadians <= 0) {
            throw new IllegalArgumentException(
                    "angularRadiusRadians must be positive and finite, got "
                            + angularRadiusRadians);
        }
        if (!Double.isFinite(distanceWorldMetres) || distanceWorldMetres <= 0) {
            throw new IllegalArgumentException(
                    "distanceWorldMetres must be positive and finite, got " + distanceWorldMetres);
        }
    }
}
