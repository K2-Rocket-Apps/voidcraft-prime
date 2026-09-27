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
import dev.voidcraft.model.shield.ShieldRippleLayers;
import dev.voidcraft.model.shield.ShieldRippleSpec;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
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
 * ways a "hull-hugging" effect silently becomes a decal floating beside a manoeuvring ship. Issue
 * #150 adds the bow along the face normal, the core and glow squares, and the field coordinates a
 * lattice texture is sampled with, and every one of those is held to the same three transforms.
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

    private static ShieldSurfaceAnchor anchor(ShieldRegion region) {
        return ShieldImpactSurface.anchor(
                box(), region, new ModelPoint(4098.0, 129.5, -4080.0), TUNING);
    }

    private static ShieldRippleSpec spec(ShieldRegion region) {
        return spec(region, 0.8);
    }

    private static ShieldRippleSpec spec(ShieldRegion region, double radiusFraction) {
        ShieldSurfaceAnchor anchor = anchor(region);
        double cap = anchor.rippleRadiusCapMetres();
        return new ShieldRippleSpec(
                region, anchor, cap * radiusFraction, 0.9, false, 0xFF4FC3F7, 400,
                new ShieldRippleLayers(cap * 0.25, 0.7, 0xFFFFFFFF, cap * 0.8, 0.3, 0xFF4FC3F7));
    }

    /** A ship translated far from the origin and yawed, the ordinary case in flight. */
    private static Matrix4d movingAndRotated() {
        return new Matrix4d()
                .translation(-18000.5, 92.25, 7300.75)
                .rotate(new Quaterniond().rotateY(Math.toRadians(37.0))
                        .rotateX(Math.toRadians(-11.0))
                        .rotateZ(Math.toRadians(64.0)));
    }

    private static List<Matrix4d> everyTransform() {
        return List.of(
                new Matrix4d(),
                new Matrix4d().translation(1234.5, -67.25, 8901.0),
                new Matrix4d().rotate(new Quaterniond().rotateY(1.1).rotateX(-0.4)),
                movingAndRotated());
    }

    private static Vector3d point(ShieldRippleGeometry.Patch patch, int ring, int index) {
        return new Vector3d(patch.x(ring, index), patch.y(ring, index), patch.z(ring, index));
    }

    private static Vector3d corner(ShieldRippleGeometry.Square square, int corner) {
        return new Vector3d(square.x(corner), square.y(corner), square.z(corner));
    }

    /** A point's distance from the centre measured along the face, ignoring the bow. */
    private static double tangentialRadius(Vector3d relative, Vector3d outward) {
        Vector3d inPlane = new Vector3d(relative).sub(
                new Vector3d(outward).mul(relative.dot(outward)));
        return inPlane.length();
    }

    @Test
    @DisplayName("the patch's centre is the ship-local anchor put through the ship transform")
    void centreFollowsTheShipTransform() {
        Matrix4d shipToWorld = movingAndRotated();
        ShieldRippleSpec spec = spec(ShieldRegion.STARBOARD);
        ShieldRippleGeometry.Patch patch =
                ShieldRippleGeometry.build(shipToWorld, spec, 0.0, SEGMENTS);
        Vector3d expected = shipToWorld.transformPosition(new Vector3d(
                spec.anchor().point().x(), spec.anchor().point().y(), spec.anchor().point().z()));
        assertEquals(expected.x, patch.centre().x, EPSILON);
        assertEquals(expected.y, patch.centre().y, EPSILON);
        assertEquals(expected.z, patch.centre().z, EPSILON);
    }

    @Test
    @DisplayName("the outward normal is rotated but not translated by the ship transform")
    void normalIsADirectionNotAPosition() {
        Matrix4d shipToWorld = movingAndRotated();
        ShieldRippleSpec spec = spec(ShieldRegion.DORSAL);
        ShieldRippleGeometry.Patch patch =
                ShieldRippleGeometry.build(shipToWorld, spec, 0.0, SEGMENTS);
        Vector3d rotatedOnly = shipToWorld.transformDirection(new Vector3d(
                spec.anchor().outward().x(),
                spec.anchor().outward().y(),
                spec.anchor().outward().z()));
        assertEquals(1.0, patch.outward().length(), EPSILON, "the normal stays a unit vector");
        assertEquals(rotatedOnly.x, patch.outward().x, EPSILON);
        assertEquals(rotatedOnly.y, patch.outward().y, EPSILON);
        assertEquals(rotatedOnly.z, patch.outward().z, EPSILON);
        // The decisive check: a huge translation must not move a direction at all.
        Matrix4d translatedFurther = new Matrix4d(shipToWorld).setTranslation(1.0e6, -1.0e6, 5.0e5);
        ShieldRippleGeometry.Patch moved =
                ShieldRippleGeometry.build(translatedFurther, spec, 0.0, SEGMENTS);
        assertEquals(patch.outward().x, moved.outward().x, EPSILON);
        assertEquals(patch.outward().y, moved.outward().y, EPSILON);
        assertEquals(patch.outward().z, moved.outward().z, EPSILON);
    }

    @Test
    @DisplayName("every band point is bowed along the face normal by exactly the dome's lift, on "
            + "every region, translated, rotated, and both")
    void bandIsBowedAlongTheNormalOnly() {
        for (Matrix4d shipToWorld : everyTransform()) {
            for (ShieldRegion region : ShieldRegion.values()) {
                ShieldRippleSpec spec = spec(region);
                double cap = spec.anchor().rippleRadiusCapMetres();
                ShieldRippleGeometry.Patch patch =
                        ShieldRippleGeometry.build(shipToWorld, spec, 0.25, SEGMENTS);
                for (int ring = 0; ring < patch.rings(); ring++) {
                    double expectedLift = ShieldRippleGeometry.lift(patch.ringRadii()[ring], cap);
                    for (int i = 0; i <= patch.segments(); i++) {
                        Vector3d relative = point(patch, ring, i).sub(patch.centre());
                        assertEquals(expectedLift, relative.dot(patch.outward()), 1.0e-6,
                                region + " ring " + ring + " point " + i
                                        + " is not lifted by the dome");
                        assertEquals(patch.ringRadii()[ring],
                                tangentialRadius(relative, patch.outward()), 1.0e-6,
                                region + " ring " + ring + " point " + i
                                        + " lost its radius along the face");
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("the dome peaks at the anchor, falls monotonically, and is flat at the face cap")
    void domeIsAPerFacePatchNotABubble() {
        ShieldRippleSpec spec = spec(ShieldRegion.FORWARD);
        double cap = spec.anchor().rippleRadiusCapMetres();
        double peak = ShieldRippleGeometry.lift(0.0, cap);
        assertEquals(ShieldRippleGeometry.CURVATURE_FRACTION * cap, peak, EPSILON);
        assertTrue(peak < cap, "the dome is shallow: a bow, not the start of a sphere");
        double previous = peak;
        for (double r = cap / 20.0; r <= cap; r += cap / 20.0) {
            double lift = ShieldRippleGeometry.lift(r, cap);
            assertTrue(lift < previous, "lift must fall with radius, at r=" + r);
            previous = lift;
        }
        assertEquals(0.0, ShieldRippleGeometry.lift(cap, cap), EPSILON,
                "at the cap the band is back on the face plane");
        assertEquals(0.0, ShieldRippleGeometry.lift(cap * 1.5, cap), EPSILON,
                "nothing past the cap is ever lifted");
        // A band at the cap: its leading edge sits exactly on the (offset) face plane.
        ShieldRippleGeometry.Patch atCap =
                ShieldRippleGeometry.build(movingAndRotated(), spec(ShieldRegion.FORWARD, 1.0),
                        0.0, SEGMENTS);
        int outer = atCap.rings() - 1;
        for (int i = 0; i <= atCap.segments(); i++) {
            Vector3d relative = point(atCap, outer, i).sub(atCap.centre());
            assertEquals(0.0, relative.dot(atCap.outward()), 1.0e-6, "outer point " + i);
        }
        // And the inner ring is lifted more than the outer: the bow is toward the centre.
        Vector3d inner = point(atCap, 0, 0).sub(atCap.centre());
        assertTrue(inner.dot(atCap.outward()) > 0.0, "the inner edge rides up the dome");
    }

    @Test
    @DisplayName("every ring keeps its exact radius under rotation, and every ring closes")
    void radiusIsPreservedAndTheRingsClose() {
        Matrix4d shipToWorld = movingAndRotated();
        ShieldRippleSpec spec = spec(ShieldRegion.FORWARD);
        ShieldRippleGeometry.Patch patch =
                ShieldRippleGeometry.build(shipToWorld, spec, 0.0, SEGMENTS);
        int outer = patch.rings() - 1;
        assertEquals(spec.radiusMetres(), patch.ringRadii()[outer], EPSILON,
                "the outer ring is the band's leading edge");
        assertTrue(patch.ringRadii()[0] < patch.ringRadii()[outer], "the band has width");
        for (int ring = 0; ring < patch.rings(); ring++) {
            assertEquals(patch.x(ring, 0), patch.x(ring, patch.segments()), EPSILON);
            assertEquals(patch.y(ring, 0), patch.y(ring, patch.segments()), EPSILON);
            assertEquals(patch.z(ring, 0), patch.z(ring, patch.segments()), EPSILON);
            for (int i = 0; i <= patch.segments(); i++) {
                Vector3d relative = point(patch, ring, i).sub(patch.centre());
                assertEquals(patch.ringRadii()[ring],
                        tangentialRadius(relative, patch.outward()), 1.0e-7,
                        "ring " + ring + " point " + i);
            }
        }
    }

    @Test
    @DisplayName("the surface offset lifts the whole patch along the face normal and nowhere else")
    void offsetLiftsAlongTheNormalOnly() {
        Matrix4d shipToWorld = movingAndRotated();
        ShieldRippleSpec spec = spec(ShieldRegion.AFT);
        ShieldRippleGeometry.Patch flush =
                ShieldRippleGeometry.build(shipToWorld, spec, 0.0, SEGMENTS);
        ShieldRippleGeometry.Patch lifted =
                ShieldRippleGeometry.build(shipToWorld, spec, 0.5, SEGMENTS);
        Vector3d displacement = new Vector3d(lifted.centre()).sub(flush.centre());
        assertEquals(0.5, displacement.length(), 1.0e-7);
        assertEquals(0.5, displacement.dot(flush.outward()), 1.0e-7);
        for (int ring = 0; ring < flush.rings(); ring++) {
            for (int i = 0; i <= flush.segments(); i++) {
                Vector3d moved = point(lifted, ring, i).sub(point(flush, ring, i));
                assertEquals(0.5, moved.dot(flush.outward()), 1.0e-7);
                assertEquals(0.5, moved.length(), 1.0e-7);
            }
        }
        for (int c = 0; c < 4; c++) {
            assertEquals(0.5, corner(lifted.core(), c).sub(corner(flush.core(), c)).length(), 1e-7);
            assertEquals(0.5, corner(lifted.glow(), c).sub(corner(flush.glow(), c)).length(), 1e-7);
        }
    }

    @Test
    @DisplayName("a translation alone moves every layer rigidly, without deforming it")
    void translationIsRigid() {
        ShieldRippleSpec spec = spec(ShieldRegion.PORT);
        Matrix4d parked = new Matrix4d();
        Matrix4d moved = new Matrix4d().translation(1234.5, -67.25, 8901.0);
        ShieldRippleGeometry.Patch before =
                ShieldRippleGeometry.build(parked, spec, 0.1, SEGMENTS);
        ShieldRippleGeometry.Patch after =
                ShieldRippleGeometry.build(moved, spec, 0.1, SEGMENTS);
        for (int ring = 0; ring < before.rings(); ring++) {
            for (int i = 0; i <= before.segments(); i++) {
                assertEquals(before.x(ring, i) + 1234.5, after.x(ring, i), 1.0e-6);
                assertEquals(before.y(ring, i) - 67.25, after.y(ring, i), 1.0e-6);
                assertEquals(before.z(ring, i) + 8901.0, after.z(ring, i), 1.0e-6);
            }
        }
        for (int c = 0; c < 4; c++) {
            assertEquals(before.core().x(c) + 1234.5, after.core().x(c), 1.0e-6);
            assertEquals(before.core().y(c) - 67.25, after.core().y(c), 1.0e-6);
            assertEquals(before.core().z(c) + 8901.0, after.core().z(c), 1.0e-6);
            assertEquals(before.glow().x(c) + 1234.5, after.glow().x(c), 1.0e-6);
            assertEquals(before.glow().y(c) - 67.25, after.glow().y(c), 1.0e-6);
            assertEquals(before.glow().z(c) + 8901.0, after.glow().z(c), 1.0e-6);
        }
    }

    @Test
    @DisplayName("the core sits at the top of the dome and the glow flat on the face, both squares")
    void coreAndGlowSquaresAreLayeredOnTheDome() {
        Matrix4d shipToWorld = movingAndRotated();
        ShieldRippleSpec spec = spec(ShieldRegion.VENTRAL);
        double cap = spec.anchor().rippleRadiusCapMetres();
        ShieldRippleGeometry.Patch patch =
                ShieldRippleGeometry.build(shipToWorld, spec, 0.0, SEGMENTS);
        assertEquals(spec.layers().coreRadiusMetres(), patch.core().halfSizeMetres(), EPSILON);
        assertEquals(spec.layers().glowRadiusMetres(), patch.glow().halfSizeMetres(), EPSILON);
        double peak = ShieldRippleGeometry.lift(0.0, cap);
        for (int c = 0; c < 4; c++) {
            Vector3d core = corner(patch.core(), c).sub(patch.centre());
            Vector3d glow = corner(patch.glow(), c).sub(patch.centre());
            assertEquals(peak, core.dot(patch.outward()), 1.0e-6, "core corner " + c);
            assertEquals(0.0, glow.dot(patch.outward()), 1.0e-6, "glow corner " + c);
            assertEquals(patch.core().halfSizeMetres() * Math.sqrt(2.0),
                    tangentialRadius(core, patch.outward()), 1.0e-6, "core corner " + c);
            assertEquals(patch.glow().halfSizeMetres() * Math.sqrt(2.0),
                    tangentialRadius(glow, patch.outward()), 1.0e-6, "glow corner " + c);
        }
        // Wound u then v, so u × v is outward: the square faces the same way as the band.
        Vector3d edgeU = corner(patch.core(), 1).sub(corner(patch.core(), 0));
        Vector3d edgeV = corner(patch.core(), 3).sub(corner(patch.core(), 0));
        assertTrue(edgeU.cross(edgeV).dot(patch.outward()) > 0.0, "the core faces outward");
    }

    @Test
    @DisplayName("on a scaled ship the radii, the offset, and the bow all scale together")
    void scaledShipScalesTheBowWithThePatch() {
        Matrix4d scaled = new Matrix4d().translation(50.0, 10.0, -20.0)
                .rotate(new Quaterniond().rotateY(0.7)).scale(2.5);
        ShieldRippleSpec spec = spec(ShieldRegion.PORT);
        double cap = spec.anchor().rippleRadiusCapMetres();
        ShieldRippleGeometry.Patch patch = ShieldRippleGeometry.build(scaled, spec, 0.1, SEGMENTS);
        assertEquals(1.0, patch.outward().length(), EPSILON, "the normal stays a unit vector");
        for (int ring = 0; ring < patch.rings(); ring++) {
            for (int i = 0; i <= patch.segments(); i++) {
                Vector3d relative = point(patch, ring, i).sub(patch.centre());
                assertEquals(2.5 * patch.ringRadii()[ring],
                        tangentialRadius(relative, patch.outward()), 1.0e-6, "radius scales");
                assertEquals(2.5 * ShieldRippleGeometry.lift(patch.ringRadii()[ring], cap),
                        relative.dot(patch.outward()), 1.0e-6, "the bow scales with the radius");
            }
        }
        Vector3d core = corner(patch.core(), 0).sub(patch.centre());
        assertEquals(2.5 * ShieldRippleGeometry.lift(0.0, cap), core.dot(patch.outward()), 1.0e-6);
        // The model-space offset scales too, exactly as a hull-hugging decal on a scaled hull must.
        ShieldRippleGeometry.Patch flush = ShieldRippleGeometry.build(scaled, spec, 0.0, SEGMENTS);
        assertEquals(0.25, new Vector3d(patch.centre()).sub(flush.centre()).length(), 1.0e-6);
    }

    @Test
    @DisplayName("Issue #176: every band point and every layer corner stays inside the face's "
            + "half-extents, measured from the face centre, on any region or transform")
    void everyLayerStaysLocalToItsFace() {
        for (Matrix4d shipToWorld : everyTransform()) {
            for (ShieldRegion region : ShieldRegion.values()) {
                ShieldRippleSpec spec = spec(region, 1.0);
                ShieldSurfaceAnchor anchor = spec.anchor();
                ShieldSurfaceAnchor faceCentre =
                        ShieldImpactSurface.faceCentre(box(), region, TUNING);
                ShieldRippleGeometry.Patch patch =
                        ShieldRippleGeometry.build(shipToWorld, spec, 0.0, SEGMENTS);
                double cap = anchor.rippleRadiusCapMetres();
                double smallerHalf = Math.min(anchor.halfExtentU(), anchor.halfExtentV());
                assertTrue(cap < smallerHalf, "the anchor's own invariant");

                Vector3d faceCentreWorld = ShieldRippleGeometry.centreInWorld(shipToWorld, faceCentre);
                Vector3d tangentU = direction(shipToWorld, anchor.tangentU());
                Vector3d tangentV = direction(shipToWorld, anchor.tangentV());

                for (int ring = 0; ring < patch.rings(); ring++) {
                    for (int i = 0; i <= patch.segments(); i++) {
                        Vector3d relative = point(patch, ring, i).sub(faceCentreWorld);
                        assertTrue(
                                Math.abs(relative.dot(tangentU)) <= anchor.halfExtentU() + 1.0e-9,
                                region + " ring " + ring + " point " + i + " crossed the U edge");
                        assertTrue(
                                Math.abs(relative.dot(tangentV)) <= anchor.halfExtentV() + 1.0e-9,
                                region + " ring " + ring + " point " + i + " crossed the V edge");
                    }
                }
                for (int c = 0; c < 4; c++) {
                    Vector3d core = corner(patch.core(), c).sub(faceCentreWorld);
                    Vector3d glow = corner(patch.glow(), c).sub(faceCentreWorld);
                    assertTrue(Math.abs(core.dot(tangentU)) <= anchor.halfExtentU() + 1.0e-9,
                            region + " core corner " + c + " crossed the U edge");
                    assertTrue(Math.abs(core.dot(tangentV)) <= anchor.halfExtentV() + 1.0e-9,
                            region + " core corner " + c + " crossed the V edge");
                    assertTrue(Math.abs(glow.dot(tangentU)) <= anchor.halfExtentU() + 1.0e-9,
                            region + " glow corner " + c + " crossed the U edge");
                    assertTrue(Math.abs(glow.dot(tangentV)) <= anchor.halfExtentV() + 1.0e-9,
                            region + " glow corner " + c + " crossed the V edge");
                }
            }
        }
    }

    /**
     * Normalized so the dot products below read as model-space metres even if a future transform
     * in {@link #everyTransform()} carries a scale; {@code everyTransform()} today has none, but
     * nothing here should silently start comparing scaled world offsets against a model-space
     * half-extent.
     */
    private static Vector3d direction(Matrix4d shipToWorld, ModelVector axis) {
        return shipToWorld.transformDirection(new Vector3d(axis.x(), axis.y(), axis.z())).normalize();
    }

    @Test
    @DisplayName("a layer square is shrunk so its corner stays inside the face under any cap fraction")
    void layerSquaresAreBoundedByTheFaceNotOnlyByTheCap() {
        // A tuning at the legal limit: the cap is 99.9% of the face's smaller half-extent, so a
        // square of that half-size would put its corner 41% past the face edge.
        ShieldFeedbackTuning wide = new ShieldFeedbackTuning(999, 1000.0, 30, 4, 6, 24);
        ShieldSurfaceAnchor anchor = ShieldImpactSurface.faceCentre(box(), ShieldRegion.PORT, wide);
        double cap = anchor.rippleRadiusCapMetres();
        ShieldRippleSpec spec = new ShieldRippleSpec(
                ShieldRegion.PORT, anchor, cap, 0.9, false, 0xFF4FC3F7, 0,
                new ShieldRippleLayers(cap, 0.7, 0xFFFFFFFF, cap, 0.3, 0xFF4FC3F7));
        ShieldRippleGeometry.Patch patch =
                ShieldRippleGeometry.build(new Matrix4d(), spec, 0.0, SEGMENTS);
        double smallerHalf = Math.min(anchor.halfExtentU(), anchor.halfExtentV());
        assertTrue(patch.glow().halfSizeMetres() < cap, "the square was shrunk");
        for (int c = 0; c < 4; c++) {
            assertTrue(tangentialRadius(corner(patch.glow(), c).sub(patch.centre()),
                    patch.outward()) < smallerHalf, "glow corner " + c);
        }
    }

    @Test
    @DisplayName("field coordinates are ship-local: the same on every transform, centred at the "
            + "anchor, and scaled by the cap so the lattice stays welded as the band grows")
    void fieldCoordinatesAreIndependentOfTheTransform() {
        ShieldRippleSpec spec = spec(ShieldRegion.STARBOARD);
        double cap = spec.anchor().rippleRadiusCapMetres();
        ShieldRippleGeometry.Patch reference =
                ShieldRippleGeometry.build(new Matrix4d(), spec, 0.0, SEGMENTS);
        for (Matrix4d shipToWorld : everyTransform()) {
            ShieldRippleGeometry.Patch patch =
                    ShieldRippleGeometry.build(shipToWorld, spec, 0.3, SEGMENTS);
            for (int ring = 0; ring < patch.rings(); ring++) {
                double expectedRadius = 0.5 * patch.ringRadii()[ring] / cap;
                for (int i = 0; i <= patch.segments(); i++) {
                    assertEquals(reference.fieldS(ring, i), patch.fieldS(ring, i), EPSILON);
                    assertEquals(reference.fieldT(ring, i), patch.fieldT(ring, i), EPSILON);
                    assertTrue(patch.fieldS(ring, i) >= 0.0 && patch.fieldS(ring, i) <= 1.0);
                    assertTrue(patch.fieldT(ring, i) >= 0.0 && patch.fieldT(ring, i) <= 1.0);
                    double ds = patch.fieldS(ring, i) - 0.5;
                    double dt = patch.fieldT(ring, i) - 0.5;
                    assertEquals(expectedRadius, Math.hypot(ds, dt), EPSILON,
                            "ring " + ring + " point " + i + " field radius");
                }
            }
            for (int c = 0; c < 4; c++) {
                assertEquals(reference.core().fieldS(c), patch.core().fieldS(c), EPSILON);
                assertEquals(reference.core().fieldT(c), patch.core().fieldT(c), EPSILON);
                assertEquals(reference.glow().fieldS(c), patch.glow().fieldS(c), EPSILON);
                assertEquals(reference.glow().fieldT(c), patch.glow().fieldT(c), EPSILON);
            }
        }
        // The glow square in this fixture is the cap-scaled final extent, so its field corners
        // are at 0.5 ± 0.4: a lattice sampled with them covers the region the band sweeps.
        assertEquals(0.1, reference.glow().fieldS(0), EPSILON);
        assertEquals(0.9, reference.glow().fieldS(2), EPSILON);
    }

    @Test
    @DisplayName("field coordinates never round past the tile at the cap, on any region")
    void fieldCoordinatesStayInsideTheTileAtTheCap() {
        for (ShieldRegion region : ShieldRegion.values()) {
            ShieldRippleSpec spec = spec(region, 1.0);
            ShieldRippleGeometry.Patch patch =
                    ShieldRippleGeometry.build(movingAndRotated(), spec, 0.0, SEGMENTS);
            int outer = patch.rings() - 1;
            assertEquals(spec.radiusMetres(), patch.ringRadii()[outer],
                    "the leading edge is the band radius exactly, not to within an ulp");
            for (int ring = 0; ring < patch.rings(); ring++) {
                for (int i = 0; i <= patch.segments(); i++) {
                    assertTrue(patch.fieldS(ring, i) >= 0.0 && patch.fieldS(ring, i) <= 1.0,
                            region + " ring " + ring + " s=" + patch.fieldS(ring, i));
                    assertTrue(patch.fieldT(ring, i) >= 0.0 && patch.fieldT(ring, i) <= 1.0,
                            region + " ring " + ring + " t=" + patch.fieldT(ring, i));
                }
            }
        }
    }

    @Test
    @DisplayName("a growing band reveals a fixed lattice rather than stretching one")
    void expandingBandDoesNotStretchTheField() {
        ShieldRippleGeometry.Patch small = ShieldRippleGeometry.build(
                movingAndRotated(), spec(ShieldRegion.DORSAL, 0.4), 0.0, SEGMENTS);
        ShieldRippleGeometry.Patch large = ShieldRippleGeometry.build(
                movingAndRotated(), spec(ShieldRegion.DORSAL, 0.8), 0.0, SEGMENTS);
        int outer = small.rings() - 1;
        double smallField = Math.hypot(small.fieldS(outer, 3) - 0.5, small.fieldT(outer, 3) - 0.5);
        double largeField = Math.hypot(large.fieldS(outer, 3) - 0.5, large.fieldT(outer, 3) - 0.5);
        assertEquals(2.0, largeField / smallField, 1.0e-6,
                "twice the radius samples twice as far out: the lattice is fixed to the face");
    }

    @Test
    @DisplayName("a viewpoint subtracts in double, so far-from-origin patches survive the float cast")
    void viewpointSubtractionHappensBeforeTheFloatCast() {
        // A ship a million blocks out: float ULP there is about 0.125 m, so a renderer that casts
        // absolute world coordinates to float before subtracting the camera loses the ripple's
        // shape entirely. Building relative to the camera keeps every coordinate small.
        Matrix4d farOut = new Matrix4d()
                .translation(1_048_576.0, 96.0, -1_048_576.0)
                .rotate(new Quaterniond().rotateY(0.9).rotateZ(0.4));
        ShieldRippleSpec spec = spec(ShieldRegion.STARBOARD);
        ShieldRippleGeometry.Patch absolute =
                ShieldRippleGeometry.build(farOut, spec, 0.08, SEGMENTS);
        Vector3d viewpoint = new Vector3d(absolute.centre()).add(3.0, 1.0, -2.0);
        ShieldRippleGeometry.Patch relative =
                ShieldRippleGeometry.build(farOut, spec, 0.08, SEGMENTS, viewpoint);

        assertEquals(-3.0, relative.centre().x, 1.0e-9);
        assertEquals(-1.0, relative.centre().y, 1.0e-9);
        assertEquals(2.0, relative.centre().z, 1.0e-9);
        assertEquals(absolute.outward().x, relative.outward().x, EPSILON,
                "the normal is a direction and must not move with the viewpoint");

        for (int ring = 0; ring < relative.rings(); ring++) {
            for (int i = 0; i <= relative.segments(); i++) {
                assertEquals(absolute.x(ring, i) - viewpoint.x, relative.x(ring, i), 1.0e-6);
                // The whole point: the relative coordinate is small enough that a float round-trip
                // is exact to well under a millimetre, where the absolute one is not.
                double roundTripped = (float) relative.x(ring, i);
                assertEquals(relative.x(ring, i), roundTripped, 1.0e-4,
                        "camera-relative coordinates must survive the renderer's float cast");
            }
        }
        for (int c = 0; c < 4; c++) {
            assertEquals(absolute.core().x(c) - viewpoint.x, relative.core().x(c), 1.0e-6);
            assertEquals(absolute.glow().z(c) - viewpoint.z, relative.glow().z(c), 1.0e-6);
            assertEquals(relative.core().x(c), (float) relative.core().x(c), 1.0e-4);
        }
    }

    @Test
    @DisplayName("per-patch vertex work is a constant of the segment count alone")
    void vertexWorkIsAConstantOfTheSegmentCount() {
        for (int segments = ShieldRippleGeometry.MIN_SEGMENTS;
                segments <= ShieldRippleGeometry.MAX_SEGMENTS; segments++) {
            ShieldRippleGeometry.Patch patch = ShieldRippleGeometry.build(
                    movingAndRotated(), spec(ShieldRegion.AFT), 0.0, segments);
            int bandQuads = (patch.rings() - 1) * patch.segments();
            int trailQuads = (patch.trail().count() - 1) * patch.segments();
            int shellQuads = (patch.shell().count() - 1) * patch.segments();
            assertEquals(4 * (bandQuads + trailQuads + shellQuads + 2),
                    ShieldRippleGeometry.verticesPerPatch(segments),
                    "the formula the benchmark budgets with must match the geometry it draws");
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
        double cap = anchor.rippleRadiusCapMetres();
        assertThrows(IllegalArgumentException.class, () -> new ShieldRippleSpec(
                ShieldRegion.FORWARD, anchor, cap * 1.01, 0.5, false, 0xFFFFFFFF, 0,
                new ShieldRippleLayers(cap * 0.2, 0.5, 0, cap * 0.5, 0.2, 0)));
    }
}
