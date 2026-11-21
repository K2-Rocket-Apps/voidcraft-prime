package dev.voidcraft.domain.collision;

import static dev.voidcraft.domain.collision.EpisodeFixtures.OPEN;
import static dev.voidcraft.domain.collision.EpisodeFixtures.impact;
import static dev.voidcraft.domain.collision.EpisodeFixtures.ontoGround;
import static dev.voidcraft.domain.collision.EpisodeFixtures.pose;
import static dev.voidcraft.domain.collision.EpisodeFixtures.report;
import static dev.voidcraft.domain.collision.EpisodeFixtures.ship;
import static dev.voidcraft.domain.collision.EpisodeFixtures.touching;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.collision.CollisionWitnessTracker.Pose;
import dev.voidcraft.domain.collision.CollisionWitnessTracker.Result;
import dev.voidcraft.model.collision.ContactEpisodeCodec;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.ship.ShipHandle;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Issue #647 section 9: what repeated contacts cost per tick, and what an episode costs in memory and on disk. The
 * numbers are printed for the record (docs/collisions.md quotes a run); the assertions are loose bounds only.
 */
class ContactEpisodeBookCostTest {

    @Test
    void repeatedRestingContactsCostAFewMicrosecondsAnEpisode() {
        for (int ships : new int[] {64, 1_024}) {
            ContactEpisodeBook book = new ContactEpisodeBook(1, java.util.Set.of());
            List<ShipHandle> handles = new ArrayList<>();
            List<Result> landings = new ArrayList<>();
            for (int i = 0; i < ships; i++) {
                ShipHandle handle = ship(1_000 + i);
                handles.add(handle);
                landings.add(impact(ontoGround(handle, 1, 2.0)));
            }
            book.observe(report(landings, List.of()), 1, OPEN, key -> true);
            assertEquals(ships, book.snapshot().open().size());
            int ticks = ships == 64 ? 2_000 : 400;
            long[] nanos = new long[ticks];
            long callback = 3;
            for (int tick = 0; tick < ticks; tick++) {
                List<Result> results = new ArrayList<>(ships * 3);
                List<Pose> poses = new ArrayList<>(ships * 3);
                for (int step = 0; step < 3; step++, callback++) {
                    for (ShipHandle handle : handles) {
                        results.add(touching(handle, Optional.empty(), callback));
                        poses.add(pose(handle, callback, 0, 64, 0));
                    }
                }
                CollisionWitnessTracker.Report report = report(results, poses);
                long started = System.nanoTime();
                book.observe(report, 2 + tick, OPEN, key -> true);
                nanos[tick] = System.nanoTime() - started;
            }
            Arrays.sort(nanos);
            long p50 = nanos[ticks / 2];
            long p95 = nanos[(int) (ticks * 0.95)];
            long max = nanos[ticks - 1];
            System.out.printf(Locale.ROOT, "contact episodes, %d resting contacts x 3 steps a tick: p50 %.3f ms,"
                    + " p95 %.3f ms, max %.3f ms (%.2f us an episode at p95)%n", ships, p50 / 1e6, p95 / 1e6, max / 1e6,
                    p95 / 1e3 / ships);
            assertEquals(ships, book.snapshot().open().size());
            assertTrue(p95 < 50_000_000L, "p95 " + p95 + " ns");
            for (EpisodeRecord episode : book.snapshot().open()) {
                assertEquals(1, episode.pulses());
            }
        }
    }

    @Test
    void anEpisodeCostsUnderOneKilobyteOnDiskAndAFewInMemory() {
        ContactEpisodeBook book = new ContactEpisodeBook(1, java.util.Set.of());
        MemoryMXBean memory = ManagementFactory.getMemoryMXBean();
        System.gc();
        long before = memory.getHeapMemoryUsage().getUsed();
        List<Result> landings = new ArrayList<>();
        for (int i = 0; i < ContactEpisodeBook.MAX_OPEN; i++) {
            landings.add(impact(ontoGround(ship(5_000 + i), 1, 2.0)));
        }
        book.observe(report(landings, List.of()), 1, OPEN, key -> true);
        landings = null;
        System.gc();
        long after = memory.getHeapMemoryUsage().getUsed();
        int bytes = ContactEpisodeCodec.encode(book.snapshot().open().get(0).id().a(),
                List.of(book.snapshot().open().get(0))).length;
        System.out.printf(Locale.ROOT, "contact episodes: %d bytes on disk for one episode's shard; about %d bytes of"
                + " heap an episode with %d open (book and snapshot)%n", bytes,
                Math.max(0, after - before) / ContactEpisodeBook.MAX_OPEN, ContactEpisodeBook.MAX_OPEN);
        assertTrue(bytes < 1_024, bytes + " bytes");
        assertEquals(ContactEpisodeBook.MAX_OPEN, book.snapshot().open().size());
    }
}
