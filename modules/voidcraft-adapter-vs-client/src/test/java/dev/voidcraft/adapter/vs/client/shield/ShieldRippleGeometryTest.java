package dev.voidcraft.adapter.vs.client.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.shield.ShieldFeedbackTuning;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldImpactSurface;
import dev.voidcraft.model.shield.ShieldInteriorPolicy;
import dev.voidcraft.model.shield.ShieldOutsidePolicy;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRippleSpec;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import org.joml.Matrix4d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The coordinate-space contract of the exterior renderer, proved against ships that are parked,
 * translated, rotated, and both at once.
 *
 * <p>These are the assertions that would fail if someone sent a direction through the position
 * transform, dropped the ship rotation, or anchored a ripple in world space upstream — the three
 * ways a "hull-hugging" effect silently becomes a decal floating beside a manoeuvring ship.
 */
class ShieldRippleGeometryTest {

    private static final double EPSILON = 1.0e-7;
    private static final ShieldFeedbackTuning TUNING = ShieldFeedbackTuning.defaults();
    private static final int SEGMENTS = 24;

    private static ShieldFieldGeometry box() {
        return new ShieldFieldGeometry(
                new ModelPoint(4096.0, 128.0, -4096.0),
                new ModelVector(12.0, 5.0, 20.0),
                1.0e-6,
                8.0,
                ShieldInteriorPolicy.CLASSIFY_BY_INCOMING,
                ShieldOutsidePolicy.CLASSIFY,
                ShieldRegion.DEFAULT_TIE_ORDER);
    }

    private static ShieldRippleSpec spec(ShieldRegion region) {
        ShieldSurfaceAnchor anchor = ShieldImpactSurface.anchor(
                box(), region, new ModelPoint(4098.0, 129.5, -4080.0), TUNING);
        return new ShieldRippleSpec(
                region, anchor, anchor.rippleRadiusCapMetres() * 0.8, 0.9, false, 0xFF4FC3F7, 400);
    }

    /** A ship translated far from the origin and yawed, the ordinary case in flight. */
    private static Matrix4d movingAndRotated() {
        return new Matrix4d()
                .translation(-18000.5, 92.25, 7300.75)
                .rotate(new Quaterniond().rotateY(Math.toRadians(37.0))
                        .rotateX(Math.toRadians(-11.0))
                        .rotateZ(Math.toRadians(64.0)));
    }

    @Test
    @DisplayName("the band's centre is the ship-local anchor put through the ship transform")
    void centreFollowsTheShipTransform() {
        Matrix4d shipToWorld = movingAndRotated();
        ShieldRippleSpec spec = spec(ShieldRegion.STARBOARD);
        ShieldRippleGeometry.Band band =
                ShieldRippleGeometry.build(shipToWorld, spec, 0.0, SEGMENTS);
        Vector3d expected = shipToWorld.transformPosition(new Vector3d(
                spec.anchor().point().x(), spec.anchor().point().y(), spec.anchor().point().z()));
        assertEquals(expected.x, band.centre().x, EPSILON);
        assertEquals(expected.y, band.centre().y, EPSILON);
        assertEquals(expected.z, band.centre().z, EPSILON);
    }

    @Test
    @DisplayName("the outward normal is rotated but not translated by the ship transform")
    void normalIsADirectionNotAPosition() {
        Matrix4d shipToWorld = movingAndRotated();
        ShieldRippleSpec spec = spec(ShieldRegion.DORSAL);
        ShieldRippleGeometry.Band band =
                ShieldRippleGeometry.build(shipToWorld, spec, 0.0, SEGMENTS);
        Vector3d rotatedOnly = shipToWorld.transformDirection(new Vector3d(
                spec.anchor().outward().x(),
                spec.anchor().outward().y(),
                spec.anchor().outward().z()));
        assertEquals(1.0, band.outward().length(), EPSILON, "the normal stays a unit vector");
        assertEquals(rotatedOnly.x, band.outward().x, EPSILON);
        assertEquals(rotatedOnly.y, band.outward().y, EPSILON);
        assertEquals(rotatedOnly.z, band.outward().z, EPSILON);
        // The decisive check: a huge translation must not move a direction at all.
        Matrix4d translatedFurther = new Matrix4d(shipToWorld).setTranslation(1.0e6, -1.0e6, 5.0e5);
        ShieldRippleGeometry.Band moved =
                ShieldRippleGeometry.build(translatedFurther, spec, 0.0, SEGMENTS);
        assertEquals(band.outward().x, moved.outward().x, EPSILON);
        assertEquals(band.outward().y, moved.outward().y, EPSILON);
        assertEquals(band.outward().z, moved.outward().z, EPSILON);
    }

    @Test
    @DisplayName("every ring point lies in the struck face's plane on a rotated, moving ship")
    void ringStaysFlatOnTheStruckFace() {
        Matrix4d shipToWorld = movingAndRotated();
        for (ShieldRegion region : ShieldRegion.values()) {
            ShieldRippleSpec spec = spec(region);
            ShieldRippleGeometry.Band band =
                    ShieldRippleGeometry.build(shipToWorld, spec, 0.25, SEGMENTS);
            for (int i = 0; i <= band.segments(); i++) {
                Vector3d outer = new Vector3d(band.outerX(i), band.outerY(i), band.outerZ(i))
                        .sub(band.centre());
                Vector3d inner = new Vector3d(band.innerX(i), band.innerY(i), band.innerZ(i))
                        .sub(band.centre());
                assertEquals(0.0, outer.dot(band.outward()), 1.0e-6,
                        region + " outer point " + i + " left the face plane");
                assertEquals(0.0, inner.dot(band.outward()), 1.0e-6,
                        region + " inner point " + i + " left the face plane");
            }
        }
    }

    @Test
    @DisplayName("the ring keeps its exact radius under rotation, and the ring closes")
    void radiusIsPreservedAndTheRingCloses() {
        Matrix4d shipToWorld = movingAndRotated();
        ShieldRippleSpec spec = spec(ShieldRegion.FORWARD);
        ShieldRippleGeometry.Band band =
                ShieldRippleGeometry.build(shipToWorld, spec, 0.0, SEGMENTS);
        for (int i = 0; i <= band.segments(); i++) {
            double radius = new Vector3d(band.outerX(i), band.outerY(i), band.outerZ(i))
                    .sub(band.centre()).length();
            assertEquals(spec.radiusMetres(), radius, 1.0e-7, "outer point " + i);
        }
        assertEquals(band.outerX(0), band.outerX(band.segments()), EPSILON);
        assertEquals(band.outerY(0), band.outerY(band.segments()), EPSILON);
        assertEquals(band.outerZ(0), band.outerZ(band.segments()), EPSILON);
    }

    @Test
    @DisplayName("the surface offset lifts the band along the face normal and nowhere else")
    void offsetLiftsAlongTheNormalOnly() {
        Matrix4d shipToWorld = movingAndRotated();
        ShieldRippleSpec spec = spec(ShieldRegion.AFT);
        ShieldRippleGeometry.Band flush =
                ShieldRippleGeometry.build(shipToWorld, spec, 0.0, SEGMENTS);
        ShieldRippleGeometry.Band lifted =
                ShieldRippleGeometry.build(shipToWorld, spec, 0.5, SEGMENTS);
        Vector3d displacement = new Vector3d(lifted.centre()).sub(flush.centre());
        assertEquals(0.5, displacement.length(), 1.0e-7);
        assertEquals(0.5, displacement.dot(flush.outward()), 1.0e-7);
    }

    @Test
    @DisplayName("a translation alone moves the band rigidly, without deforming it")
    void translationIsRigid() {
        ShieldRippleSpec spec = spec(ShieldRegion.PORT);
        Matrix4d parked = new Matrix4d();
        Matrix4d moved = new Matrix4d().translation(1234.5, -67.25, 8901.0);
        ShieldRippleGeometry.Band before =
                ShieldRippleGeometry.build(parked, spec, 0.1, SEGMENTS);
        ShieldRippleGeometry.Band after =
                ShieldRippleGeometry.build(moved, spec, 0.1, SEGMENTS);
        for (int i = 0; i <= before.segments(); i++) {
            assertEquals(before.outerX(i) + 1234.5, after.outerX(i), 1.0e-6);
            assertEquals(before.outerY(i) - 67.25, after.outerY(i), 1.0e-6);
            assertEquals(before.outerZ(i) + 8901.0, after.outerZ(i), 1.0e-6);
        }
    }

    @Test
    @DisplayName("the band never spans its own face, on any region or transform")
    void bandStaysLocalToItsFace() {
        Matrix4d shipToWorld = movingAndRotated();
        for (ShieldRegion region : ShieldRegion.values()) {
            ShieldRippleSpec spec = spec(region);
            ShieldRippleGeometry.Band band =
                    ShieldRippleGeometry.build(shipToWorld, spec, 0.0, SEGMENTS);
            double smallerHalf =
                    Math.min(spec.anchor().halfExtentU(), spec.anchor().halfExtentV());
            for (int i = 0; i <= band.segments(); i++) {
                double radius = new Vector3d(band.outerX(i), band.outerY(i), band.outerZ(i))
                        .sub(band.centre()).length();
                assertTrue(radius < smallerHalf,
                        region + " ripple radius " + radius + " reached its own face half-extent");
            }
        }
    }

    @Test
    @DisplayName("a viewpoint subtracts in double, so far-from-origin bands survive the float cast")
    void viewpointSubtractionHappensBeforeTheFloatCast() {
        // A ship a million blocks out: float ULP there is about 0.125 m, so a renderer that casts
        // absolute world coordinates to float before subtracting the camera loses the ripple's
        // shape entirely. Building relative to the camera keeps every coordinate small.
        Matrix4d farOut = new Matrix4d()
                .translation(1_048_576.0, 96.0, -1_048_576.0)
                .rotate(new Quaterniond().rotateY(0.9).rotateZ(0.4));
        ShieldRippleSpec spec = spec(ShieldRegion.STARBOARD);
        ShieldRippleGeometry.Band absolute =
                ShieldRippleGeometry.build(farOut, spec, 0.08, SEGMENTS);
        Vector3d viewpoint = new Vector3d(absolute.centre()).add(3.0, 1.0, -2.0);
        ShieldRippleGeometry.Band relative =
                ShieldRippleGeometry.build(farOut, spec, 0.08, SEGMENTS, viewpoint);

        assertEquals(-3.0, relative.centre().x, 1.0e-9);
        assertEquals(-1.0, relative.centre().y, 1.0e-9);
        assertEquals(2.0, relative.centre().z, 1.0e-9);
        assertEquals(absolute.outward().x, relative.outward().x, EPSILON,
                "the normal is a direction and must not move with the viewpoint");

        for (int i = 0; i <= relative.segments(); i++) {
            assertEquals(absolute.outerX(i) - viewpoint.x, relative.outerX(i), 1.0e-6);
            // The whole point: the relative coordinate is small enough that a float round-trip is
            // exact to well under a millimetre, where the absolute one is not.
            double roundTripped = (float) relative.outerX(i);
            assertEquals(relative.outerX(i), roundTripped, 1.0e-4,
                    "camera-relative coordinates must survive the float cast the renderer applies");
        }
    }

    @Test
    @DisplayName("segment counts outside the bounded range are refused")
    void segmentCountIsBounded() {
        Matrix4d shipToWorld = movingAndRotated();
        ShieldRippleSpec spec = spec(ShieldRegion.VENTRAL);
        assertThrows(IllegalArgumentException.class, () -> ShieldRippleGeometry.build(
                shipToWorld, spec, 0.0, ShieldRippleGeometry.MIN_SEGMENTS - 1));
        assertThrows(IllegalArgumentException.class, () -> ShieldRippleGeometry.build(
                shipToWorld, spec, 0.0, ShieldRippleGeometry.MAX_SEGMENTS + 1));
        assertThrows(IllegalArgumentException.class, () -> ShieldRippleGeometry.build(
                shipToWorld, spec, -0.1, SEGMENTS));
    }

    @Test
    @DisplayName("a ripple asked to exceed its face cap is refused when it is built, not clamped")
    void specRefusesARadiusPastTheCap() {
        ShieldSurfaceAnchor anchor =
                ShieldImpactSurface.faceCentre(box(), ShieldRegion.FORWARD, TUNING);
        assertThrows(IllegalArgumentException.class, () -> new ShieldRippleSpec(
                ShieldRegion.FORWARD, anchor, anchor.rippleRadiusCapMetres() * 1.01, 0.5, false,
                0xFFFFFFFF, 0));
    }
}
