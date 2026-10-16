package dev.voidcraft.model.celestial;

import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;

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
 * a {@code float} cannot hold.
 *
 * <p><b>There is deliberately no distance field</b>, and an earlier revision had one. A review
 * pointed out that a client knows its own position, so {@code observer + direction * distance} is
 * the body's exact world coordinate — the projection would have been a complete position list in
 * polar form, and the paragraph above would have been false. A later navigation issue that wants
 * to show a range reading should disclose it deliberately and under its own authority check, not
 * as a side effect of drawing the sky.
 *
 * @param key which object this is
 * @param kind what it is, so the client can pick an appearance without a second lookup
 * @param direction a unit vector in world axes from the observer towards the object
 * @param angularRadiusRadians the object's apparent radius; positive
 * @param lod how much of it to draw
 * @param appearance which look to draw it with; chosen by content data, never by the client
 * @param presentation how a star, planet or moon is drawn and turned (ADR-0126 D2); empty for everything
 *     else, and for a body too small to show any of it
 */
public record CelestialProjection(
        CelestialKey key,
        CelestialKind kind,
        WorldVector direction,
        double angularRadiusRadians,
        SpaceLod lod,
        SkyAppearance appearance,
        Optional<BodyPresentation> presentation) {

    /** How far a unit direction may drift from unit length before it is refused. */
    public static final double UNIT_TOLERANCE = 1.0e-9;

    /**
     * A projection with the default appearance, for callers that predate appearance.
     *
     * @param key which object this is
     * @param kind what it is
     * @param direction a unit vector in world axes from the observer towards the object
     * @param angularRadiusRadians the object's apparent radius; positive
     * @param lod how much of it to draw
     */
    public CelestialProjection(
            CelestialKey key,
            CelestialKind kind,
            WorldVector direction,
            double angularRadiusRadians,
            SpaceLod lod) {
        this(key, kind, direction, angularRadiusRadians, lod, SkyAppearance.DEFAULT, Optional.empty());
    }

    /**
     * A projection with no presentation, for everything but stars, planets and moons.
     *
     * @param key which object this is
     * @param kind what it is
     * @param direction a unit vector in world axes from the observer towards the object
     * @param angularRadiusRadians the object's apparent radius; positive
     * @param lod how much of it to draw
     * @param appearance which look to draw it with
     */
    public CelestialProjection(
            CelestialKey key,
            CelestialKind kind,
            WorldVector direction,
            double angularRadiusRadians,
            SpaceLod lod,
            SkyAppearance appearance) {
        this(key, kind, direction, angularRadiusRadians, lod, appearance, Optional.empty());
    }

    public CelestialProjection {
        Objects.requireNonNull(presentation, "presentation");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(lod, "lod");
        Objects.requireNonNull(appearance, "appearance");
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
    }

    /**
     * @param newPresentation how the body is drawn
     * @return this projection with that presentation
     */
    public CelestialProjection withPresentation(Optional<BodyPresentation> newPresentation) {
        return new CelestialProjection(key, kind, direction, angularRadiusRadians, lod, appearance, newPresentation);
    }
}
