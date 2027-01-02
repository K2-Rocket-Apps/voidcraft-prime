package dev.voidcraft.client.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import java.util.function.IntToDoubleFunction;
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

    @Test
    void ribsMeetWithoutAStepInLightOrWidth() {
        ThrusterTrailHistory history = flown(60, tick -> tick < 30 ? 0.4 : 1.0);
        var ribs = ThrusterWakeGeometry.ribs(history.snapshot(60).get(0), 60.5, new Vector3d(0, 20, 0));
        assertTrue(ribs.size() > 50);
        for (int i = 1; i < ribs.size(); i++) {
            assertTrue(ribs.get(i).joins());
            assertTrue(ribs.get(i).run() > ribs.get(i - 1).run());
            assertTrue(ribs.get(i).age() < ribs.get(i - 1).age());
            assertEquals(ribs.get(i - 1).strength(), ribs.get(i).strength(), 0.35, "no hard step at " + i);
        }
    }

    @Test
    void aStreakStartsUnderItsFlameAndEndsSoftly() {
        ThrusterTrailHistory history = flown(60, tick -> 1.0);
        var trail = history.snapshot(60).get(0);
        var ribs = ThrusterWakeGeometry.ribs(trail, 60, new Vector3d(60, 20, 0));
        double head = ribs.get(ribs.size() - 1).run();
        assertEquals(0.0, ribs.get(0).strength(), 1e-9, "its far end");
        assertEquals(0.0, ribs.get(ribs.size() - 1).strength(), 1e-9, "the flame owns the nozzle");
        assertTrue(ribs.stream().filter(rib -> head - rib.run() > trail.kind().flame()
                && rib.run() > trail.kind().flame()).allMatch(rib -> rib.strength() > 0.9),
                "where the flame ends the streak is there");
    }

    @Test
    void theNewestRibIsWhereTheNozzleIsNowThoughNoPointIsDueYet() {
        ThrusterTrailHistory history = flown(61, tick -> 1.0);
        var points = history.snapshot(61).get(0).points();
        assertEquals(61.0, points.get(points.size() - 1).x(), 1e-9);
        assertEquals(61.0, points.get(points.size() - 1).run(), 1e-9);
    }

    @Test
    void thePatternAlongAStreakStaysWhereItWasLaid() {
        ThrusterTrailHistory history = flown(150, tick -> 1.0);
        for (var point : history.snapshot(150).get(0).points()) {
            assertEquals(point.x(), point.run(), 1e-9, "metres flown, though the first points are long gone");
        }
    }

    private static ThrusterTrailHistory flown(int ticks, IntToDoubleFunction thrust) {
        ThrusterTrailHistory history = new ThrusterTrailHistory();
        for (int tick = 0; tick <= ticks; tick++) {
            var burn = ActuatorPlumeSample.of(
                    ModelPoint.ORIGIN,
                    new ModelVector(1, 0, 0), ActuatorClass.MAIN_ENGINE,
                    thrust.applyAsDouble(tick), false);
            history.advance(tick, List.of(new ThrusterTrailHistory.Source(7,
                    ModelPoint.ORIGIN, burn,
                    new ThrusterTrailHistory.WorldPoint(tick, 0, 0))));
        }
        return history;
    }
}
