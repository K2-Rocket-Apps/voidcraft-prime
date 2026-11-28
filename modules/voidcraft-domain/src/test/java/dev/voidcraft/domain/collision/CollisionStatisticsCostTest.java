package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** A paired in-process sample of counter overhead on 64 resting contacts, not a whole-server benchmark. */
class CollisionStatisticsCostTest {
    @Test
    void reportCounterCostIsMeasuredBesideTheEpisodeBook() {
        var plain = new ContactEpisodeBook(1, java.util.Set.of());
        var counted = new ContactEpisodeBook(2, java.util.Set.of());
        var stats = new CollisionStatistics();
        var handles = new ArrayList<dev.voidcraft.model.ship.ShipHandle>();
        var landings = new ArrayList<CollisionWitnessTracker.Result>();
        for (int i = 0; i < 64; i++) {
            var ship = EpisodeFixtures.ship(1_000 + i);
            handles.add(ship);
            landings.add(EpisodeFixtures.impact(EpisodeFixtures.ontoGround(ship, 1, 2)));
        }
        var opening = EpisodeFixtures.report(landings, List.of());
        plain.observe(opening, 1, EpisodeFixtures.OPEN, ship -> true);
        counted.observe(opening, 1, EpisodeFixtures.OPEN, ship -> true);
        long[] plainNanos = new long[400];
        long[] countedNanos = new long[400];
        for (int tick = 0; tick < 600; tick++) {
            var results = new ArrayList<CollisionWitnessTracker.Result>();
            var poses = new ArrayList<CollisionWitnessTracker.Pose>();
            long callback = 3 + tick;
            for (var ship : handles) {
                results.add(EpisodeFixtures.touching(ship, Optional.empty(), callback));
                poses.add(EpisodeFixtures.pose(ship, callback, 0, 64, 0));
            }
            var report = EpisodeFixtures.report(results, poses);
            long start = System.nanoTime();
            long middle;
            long end;
            if (tick % 2 == 0) {
                plain.observe(report, tick + 2L, EpisodeFixtures.OPEN, ship -> true);
                middle = System.nanoTime();
                stats.report(report);
                counted.observe(report, tick + 2L, EpisodeFixtures.OPEN, ship -> true);
                end = System.nanoTime();
            } else {
                stats.report(report);
                counted.observe(report, tick + 2L, EpisodeFixtures.OPEN, ship -> true);
                middle = System.nanoTime();
                plain.observe(report, tick + 2L, EpisodeFixtures.OPEN, ship -> true);
                end = System.nanoTime();
            }
            if (tick >= 200) {
                plainNanos[tick - 200] = tick % 2 == 0 ? middle - start : end - middle;
                countedNanos[tick - 200] = tick % 2 == 0 ? end - middle : middle - start;
            }
        }
        Arrays.sort(plainNanos);
        Arrays.sort(countedNanos);
        System.out.printf(Locale.ROOT, "collision counters, 64 resting contacts: book p50=%.3f p95=%.3f ms; "
                + "book+report counters p50=%.3f p95=%.3f ms (400 paired ticks, in process)%n",
                plainNanos[200] / 1e6, plainNanos[380] / 1e6, countedNanos[200] / 1e6,
                countedNanos[380] / 1e6);
        assertEquals(64, counted.snapshot().open().size());
        assertEquals(0, stats.snapshot().patches(), "resting contacts carry no validated impact witness");
    }
}
