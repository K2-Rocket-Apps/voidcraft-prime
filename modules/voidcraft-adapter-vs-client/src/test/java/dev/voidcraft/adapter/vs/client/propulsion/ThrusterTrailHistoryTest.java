package dev.voidcraft.adapter.vs.client.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import org.junit.jupiter.api.Test;

class ThrusterTrailHistoryTest {

    private static final ActuatorPlumeSample BURN = ActuatorPlumeSample.of(
            ModelPoint.ORIGIN, new ModelVector(0, 0, 1), ActuatorClass.MAIN_ENGINE, 1, false);

    @Test
    void movingAndTurningLeaveFixedWorldPointsThatFadeAfterTheBurnEnds() {
        ThrusterTrailHistory history = new ThrusterTrailHistory();
        history.advance(1, List.of(source(0, 0)));
        history.advance(2, List.of(source(4, 0)));
        history.advance(3, List.of(source(8, 4)));

        var points = history.snapshot(3).get(0).points();
        assertEquals(3, points.size());
        assertEquals(0, points.get(0).x());
        assertEquals(4, points.get(1).x());
        assertEquals(4, points.get(2).z());

        history.advance(4, List.of());
        assertEquals(3, history.snapshot(4).get(0).points().size());
        assertTrue(history.snapshot(4 + ThrusterTrailHistory.MAX_AGE_TICKS).isEmpty());
    }

    @Test
    void stationaryNozzleNeverManufacturesAStreak() {
        ThrusterTrailHistory history = new ThrusterTrailHistory();
        for (int tick = 1; tick <= 20; tick++) {
            history.advance(tick, List.of(source(0, 0)));
        }
        assertEquals(1, history.snapshot(20).get(0).points().size());
    }

    @Test
    void reburningDoesNotConnectAcrossAnIntervalWithoutThrust() {
        ThrusterTrailHistory history = new ThrusterTrailHistory();
        history.advance(1, List.of(source(0, 0)));
        history.advance(2, List.of(source(4, 0)));
        for (int tick = 3; tick <= 8; tick++) {
            history.advance(tick, List.of());
        }
        history.advance(9, List.of(source(30, 0)));
        history.advance(10, List.of(source(34, 0)));
        var quads = ThrusterWakeGeometry.build(history.snapshot(10).get(0),
                10, ThrusterPlumeGeometry.ORIGIN);
        assertEquals(8, quads.size(), "only the two real burning spans contribute");
    }

    @Test
    void teleportAndMissingTransformBreakThePath() {
        ThrusterTrailHistory history = new ThrusterTrailHistory();
        history.advance(1, List.of(source(0, 0)));
        history.advance(2, List.of(source(4, 0)));
        history.advance(3, List.of(source(400, 0)));
        assertEquals(1, history.snapshot(3).get(0).points().size());
        history.forgetShip(7);
        assertTrue(history.snapshot(3).isEmpty());
    }

    @Test
    void pointAndTrackCapsHoldUnderAWholeFleet() {
        ThrusterTrailHistory history = new ThrusterTrailHistory();
        for (int tick = 0; tick < 100; tick++) {
            var sources = new java.util.ArrayList<ThrusterTrailHistory.Source>();
            for (int ship = 0; ship < 100; ship++) {
                sources.add(new ThrusterTrailHistory.Source(ship, ModelPoint.ORIGIN, BURN,
                        new ThrusterTrailHistory.WorldPoint(tick, 0, ship)));
            }
            history.advance(tick, sources);
        }
        assertTrue(history.snapshot(99).size() <= ThrusterTrailHistory.MAX_TRACKS);
        assertTrue(history.snapshot(99).stream().allMatch(
                track -> track.points().size() <= ThrusterTrailHistory.MAX_POINTS_PER_TRACK));
        assertEquals(ThrusterTrailHistory.MAX_TRACKS
                        * (ThrusterTrailHistory.MAX_POINTS_PER_TRACK - 1) * 4,
                ThrusterTrailHistory.MAX_TRAIL_QUADS);
    }

    @Test
    void aLongBurnKeepsAtLeastFiveSecondsOfWorldPositionsWithinPointCap() {
        ThrusterTrailHistory history = new ThrusterTrailHistory();
        for (int tick = 0; tick <= 110; tick++) {
            history.advance(tick, List.of(source(tick, 0)));
        }

        var points = history.snapshot(110).get(0).points();
        assertTrue(points.size() <= ThrusterTrailHistory.MAX_POINTS_PER_TRACK);
        assertTrue(points.get(0).tick() <= 10, "the oldest retained point is five seconds old");
        assertEquals(110, points.get(points.size() - 1).tick());
        assertTrue(points.stream().allMatch(point -> point.x() == point.tick()));
    }

    @Test
    void samplingDoesNotTreatTwoFastOrdinaryStepsAsOneTeleport() {
        ThrusterTrailHistory history = new ThrusterTrailHistory();
        for (int tick = 0; tick <= 5; tick++) {
            history.advance(tick, List.of(source(tick * 30, 0)));
        }
        var points = history.snapshot(5).get(0).points();
        assertTrue(points.size() >= 4);
        assertEquals(0, points.get(0).x());
        assertTrue(points.stream().skip(1).allMatch(ThrusterTrailHistory.Point::joinsPrevious));
    }

    private static ThrusterTrailHistory.Source source(double x, double z) {
        return new ThrusterTrailHistory.Source(7, ModelPoint.ORIGIN, BURN,
                new ThrusterTrailHistory.WorldPoint(x, 0, z));
    }
}
