package dev.voidcraft.domain.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Which dormant hulls near a viewer have their saved shape held. Before this, more of them than the cache held were
 * read from disk, evicted and read again every second, forever.
 */
class FarHullDormantPickTest {

    private static List<FarHullDormantPick.Near> ring(int count, double distance) {
        List<FarHullDormantPick.Near> near = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            near.add(new FarHullDormantPick.Near(i, distance + i, 20));
        }
        return near;
    }

    @Test
    void whenAllFitAllAreHeld() {
        Set<Long> held = new HashSet<>();
        for (int pass = 0; pass < 10; pass++) {
            held = FarHullDormantPick.pick(ring(10, 1_000), held, 64, 64);
        }
        assertEquals(10, held.size());
    }

    @Test
    void moreThanFitNeverChurns() {
        List<FarHullDormantPick.Near> near = ring(200, 1_000);
        Set<Long> held = new HashSet<>();
        Set<Long> reads = new HashSet<>();
        int readCount = 0;
        for (int pass = 0; pass < 100; pass++) {
            Set<Long> next = FarHullDormantPick.pick(near, held, 64, 8);
            for (long id : next) {
                if (!held.contains(id)) {
                    readCount++;
                    reads.add(id);
                }
            }
            assertTrue(next.size() <= 64, "bounded: " + next.size());
            held = next;
        }
        // Red with the old cache: 200 near hulls and 64 places meant a read of every hull every pass.
        assertEquals(64, held.size());
        assertEquals(64, readCount, "each held hull read once");
        assertEquals(reads, held);
    }

    @Test
    void theNearestAndBiggestAreChosen() {
        List<FarHullDormantPick.Near> near = new ArrayList<>(ring(100, 5_000));
        near.add(new FarHullDormantPick.Near(1_000, 600, 20)); // near
        near.add(new FarHullDormantPick.Near(1_001, 8_000, 400)); // far off, but a capital hull
        Set<Long> held = FarHullDormantPick.pick(near, Set.of(), 4, 64);
        assertTrue(held.contains(1_000L), "the nearest: " + held);
        assertTrue(held.contains(1_001L), "the biggest in the sky: " + held);
    }

    @Test
    void aHeldHullGivesWayOnlyToOneClearlyBetter() {
        Set<Long> held = FarHullDormantPick.pick(List.of(new FarHullDormantPick.Near(1, 1_000, 20),
                new FarHullDormantPick.Near(2, 1_100, 20)), Set.of(), 2, 64);
        assertEquals(Set.of(1L, 2L), held);
        // A newcomer a little nearer does not evict a held one: stick with what is held.
        Set<Long> sticky = FarHullDormantPick.pick(List.of(new FarHullDormantPick.Near(1, 1_000, 20),
                new FarHullDormantPick.Near(2, 1_100, 20), new FarHullDormantPick.Near(3, 900, 20)), held, 2, 64);
        assertEquals(Set.of(1L, 2L), sticky);
        // One several times nearer does.
        Set<Long> better = FarHullDormantPick.pick(List.of(new FarHullDormantPick.Near(1, 1_000, 20),
                new FarHullDormantPick.Near(2, 1_100, 20), new FarHullDormantPick.Near(3, 200, 20)), held, 2, 64);
        assertEquals(Set.of(1L, 3L), better);
    }

    @Test
    void aHullThatLeftReachIsLetGo() {
        Set<Long> held = FarHullDormantPick.pick(ring(3, 1_000), Set.of(), 64, 64);
        Set<Long> after = FarHullDormantPick.pick(ring(2, 1_000), held, 64, 64);
        assertEquals(Set.of(0L, 1L), after);
    }

    @Test
    void newReadsArePacedAPass() {
        Set<Long> held = FarHullDormantPick.pick(ring(64, 1_000), Set.of(), 64, 8);
        // Red without the pace: a viewer arriving among 64 hulls queued 64 file reads at once.
        assertEquals(8, held.size());
        held = FarHullDormantPick.pick(ring(64, 1_000), held, 64, 8);
        assertEquals(16, held.size());
    }
}
