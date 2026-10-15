package dev.voidcraft.adapter.vs.client.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.propulsion.ActuatorClass;
import java.util.List;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class ThrusterTrailGeometryTest {

    @Test
    void depositedWakeFadesInAfterTheHotNozzleArea() {
        var trail = new ThrusterTrailHistory.Trail(1, ActuatorClass.MAIN_ENGINE, false,
                List.of(new ThrusterTrailHistory.Point(0, 0, 0, 10, 1),
                        new ThrusterTrailHistory.Point(5, 0, 0, 12, 1)));
        var fresh = ThrusterWakeGeometry.build(trail, 12, ThrusterPlumeGeometry.ORIGIN);
        assertTrue(fresh.stream().allMatch(q -> q.alphaA() == 0 && q.alphaB() == 0));
        var older = ThrusterWakeGeometry.build(trail, 30, ThrusterPlumeGeometry.ORIGIN);
        assertTrue(older.stream().anyMatch(q -> q.alphaA() > 0.1 && q.alphaB() > 0.1));
    }

    @Test
    void reversingAlongTheSameLineKeepsEveryWakeVertexFinite() {
        var trail = new ThrusterTrailHistory.Trail(1, ActuatorClass.MAIN_ENGINE, false,
                List.of(new ThrusterTrailHistory.Point(0, 0, 0, 0, 1),
                        new ThrusterTrailHistory.Point(10, 0, 0, 2, 1),
                        new ThrusterTrailHistory.Point(0, 0, 0, 4, 1)));
        var quads = ThrusterWakeGeometry.build(trail, 4, new Vector3d(0, 0, 10));
        assertEquals(8, quads.size());
        for (var quad : quads) {
            for (var corner : List.of(quad.a(), quad.b(), quad.c(), quad.d())) {
                assertTrue(corner.isFinite(), "a reversal must not normalize a zero tangent");
            }
        }
    }

    @Test
    void aTurningWakeUsesItsDepositedWorldPathAndCameraRelativeCoordinates() {
        double far = 400_000.0;
        var trail = new ThrusterTrailHistory.Trail(1, ActuatorClass.MAIN_ENGINE, false,
                List.of(new ThrusterTrailHistory.Point(far, 0, 0, 1, 1),
                        new ThrusterTrailHistory.Point(far + 5, 0, 0, 2, 1),
                        new ThrusterTrailHistory.Point(far + 5, 0, 5, 3, 1)));

        var quads = ThrusterWakeGeometry.build(trail, 15, new Vector3d(far, 0, 0));

        assertEquals(8, quads.size());
        assertTrue(quads.stream().allMatch(quad -> quad.a().length() < 32));
        assertTrue(quads.get(0).a().x < quads.get(4).a().x);
        assertTrue(quads.get(0).alphaA() > 0);
    }

    @Test
    void oldWakeHasNoVisibleGeometryAfterItsBoundedAge() {
        var trail = new ThrusterTrailHistory.Trail(1, ActuatorClass.MAIN_ENGINE, false,
                List.of(new ThrusterTrailHistory.Point(0, 0, 0, 0, 1),
                        new ThrusterTrailHistory.Point(5, 0, 0, 1, 1)));
        assertTrue(ThrusterWakeGeometry.build(trail,
                ThrusterTrailHistory.MAX_AGE_TICKS + 1,
                ThrusterPlumeGeometry.ORIGIN).isEmpty());
    }

    @Test
    void smoothCurveKeepsItsMiddleBetweenDepositedCorners() {
        var trail = new ThrusterTrailHistory.Trail(1, ActuatorClass.MAIN_ENGINE, false,
                List.of(new ThrusterTrailHistory.Point(0, 0, 0, 0, 1),
                        new ThrusterTrailHistory.Point(10, 0, 0, 2, 1),
                        new ThrusterTrailHistory.Point(10, 0, 10, 4, 1),
                        new ThrusterTrailHistory.Point(20, 0, 10, 6, 1)));

        var quads = ThrusterWakeGeometry.build(trail, 6, ThrusterPlumeGeometry.ORIGIN);

        assertEquals(12, quads.size());
        var bend = quads.get(4);
        double centreX = (bend.b().x + bend.c().x) * 0.5;
        double centreZ = (bend.b().z + bend.c().z) * 0.5;
        assertTrue(centreX > 9 && centreX < 12);
        assertTrue(centreZ > 0 && centreZ <= 5);
    }

    @Test
    void brokenJoinsAndStationarySpanDoNotCreateAStreak() {
        var trail = new ThrusterTrailHistory.Trail(1, ActuatorClass.MAIN_ENGINE, false,
                List.of(new ThrusterTrailHistory.Point(0, 0, 0, 0, 1),
                        new ThrusterTrailHistory.Point(0, 0, 0, 2, 1),
                        new ThrusterTrailHistory.Point(30, 0, 0, 4, 1, false),
                        new ThrusterTrailHistory.Point(35, 0, 0, 6, 1)));
        assertEquals(4, ThrusterWakeGeometry.build(trail, 6,
                ThrusterPlumeGeometry.ORIGIN).size());
    }

    @Test
    void speedAndAgeFadeAThinCoreInsideAnAiryHaze() {
        var fast = new ThrusterTrailHistory.Trail(1, ActuatorClass.MAIN_ENGINE, false,
                List.of(new ThrusterTrailHistory.Point(0, 0, 0, 0, 1),
                        new ThrusterTrailHistory.Point(10, 0, 0, 2, 1)));
        var slow = new ThrusterTrailHistory.Trail(1, ActuatorClass.MAIN_ENGINE, false,
                List.of(new ThrusterTrailHistory.Point(0, 0, 0, 0, 1),
                        new ThrusterTrailHistory.Point(1, 0, 0, 2, 1)));

        var bright = ThrusterWakeGeometry.build(fast, 14, ThrusterPlumeGeometry.ORIGIN);
        var dim = ThrusterWakeGeometry.build(slow, 14, ThrusterPlumeGeometry.ORIGIN);
        assertEquals(4, bright.size());
        assertEquals(4, dim.size());
        assertTrue(bright.get(0).alphaB() > bright.get(0).alphaA(), "old tail is airy");
        assertTrue(bright.get(1).alphaB() > dim.get(1).alphaB(), "motion scales light");
        assertTrue(bright.get(0).a().distance(bright.get(0).d())
                > bright.get(1).a().distance(bright.get(1).d()), "core is thinner");
        assertTrue(ThrusterWakeGeometry.build(fast, 80,
                ThrusterPlumeGeometry.ORIGIN).get(1).alphaB() < bright.get(1).alphaB());
    }

    @Test
    void segmentsOutsideTheInterestWindowDoNotDraw() {
        var trail = new ThrusterTrailHistory.Trail(1, ActuatorClass.MAIN_ENGINE, false,
                List.of(new ThrusterTrailHistory.Point(193, 0, 0, 0, 1),
                        new ThrusterTrailHistory.Point(198, 0, 0, 2, 1)));
        assertTrue(ThrusterWakeGeometry.build(trail, 2,
                ThrusterPlumeGeometry.ORIGIN).isEmpty());
    }
}
