package dev.voidcraft.model.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The ship-local half of Issue #22's exterior feedback: an impact becomes a point on the struck
 * face, a right-handed face basis, and a radius that cannot grow into a ship-enclosing bubble.
 */
class ShieldImpactSurfaceTest {

    private static final double EPSILON = 1.0e-9;
    private static final ShieldFeedbackTuning TUNING = ShieldFeedbackTuning.defaults();

    private static ShieldFieldGeometry offCentreBox() {
        // Deliberately not at the model origin: Valkyrien Skies places shipyard coordinates far
        // from it, and anchoring maths that quietly assumes an origin-centred box is exactly the
        // bug this asserts against.
        return new ShieldFieldGeometry(
                new ModelPoint(1000.0, 64.0, -2000.0),
                new ModelVector(8.0, 4.0, 16.0),
                1.0e-6,
                8.0,
                ShieldInteriorPolicy.CLASSIFY_BY_INCOMING,
                ShieldOutsidePolicy.CLASSIFY,
                ShieldRegion.DEFAULT_TIE_ORDER);
    }

    @Test
    @DisplayName("every face basis is right-handed: tangentU x tangentV is the outward axis")
    void faceBasesAreRightHanded() {
        for (ShieldRegion region : ShieldRegion.values()) {
            ModelVector cross = ShieldImpactSurface.tangentU(region)
                    .cross(ShieldImpactSurface.tangentV(region));
            ModelVector outward = region.outwardAxis();
            assertEquals(outward.x(), cross.x(), EPSILON, region.name());
            assertEquals(outward.y(), cross.y(), EPSILON, region.name());
            assertEquals(outward.z(), cross.z(), EPSILON, region.name());
        }
    }

    @Test
    @DisplayName("every face basis is orthonormal against its own outward axis")
    void faceBasesAreOrthonormal() {
        for (ShieldRegion region : ShieldRegion.values()) {
            ModelVector u = ShieldImpactSurface.tangentU(region);
            ModelVector v = ShieldImpactSurface.tangentV(region);
            ModelVector outward = region.outwardAxis();
            assertEquals(1.0, u.length(), EPSILON, region.name());
            assertEquals(1.0, v.length(), EPSILON, region.name());
            assertEquals(0.0, u.dot(v), EPSILON, region.name());
            assertEquals(0.0, u.dot(outward), EPSILON, region.name());
            assertEquals(0.0, v.dot(outward), EPSILON, region.name());
        }
    }

    @Test
    @DisplayName("an impact lands on the struck face plane, at the box's own offset origin")
    void anchorLiesOnTheFacePlane() {
        ShieldFieldGeometry geometry = offCentreBox();
        for (ShieldRegion region : ShieldRegion.values()) {
            ShieldSurfaceAnchor anchor = ShieldImpactSurface.anchor(
                    geometry, region, new ModelPoint(1002.0, 65.0, -1990.0), TUNING);
            ModelVector offset = anchor.point().minus(geometry.origin());
            double along = offset.dot(region.outwardAxis());
            double expected = Math.abs(region.outwardAxis().x()) * geometry.halfExtents().x()
                    + Math.abs(region.outwardAxis().y()) * geometry.halfExtents().y()
                    + Math.abs(region.outwardAxis().z()) * geometry.halfExtents().z();
            assertEquals(expected, along, EPSILON,
                    region + " must sit exactly on its own face plane");
        }
    }

    @Test
    @DisplayName("the tangential position of the impact is preserved when it is inside the "
            + "shrunken rectangle")
    void tangentialPositionIsPreservedInsideTheFace() {
        ShieldFieldGeometry geometry = offCentreBox();
        // FORWARD's tangents are +X and +Y, with half-extents 8 and 4, and this tuning's cap on
        // this face is 1.4 m — 3.0 and 2.5 both sit inside the shrunken (half - cap) rectangle.
        ShieldSurfaceAnchor anchor = ShieldImpactSurface.anchor(
                geometry, ShieldRegion.FORWARD, new ModelPoint(1003.0, 66.5, -1984.0), TUNING);
        ModelVector offset = anchor.point().minus(geometry.origin());
        assertEquals(3.0, offset.dot(anchor.tangentU()), EPSILON);
        assertEquals(2.5, offset.dot(anchor.tangentV()), EPSILON);
        assertEquals(16.0, offset.dot(anchor.outward()), EPSILON);
    }

    @Test
    @DisplayName("an impact beyond the face's own rectangle is clamped to the half-extent minus "
            + "the ripple cap, not to the edge itself")
    void anchorIsClampedIntoTheFace() {
        ShieldFieldGeometry geometry = offCentreBox();
        ShieldSurfaceAnchor anchor = ShieldImpactSurface.anchor(
                geometry, ShieldRegion.FORWARD, new ModelPoint(1099.0, 964.0, -1984.0), TUNING);
        ModelVector offset = anchor.point().minus(geometry.origin());
        double expectedU = anchor.halfExtentU() - anchor.rippleRadiusCapMetres();
        double expectedV = anchor.halfExtentV() - anchor.rippleRadiusCapMetres();
        assertEquals(expectedU, offset.dot(anchor.tangentU()), EPSILON,
                "clamped to the X half-extent minus the ripple cap");
        assertEquals(expectedV, offset.dot(anchor.tangentV()), EPSILON,
                "clamped to the Y half-extent minus the ripple cap");
        assertEquals(8.0, anchor.halfExtentU(), EPSILON);
        assertEquals(4.0, anchor.halfExtentV(), EPSILON);
        assertTrue(expectedU < anchor.halfExtentU(),
                "the clamp bound must be strictly inside the face, not at its edge");
        assertTrue(expectedV < anchor.halfExtentV(),
                "the clamp bound must be strictly inside the face, not at its edge");
    }

    @Test
    @DisplayName("Issue #176: an impact far past every edge anchors at half minus the cap, on every "
            + "region, so a full-cap ripple from there stays inside the face")
    void farImpactLeavesRoomForAFullCapRippleOnEveryRegion() {
        ShieldFieldGeometry geometry = offCentreBox();
        for (ShieldRegion region : ShieldRegion.values()) {
            ModelVector tangentU = ShieldImpactSurface.tangentU(region);
            ModelVector tangentV = ShieldImpactSurface.tangentV(region);
            ModelPoint farPast = geometry.origin()
                    .plus(tangentU.scaled(1.0e6))
                    .plus(tangentV.scaled(1.0e6))
                    .plus(region.outwardAxis().scaled(1.0e6));
            ShieldSurfaceAnchor anchor =
                    ShieldImpactSurface.anchor(geometry, region, farPast, TUNING);
            ModelVector offset = anchor.point().minus(geometry.origin());
            double expectedU = anchor.halfExtentU() - anchor.rippleRadiusCapMetres();
            double expectedV = anchor.halfExtentV() - anchor.rippleRadiusCapMetres();
            assertEquals(expectedU, offset.dot(tangentU), EPSILON, region + " tangentU");
            assertEquals(expectedV, offset.dot(tangentV), EPSILON, region + " tangentV");
            assertTrue(expectedU + anchor.rippleRadiusCapMetres() <= anchor.halfExtentU() + EPSILON,
                    region + " a full-cap ripple would cross the tangentU edge");
            assertTrue(expectedV + anchor.rippleRadiusCapMetres() <= anchor.halfExtentV() + EPSILON,
                    region + " a full-cap ripple would cross the tangentV edge");
        }
    }

    @Test
    @DisplayName("Issue #176: a point inside the face's own rectangle but outside the shrunken one "
            + "is now clamped")
    void pointInsideTheFaceButPastTheShrunkenRectangleIsClamped() {
        ShieldFieldGeometry geometry = offCentreBox();
        // FORWARD: tangentU=+X (half 8). The default tuning's cap on this face is 1.4 m, so 7.0 m
        // along U sat inside the face itself but would have left 1.4 m of a full-cap ripple
        // hanging past the edge under the old half-only clamp.
        ShieldSurfaceAnchor anchor = ShieldImpactSurface.anchor(
                geometry, ShieldRegion.FORWARD, new ModelPoint(1007.0, 66.0, -1984.0), TUNING);
        ModelVector offset = anchor.point().minus(geometry.origin());
        double expectedU = anchor.halfExtentU() - anchor.rippleRadiusCapMetres();
        assertTrue(expectedU < 7.0, "the fixture must actually exercise the tighter bound");
        assertEquals(expectedU, offset.dot(anchor.tangentU()), EPSILON);
    }

    @Test
    @DisplayName("the face-centre fallback is exactly the centre of the named face")
    void faceCentreIsTheCentreOfTheFace() {
        ShieldFieldGeometry geometry = offCentreBox();
        ShieldSurfaceAnchor anchor =
                ShieldImpactSurface.faceCentre(geometry, ShieldRegion.VENTRAL, TUNING);
        ModelVector offset = anchor.point().minus(geometry.origin());
        assertEquals(0.0, offset.dot(anchor.tangentU()), EPSILON);
        assertEquals(0.0, offset.dot(anchor.tangentV()), EPSILON);
        assertEquals(4.0, offset.dot(anchor.outward()), EPSILON);
        assertEquals(new ModelPoint(1000.0, 60.0, -2000.0), anchor.point());
    }

    @Test
    @DisplayName("the ripple cap is strictly inside the face on every region and every box shape")
    void rippleCapNeverSpansItsFace() {
        List<ShieldFieldGeometry> boxes = List.of(
                offCentreBox(),
                ShieldFieldGeometry.standard(),
                ShieldFieldGeometry.unitBox());
        for (ShieldFieldGeometry geometry : boxes) {
            for (ShieldRegion region : ShieldRegion.values()) {
                ShieldSurfaceAnchor anchor =
                        ShieldImpactSurface.faceCentre(geometry, region, TUNING);
                double smallerHalf = Math.min(anchor.halfExtentU(), anchor.halfExtentV());
                assertTrue(anchor.rippleRadiusCapMetres() > 0.0, region.name());
                assertTrue(anchor.rippleRadiusCapMetres() < smallerHalf,
                        region + " cap " + anchor.rippleRadiusCapMetres()
                                + " must stay inside the face half-extent " + smallerHalf);
            }
        }
    }

    @Test
    @DisplayName("the absolute ceiling wins over the fractional cap on a very large field")
    void absoluteCeilingBoundsAHugeField() {
        ShieldFieldGeometry huge = new ShieldFieldGeometry(
                ModelPoint.ORIGIN,
                new ModelVector(400.0, 400.0, 400.0),
                1.0e-6,
                8.0,
                ShieldInteriorPolicy.CLASSIFY_BY_INCOMING,
                ShieldOutsidePolicy.CLASSIFY,
                ShieldRegion.DEFAULT_TIE_ORDER);
        ShieldSurfaceAnchor anchor =
                ShieldImpactSurface.faceCentre(huge, ShieldRegion.DORSAL, TUNING);
        assertEquals(TUNING.maxRippleRadiusMetres(), anchor.rippleRadiusCapMetres(), EPSILON);
    }

    @Test
    @DisplayName("a cap fraction at or above the face itself is refused as tuning, not clamped away")
    void tuningRefusesACapThatCouldSpanAFace() {
        assertThrows(IllegalArgumentException.class,
                () -> new ShieldFeedbackTuning(1000, 6.0, 30, 4, 6, 24));
        assertThrows(IllegalArgumentException.class,
                () -> new ShieldFeedbackTuning(350, 6.0, 30, 4, 8, 4));
        assertThrows(IllegalArgumentException.class,
                () -> new ShieldFeedbackTuning(350, 6.0, 0, 4, 6, 24));
    }

    @Test
    @DisplayName("an anchor whose cap could span its face is refused at construction")
    void anchorInvariantIsEnforced() {
        assertThrows(IllegalArgumentException.class, () -> new ShieldSurfaceAnchor(
                ShieldRegion.FORWARD,
                ModelPoint.ORIGIN,
                ShieldRegion.FORWARD.outwardAxis(),
                ShieldImpactSurface.tangentU(ShieldRegion.FORWARD),
                ShieldImpactSurface.tangentV(ShieldRegion.FORWARD),
                4.0,
                2.0,
                2.0));
    }
}
