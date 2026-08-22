package dev.voidcraft.adapter.vs.client.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.ModelPoint;
import org.joml.Matrix4d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WeaponTracerGeometryTest {

    private static final ModelPoint ORIGIN_MODEL = new ModelPoint(0.0, 0.0, 0.0);
    private static final ModelPoint ENDPOINT_MODEL = new ModelPoint(10.0, 0.0, 0.0);

    @Test
    @DisplayName("an identity transform maps model points straight through to world coordinates")
    void identityTransformMapsThrough() {
        WeaponTracerGeometry.Tracer tracer = WeaponTracerGeometry.build(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, 0.1);

        assertEquals(new Vector3d(0.0, 0.0, 0.0), tracer.origin());
        assertEquals(new Vector3d(10.0, 0.0, 0.0), tracer.endpoint());
    }

    @Test
    @DisplayName("the right offset is perpendicular to the beam and exactly the requested half width")
    void rightOffsetIsPerpendicularAndSized() {
        WeaponTracerGeometry.Tracer tracer = WeaponTracerGeometry.build(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, 0.25);

        Vector3d beamDir = new Vector3d(tracer.endpoint()).sub(tracer.origin()).normalize();
        double dot = beamDir.dot(tracer.right());
        assertEquals(0.0, dot, 1.0e-9, "right must be perpendicular to the beam direction");
        assertEquals(0.25, tracer.right().length(), 1.0e-9);
    }

    @Test
    @DisplayName("a beam parallel to world-up still produces a non-degenerate perpendicular")
    void verticalBeamFallsBackToEastCross() {
        ModelPoint straightUp = new ModelPoint(0.0, 10.0, 0.0);

        WeaponTracerGeometry.Tracer tracer = WeaponTracerGeometry.build(
                new Matrix4d(), ORIGIN_MODEL, straightUp, 0.1);

        assertTrue(tracer.right().length() > 0.0, "the perpendicular must not collapse to zero");
        assertEquals(0.1, tracer.right().length(), 1.0e-9);
    }

    @Test
    @DisplayName("a zero-length shot still produces a drawable, non-degenerate ribbon")
    void zeroLengthShotStillProducesARibbon() {
        WeaponTracerGeometry.Tracer tracer = WeaponTracerGeometry.build(
                new Matrix4d(), ORIGIN_MODEL, ORIGIN_MODEL, 0.1);

        assertEquals(tracer.origin(), tracer.endpoint());
        assertEquals(0.1, tracer.right().length(), 1.0e-9);
    }

    @Test
    @DisplayName("the corner accessors offset origin and endpoint by exactly +/- right")
    void cornerAccessorsOffsetByRight() {
        WeaponTracerGeometry.Tracer tracer = WeaponTracerGeometry.build(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, 0.2);

        assertEquals(new Vector3d(tracer.origin()).sub(tracer.right()), tracer.originLeft());
        assertEquals(new Vector3d(tracer.origin()).add(tracer.right()), tracer.originRight());
        assertEquals(new Vector3d(tracer.endpoint()).sub(tracer.right()), tracer.endpointLeft());
        assertEquals(new Vector3d(tracer.endpoint()).add(tracer.right()), tracer.endpointRight());
    }

    @Test
    @DisplayName("a translated and rotated ship transform carries both points and stays welded")
    void translatedAndRotatedTransformCarriesBothPoints() {
        Matrix4d transform = new Matrix4d()
                .translate(1_000_000.0, 64.0, -500_000.0)
                .rotate(new Quaterniond().rotateY(Math.PI / 2.0));

        WeaponTracerGeometry.Tracer tracer = WeaponTracerGeometry.build(
                transform, ORIGIN_MODEL, ENDPOINT_MODEL, 0.1);

        double length = new Vector3d(tracer.endpoint()).sub(tracer.origin()).length();
        assertEquals(10.0, length, 1.0e-9, "rotation and translation must not change the beam length");
    }

    @Test
    @DisplayName("the viewpoint is subtracted from both endpoints")
    void viewpointIsSubtracted() {
        Vector3d viewpoint = new Vector3d(1.0, 2.0, 3.0);

        WeaponTracerGeometry.Tracer tracer = WeaponTracerGeometry.build(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, 0.1, viewpoint);

        assertEquals(new Vector3d(-1.0, -2.0, -3.0), tracer.origin());
        assertEquals(new Vector3d(9.0, -2.0, -3.0), tracer.endpoint());
    }

    @Test
    @DisplayName("a non-positive half width is refused")
    void nonPositiveHalfWidthIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> WeaponTracerGeometry.build(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, 0.0));
        assertThrows(IllegalArgumentException.class, () -> WeaponTracerGeometry.build(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, -1.0));
    }
}
