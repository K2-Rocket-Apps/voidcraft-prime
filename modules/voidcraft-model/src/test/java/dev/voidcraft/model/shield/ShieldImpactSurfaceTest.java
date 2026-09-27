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
    @DisplayName("an anchor sits just off the struck surface, at the impact's own depth, never past "
            + "the box face")
    void anchorHugsTheStruckSurface() {
        ShieldFieldGeometry geometry = offCentreBox();
        for (ShieldRegion region : ShieldRegion.values()) {
            ModelPoint impact = new ModelPoint(1002.0, 65.0, -1990.0);
            ShieldSurfaceAnchor anchor = ShieldImpactSurface.anchor(geometry, region, impact, TUNING);
            double halfNormal = Math.abs(region.outwardAxis().x()) * geometry.halfExtents().x()
                    + Math.abs(region.outwardAxis().y()) * geometry.halfExtents().y()
                    + Math.abs(region.outwardAxis().z()) * geometry.halfExtents().z();
            double impactDepth = impact.minus(geometry.origin()).dot(region.outwardAxis());
            double expected = Math.max(-halfNormal,
                    Math.min(halfNormal, impactDepth + ShieldImpactSurface.SURFACE_STANDOFF_METRES));
            double along = anchor.point().minus(geometry.origin()).dot(region.outwardAxis());
            assertEquals(expected, along, EPSILON,
                    region + " must sit the standoff outside the impact, inside the box");
            assertTrue(along <= halfNormal + EPSILON, region + " must never float past the box face");
        }
    }

    @Test
    @DisplayName("an impact outside the box anchors on the box face itself")
    void anExteriorImpactAnchorsOnTheFace() {
        ShieldFieldGeometry geometry = offCentreBox();
        ShieldSurfaceAnchor anchor = ShieldImpactSurface.anchor(
                geometry, ShieldRegion.FORWARD, new ModelPoint(1002.0, 65.0, -1900.0), TUNING);
        assertEquals(16.0, anchor.point().minus(geometry.origin()).dot(anchor.outward()), EPSILON);
    }

    @Test
    @DisplayName("the tangential position of an impact is preserved, and so is the full cap away "
            + "from the edges")
    void tangentialPositionIsPreservedInsideTheFace() {
        ShieldFieldGeometry geometry = offCentreBox();
        // FORWARD's tangents are +X and +Y, with half-extents 8 and 4; 3.0 and 2.5 are well inside.
        ShieldSurfaceAnchor anchor = ShieldImpactSurface.anchor(
                geometry, ShieldRegion.FORWARD, new ModelPoint(1003.0, 66.5, -1984.0), TUNING);
        ModelVector offset = anchor.point().minus(geometry.origin());
        assertEquals(3.0, offset.dot(anchor.tangentU()), EPSILON);
        assertEquals(2.5, offset.dot(anchor.tangentV()), EPSILON);
        assertEquals(16.0, offset.dot(anchor.outward()), EPSILON);
        assertEquals(Math.min(4.0 - 2.5, ShieldImpactSurface.faceCentre(geometry, ShieldRegion.FORWARD, TUNING)
                .rippleRadiusCapMetres()), anchor.rippleRadiusCapMetres(), EPSILON,
                "the cap is the tuned one, cut only to the distance to the nearest edge");
    }

    @Test
    @DisplayName("an impact near an edge keeps its place, and its ripple cap shrinks to the edge "
            + "distance instead of the anchor being pulled toward the middle")
    void anEdgeImpactKeepsItsPlaceAndShrinksItsCap() {
        ShieldFieldGeometry geometry = offCentreBox();
        // FORWARD: tangentU=+X (half 8). 7.0 m along U is a metre from the edge. The anchor used
        // to be pulled in by the whole cap, which on a big face moved it metres off its crater.
        ShieldSurfaceAnchor anchor = ShieldImpactSurface.anchor(
                geometry, ShieldRegion.FORWARD, new ModelPoint(1007.0, 64.0, -1984.0), TUNING);
        ModelVector offset = anchor.point().minus(geometry.origin());
        assertEquals(7.0, offset.dot(anchor.tangentU()), EPSILON, "the anchor stays where the hit landed");
        assertEquals(1.0, anchor.rippleRadiusCapMetres(), EPSILON, "the cap is the metre to the edge");
        assertTrue(offset.dot(anchor.tangentU()) + anchor.rippleRadiusCapMetres()
                <= anchor.halfExtentU() + EPSILON, "a full-cap ripple from there stays on the face");
    }

    @Test
    @DisplayName("an impact past the face's rectangle is kept inside it by the edge margin, with the "
            + "cap cut to that margin")
    void anchorIsClampedIntoTheFace() {
        ShieldFieldGeometry geometry = offCentreBox();
        ShieldSurfaceAnchor anchor = ShieldImpactSurface.anchor(
                geometry, ShieldRegion.FORWARD, new ModelPoint(1099.0, 964.0, -1984.0), TUNING);
        ModelVector offset = anchor.point().minus(geometry.origin());
        double margin = ShieldImpactSurface.MIN_EDGE_RADIUS_METRES;
        assertEquals(anchor.halfExtentU() - margin, offset.dot(anchor.tangentU()), EPSILON);
        assertEquals(anchor.halfExtentV() - margin, offset.dot(anchor.tangentV()), EPSILON);
        assertEquals(margin, anchor.rippleRadiusCapMetres(), EPSILON);
        assertEquals(8.0, anchor.halfExtentU(), EPSILON);
        assertEquals(4.0, anchor.halfExtentV(), EPSILON);
    }

    @Test
    @DisplayName("Issue #176, kept: from any anchor, on every region, a full-cap ripple stays inside "
            + "the face")
    void farImpactLeavesRoomForAFullCapRippleOnEveryRegion() {
        ShieldFieldGeometry geometry = offCentreBox();
        for (ShieldRegion region : ShieldRegion.values()) {
            ModelVector tangentU = ShieldImpactSurface.tangentU(region);
            ModelVector tangentV = ShieldImpactSurface.tangentV(region);
            for (double reach : new double[] {0.0, 1.0, 2.5, 3.9, 7.9, 1.0e6}) {
                ModelPoint impact = geometry.origin()
                        .plus(tangentU.scaled(reach))
                        .plus(tangentV.scaled(-reach))
                        .plus(region.outwardAxis().scaled(1.0e6));
                ShieldSurfaceAnchor anchor = ShieldImpactSurface.anchor(geometry, region, impact, TUNING);
                ModelVector offset = anchor.point().minus(geometry.origin());
                double u = Math.abs(offset.dot(tangentU));
                double v = Math.abs(offset.dot(tangentV));
                assertTrue(u + anchor.rippleRadiusCapMetres() <= anchor.halfExtentU() + EPSILON,
                        region + " at " + reach + ": a full-cap ripple would cross the tangentU edge");
                assertTrue(v + anchor.rippleRadiusCapMetres() <= anchor.halfExtentV() + EPSILON,
                        region + " at " + reach + ": a full-cap ripple would cross the tangentV edge");
            }
        }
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
