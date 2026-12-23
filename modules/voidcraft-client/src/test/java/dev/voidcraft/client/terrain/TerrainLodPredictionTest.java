package dev.voidcraft.client.terrain;

import dev.voidcraft.client.terrain.TerrainFlightPrediction.Point;
import dev.voidcraft.client.terrain.TerrainLodPlan.Tile;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerrainLodPredictionTest {
    private static final Point EYE = new Point(20, 1000, 20);
    private static final long SAMPLE = TerrainFlightPrediction.SAMPLE_NS;

    @Test
    void stationaryAndWalkingDoNotQueueSpeculation() {
        var prediction = new TerrainFlightPrediction();
        prediction.sample(SAMPLE, 1, EYE, null);
        prediction.sample(2 * SAMPLE, 1, new Point(21, 1000, 20), null);

        assertEquals(Point.ZERO, prediction.lead(0.5));
        assertTrue(TerrainFlightPrediction.prefetch(EYE, prediction.lead(0.5), 1536, 1536, Set.of()).isEmpty());
    }

    @Test
    void accelerationAndServiceDelayExtendLookaheadWithinTheExtremeSpeedCap() {
        var prediction = new TerrainFlightPrediction();
        prediction.sample(SAMPLE, 3, EYE, new Point(90, 0, 0));
        prediction.sample(2 * SAMPLE, 3, new Point(37, 1000, 20), new Point(135, 50, 0));

        Point fastWorker = prediction.lead(0.01);
        Point slowWorker = prediction.lead(0.6);
        assertTrue(fastWorker.x() > 0 && fastWorker.y() > 0);
        assertTrue(slowWorker.x() > fastWorker.x() * 2);

        prediction.sample(3 * SAMPLE, 3, new Point(50, 1000, 20), new Point(4000, 2000, 0));
        assertEquals(TerrainFlightPrediction.MAX_LEAD, prediction.lead(2).length(), 1e-6);
    }

    @Test
    void eastboundAndWestboundForecastsDropObsoleteRootsAtEitherVanillaDistance() {
        for (int vanilla : new int[] {8, 11}) {
            Set<Tile> current = new HashSet<>(TerrainLodPlan.around(1, 1, vanilla, 96, 32).requests());
            var prediction = new TerrainFlightPrediction();
            prediction.sample(SAMPLE, 1, EYE, null);
            prediction.sample(2 * SAMPLE, 1, EYE, new Point(600, 0, 0));
            var east = TerrainFlightPrediction.prefetch(EYE, prediction.lead(0.5), 1536, 1536, current);
            prediction.sample(3 * SAMPLE, 1, EYE, new Point(-600, 0, 0));
            var west = TerrainFlightPrediction.prefetch(EYE, prediction.lead(0.5), 1536, 1536, current);

            assertFalse(east.isEmpty());
            assertFalse(west.isEmpty());
            assertTrue(east.size() <= TerrainFlightPrediction.MAX_PREFETCH);
            assertTrue(east.stream().allMatch(
                    tile -> tile.coverage() && tile.x() > EYE.x() && !current.contains(tile)));
            assertTrue(west.stream().allMatch(tile -> tile.coverage() && tile.x() < EYE.x() && !east.contains(tile)));
        }
    }

    @Test
    void climbsPrepareAnExpansionAndDescentsKeepPlanningInsideTheFutureView() {
        var current = new HashSet<>(TerrainLodPlan.around(1, 1, 8, 80, 32).requests());
        Point climb = new Point(0, 500, 0);
        var higher = TerrainFlightPrediction.prefetch(EYE, climb, 1280, 1792, current);
        assertFalse(higher.isEmpty());
        assertTrue(higher.stream().allMatch(tile -> !current.contains(tile)));
        assertTrue(TerrainFlightPrediction.prefetch(EYE, new Point(0, -500, 0),
                1280, 1024, current).isEmpty());
    }

    @Test
    void fastTravelPrefetchesRootsPassedBeforeTheDestination() {
        Point eye = new Point(300, 1000, 40);
        Point lead = new Point(1024, 0, 0);
        var passed = new Tile(512, 0, 512, true);
        var current = Set.of(new Tile(0, 0, 512, true));
        assertTrue(TerrainFlightPrediction.prefetch(eye, lead, 176, 176, current).contains(passed));
    }

    @Test
    void teleportsMountChangesAndLongGapsClearHistory() {
        var prediction = new TerrainFlightPrediction();
        prediction.sample(SAMPLE, 1, EYE, null);
        prediction.sample(2 * SAMPLE, 1, new Point(60, 1000, 20), new Point(300, 0, 0));
        assertTrue(prediction.lead(0.3).x() > 0);

        Point destination = new Point(20_000, 1000, 20);
        assertTrue(prediction.sample(3 * SAMPLE, 1, destination, new Point(300, 0, 0)));
        assertEquals(Point.ZERO, prediction.lead(0.3));
        assertTrue(prediction.sample(4 * SAMPLE, 2, destination, null));
        assertTrue(prediction.sample(20 * SAMPLE, 2, destination, null));
        assertTrue(prediction.sample(21 * SAMPLE, 2, new Point(Double.NaN, 0, 0), null));
        prediction.reset();
        assertEquals(Point.ZERO, prediction.lead(0.3));
    }

    @Test
    void aKnownExtremeSpeedRemainsPlausibleAfterAStalledFrame() {
        var prediction = new TerrainFlightPrediction();
        Point velocity = new Point(2400, 0, 0);
        prediction.sample(SAMPLE, 1, EYE, velocity);
        assertFalse(prediction.sample(2 * SAMPLE, 1, new Point(320, 1000, 20), velocity));
        assertTrue(prediction.sample(12 * SAMPLE, 1, new Point(3320, 1000, 20), velocity));
        assertEquals(Point.ZERO, prediction.lead(0.3));
        assertFalse(prediction.sample(13 * SAMPLE, 1, new Point(3620, 1000, 20), velocity));
        assertEquals(TerrainFlightPrediction.MAX_LEAD, prediction.lead(0.3).length(), 1e-6);
    }
}
