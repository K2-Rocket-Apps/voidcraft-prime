package dev.voidcraft.domain.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeout;

import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ShieldBubbleBoundsIndexTest {

    @Test
    void denseQueriesReturnOnlyLocalCandidatesWithinATickBudget() {
        DimensionKey overworld = new DimensionKey("minecraft", "overworld");
        DimensionKey nether = new DimensionKey("minecraft", "the_nether");
        int ships = 1_024;
        int queries = 20_000;
        List<ShieldBubbleBoundsIndex.Entry> entries = new ArrayList<>(ships);
        for (int i = 0; i < ships; i++) {
            DimensionKey dimension = i % 2 == 0 ? overworld : nether;
            WorldPoint centre = new WorldPoint((i / 2) * 1_024.0, 0, 0);
            entries.add(new ShieldBubbleBoundsIndex.Entry(
                    new ShipHandle(new ShipKey(i + 1L), ShipEpoch.INITIAL),
                    WorldAabb.around(dimension, centre, 10.0)));
        }

        long buildStart = System.nanoTime();
        ShieldBubbleBoundsIndex index = ShieldBubbleBoundsIndex.of(entries);
        long buildNanos = System.nanoTime() - buildStart;
        long queryStart = System.nanoTime();
        int candidateCount = assertTimeout(Duration.ofSeconds(10), () -> {
            int total = 0;
            for (int i = 0; i < queries; i++) {
                int selected = (i * 37) % ships;
                DimensionKey dimension = selected % 2 == 0 ? overworld : nether;
                WorldPoint centre = new WorldPoint((selected / 2) * 1_024.0, 0, 0);
                List<ShipHandle> candidates = index.intersecting(
                        WorldAabb.around(dimension, centre, 1.0));
                assertEquals(1, candidates.size());
                assertEquals(selected + 1L, candidates.get(0).ship().value());
                total += candidates.size();
            }
            return total;
        });
        long queryNanos = System.nanoTime() - queryStart;

        assertEquals(queries, candidateCount);
        System.out.printf("shield-bubble-index fields=%d queries=%d candidates=%d buildMs=%.3f queryMs=%.3f%n",
                ships, queries, candidateCount, buildNanos / 1_000_000.0, queryNanos / 1_000_000.0);
    }
}
