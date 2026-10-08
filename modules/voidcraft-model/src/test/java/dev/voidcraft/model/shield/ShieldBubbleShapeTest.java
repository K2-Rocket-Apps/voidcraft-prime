package dev.voidcraft.model.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The shield bubble (ADR-0063 D10): an ellipsoid fitted to the same field box the server classifies
 * hits against, enclosing the hull, met by segments where it really is, and measured in fractions of
 * the way round.
 */
class ShieldBubbleShapeTest {

    private static final double EPSILON = 1.0e-9;

    /** A long, flat hull: 21 wide, 9 tall, 47 long, off the origin as a shipyard hull is. */
    private static ShieldFieldGeometry field() {
        return ShieldFieldGeometry.fittedTo(
                BlockRegion.between(new BlockCell(28_000_000, 60, 12_000), new BlockCell(28_000_020, 68, 12_046)),
                ShieldFieldGeometry.standard());
    }

    private static double level(ShieldBubbleShape shape, double x, double y, double z) {
        return Math.pow((x - shape.centre().x()) / shape.radii().x(), 2)
                + Math.pow((y - shape.centre().y()) / shape.radii().y(), 2)
                + Math.pow((z - shape.centre().z()) / shape.radii().z(), 2);
    }

    @Test
    @DisplayName("the shell is centred on the field box and encloses every corner of the hull")
    void enclosesTheHull() {
        ShieldFieldGeometry field = field();
        ShieldBubbleShape shape = ShieldBubbleShape.around(field);
        assertEquals(field.origin(), shape.centre());
        ModelVector half = field.halfExtents();
        double standoff = ShieldFieldGeometry.FIELD_STANDOFF_METRES;
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sy = -1; sy <= 1; sy += 2) {
                for (int sz = -1; sz <= 1; sz += 2) {
                    double x = field.origin().x() + sx * (half.x() - standoff);
                    double y = field.origin().y() + sy * (half.y() - standoff);
                    double z = field.origin().z() + sz * (half.z() - standoff);
                    assertTrue(level(shape, x, y, z) <= 1.0 + EPSILON, "hull corner inside the shell");
                }
            }
        }
        assertTrue(shape.radii().x() <= half.x() * ShieldBubbleShape.MAX_GROWTH + EPSILON);
        assertTrue(shape.radii().x() >= half.x(), "never inside the field box a hit is classified on");
        assertEquals(shape.radii().x() / half.x(), shape.radii().z() / half.z(), EPSILON,
                "scaled evenly, so the bubble keeps the hull's proportions");
    }

    @Test
    @DisplayName("every surface point is on the shell")
    void surfacePointsAreOnTheShell() {
        ShieldBubbleShape shape = ShieldBubbleShape.around(field());
        for (double u = -1.0; u <= 1.0; u += 0.25) {
            for (double v = -1.0; v <= 1.0; v += 0.25) {
                ModelPoint p = shape.surface(u, v, 1.0);
                assertEquals(1.0, level(shape, p.x(), p.y(), p.z()), 1.0e-9, u + "," + v);
                ModelVector n = shape.normal(p);
                assertEquals(1.0, Math.sqrt(n.x() * n.x() + n.y() * n.y() + n.z() * n.z()), 1.0e-9);
            }
        }
        assertThrows(IllegalArgumentException.class, () -> shape.surface(0.0, 0.0, 0.0));
    }

    @Test
    @DisplayName("a point projects onto the shell in its own direction")
    void projectKeepsTheDirection() {
        ShieldBubbleShape shape = ShieldBubbleShape.around(field());
        ModelPoint off = new ModelPoint(shape.centre().x() + 3.0, shape.centre().y() + 1.0, shape.centre().z() + 20.0);
        ModelPoint on = shape.project(off);
        assertEquals(1.0, level(shape, on.x(), on.y(), on.z()), 1.0e-9);
        assertEquals(0.0, ShieldBubbleShape.fractionBetween(shape.direction(off), shape.direction(on)), 1.0e-6);
    }

    @Test
    @DisplayName("the way round is 0 at the same place, a half at the side, 1 opposite")
    void fractionsOfTheWayRound() {
        ShieldBubbleShape shape = ShieldBubbleShape.around(field());
        ModelVector bow = shape.direction(shape.surface(0, 0, 1));
        ModelVector stern = shape.direction(shape.surface(0, 0, -1));
        ModelVector starboard = shape.direction(shape.surface(-1, 0, 0));
        assertEquals(0.0, ShieldBubbleShape.fractionBetween(bow, bow), EPSILON);
        assertEquals(1.0, ShieldBubbleShape.fractionBetween(bow, stern), EPSILON);
        assertEquals(0.5, ShieldBubbleShape.fractionBetween(bow, starboard), EPSILON);
    }

    @Test
    @DisplayName("the normal at the middle of a face is that face's axis")
    void normalsAtFaceCentres() {
        ShieldBubbleShape shape = ShieldBubbleShape.around(field());
        ModelVector up = shape.normal(shape.surface(0, 1, 0));
        assertEquals(0.0, up.x(), EPSILON);
        assertEquals(1.0, up.y(), EPSILON);
        assertEquals(0.0, up.z(), EPSILON);
    }

    @Test
    @DisplayName("an outside blast finds the closest shell point, including off-axis on a long ellipsoid")
    void nearestExternalShellPoint() {
        ShieldBubbleShape shape = new ShieldBubbleShape(
                new ModelPoint(28_000_000.0, 20.0, 12_000.0), new ModelVector(4.0, 2.0, 8.0));
        ModelPoint above = new ModelPoint(28_000_000.0, 25.0, 12_000.0);
        assertEquals(new ModelPoint(28_000_000.0, 22.0, 12_000.0),
                shape.nearestSurfaceFromExterior(above).orElseThrow());
        ModelPoint oblique = new ModelPoint(28_000_003.0, 22.0, 12_000.0);
        ModelPoint nearest = shape.nearestSurfaceFromExterior(oblique).orElseThrow();
        assertEquals(1.0, level(shape, nearest.x(), nearest.y(), nearest.z()), 1.0e-9);
        assertTrue(nearest.minus(oblique).length() < shape.project(oblique).minus(oblique).length(),
                "the nearest shell point is closer than a radial projection on a stretched field");
        assertTrue(shape.nearestSurfaceFromExterior(shape.centre()).isEmpty(),
                "a blast born inside a bubble does not meet it on the way out");
    }

    @Test
    @DisplayName("a segment enters the bubble where the ellipsoid really is, and a miss is a miss")
    void segmentsMeetTheEllipsoid() {
        ShieldBubbleShape shape =
                new ShieldBubbleShape(new ModelPoint(10.0, 20.0, 30.0), new ModelVector(4.0, 2.0, 8.0));
        // Straight down the long axis from 20 m off the bow: in at +8 m, out at -8 m.
        double[] span = shape.segmentSpan(new ModelPoint(10.0, 20.0, 50.0), new ModelPoint(10.0, 20.0, 10.0))
                .orElseThrow();
        assertEquals(12.0 / 40.0, span[0], EPSILON);
        assertEquals(28.0 / 40.0, span[1], EPSILON);
        // Over the top, 0.1 m clear of the flattened crown.
        assertTrue(shape.segmentSpan(new ModelPoint(0.0, 22.1, 30.0), new ModelPoint(20.0, 22.1, 30.0)).isEmpty());
        // Starts inside: entry 0, so a shot fired from within a bubble does not meet it on the way out.
        assertEquals(0.0, shape.segmentSpan(new ModelPoint(10.0, 20.0, 30.0), new ModelPoint(10.0, 20.0, 60.0))
                .orElseThrow()[0], EPSILON);
        // Stops short of it.
        assertTrue(shape.segmentSpan(new ModelPoint(10.0, 20.0, 60.0), new ModelPoint(10.0, 20.0, 40.0)).isEmpty());
        assertTrue(shape.contains(new ModelPoint(10.0, 21.9, 30.0)));
        assertTrue(!shape.contains(new ModelPoint(10.0, 22.1, 30.0)));
    }

    @Test
    @DisplayName("a committed anchor carries back out to the point the shot met the bubble")
    void anchorsCarryBackToTheBubble() {
        ShieldFieldGeometry field = field();
        ShieldBubbleShape shape = ShieldBubbleShape.around(field);
        ShieldFeedbackTuning tuning = ShieldFeedbackTuning.defaults();
        // A shot coming in obliquely at the stern, as the server strikes it: half a metre inside the
        // bubble on its path.
        ModelPoint from =
                new ModelPoint(field.origin().x() - 20.0, field.origin().y() + 9.0, field.origin().z() - 90.0);
        ModelPoint to = new ModelPoint(field.origin().x() + 2.0, field.origin().y() + 1.0, field.origin().z());
        double[] span = shape.segmentSpan(from, to).orElseThrow();
        double length = Math.sqrt(Math.pow(to.x() - from.x(), 2) + Math.pow(to.y() - from.y(), 2)
                + Math.pow(to.z() - from.z(), 2));
        double t = span[0] + 0.5 / length;
        ModelPoint entry = new ModelPoint(from.x() + (to.x() - from.x()) * span[0],
                from.y() + (to.y() - from.y()) * span[0], from.z() + (to.z() - from.z()) * span[0]);
        ModelPoint struck = new ModelPoint(from.x() + (to.x() - from.x()) * t, from.y() + (to.y() - from.y()) * t,
                from.z() + (to.z() - from.z()) * t);
        ShieldSurfaceAnchor anchor = ShieldImpactSurface.anchor(field, ShieldRegion.AFT, struck, tuning);
        ModelPoint met = shape.impactPoint(anchor.point(), ShieldRegion.AFT);
        assertEquals(1.0, level(shape, met.x(), met.y(), met.z()), 1.0e-9, "on the bubble");
        double miss = Math.sqrt(Math.pow(met.x() - entry.x(), 2) + Math.pow(met.y() - entry.y(), 2)
                + Math.pow(met.z() - entry.z(), 2));
        assertTrue(miss < 0.6, "within the strike depth of where the beam stopped: " + miss + " m");
    }

    @Test
    @DisplayName("an impact never lights the whole bubble; its fractions must be real")
    void specValidation() {
        ModelPoint at = new ModelPoint(0, 0, 0);
        assertThrows(IllegalArgumentException.class, () -> new ShieldBubbleSpec(ShieldBubbleSpec.Kind.IMPACT,
                ShieldRegion.PORT, at, 0.5, 1.0, 1.0, 0.0, 0.0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new ShieldBubbleSpec(ShieldBubbleSpec.Kind.COLLAPSE,
                ShieldRegion.PORT, at, 1.5, 1.0, 1.0, 0.0, 0.0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new ShieldBubbleSpec(ShieldBubbleSpec.Kind.COLLAPSE,
                ShieldRegion.PORT, at, 0.5, 1.0, Double.NaN, 0.0, 0.0, 0, 0));
        new ShieldBubbleSpec(ShieldBubbleSpec.Kind.COLLAPSE, ShieldRegion.PORT, at, 0.5, 1.0, 1.0, 0.0, 0.0, 0, 0);
    }
}
