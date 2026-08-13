package dev.voidcraft.domain.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.fixture.ProbeExtension;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Microbenchmarks for Issue #9. They assert that indexed lookups beat a linear scan of the same
 * set, pin result sizes so an empty or truncated query cannot pass, and keep a generous wall-clock
 * ceiling so CI stays stable. Absolute ADR-0003 tick budgets remain blocked on reference hardware.
 */
class ComponentRegistryBenchmarkTest {

    private static final int PATROL_COMPONENTS = 150;
    private static final int CAPITAL_COMPONENTS = 1_500;
    private static final int MEGA_COMPONENTS = 6_000;
    private static final long LOOKUP_CEILING_NS = TimeUnit.SECONDS.toNanos(2);

    @Test
    @DisplayName("identity lookups at patrol, capital, and mega counts beat a linear scan")
    void indexedLookupsBeatAScanAtEveryClass() {
        assertIndexedGetBeatsScan(PATROL_COMPONENTS);
        assertIndexedGetBeatsScan(CAPITAL_COMPONENTS);
        assertIndexedGetBeatsScan(MEGA_COMPONENTS);
    }

    @Test
    @DisplayName("capability and spatial queries at mega count return the expected hits in a sane time")
    void megaCapabilityAndSpatialQueriesAreIndexed() {
        ComponentRegistry registry = populate(MEGA_COMPONENTS);
        ShipKey ship = new ShipKey(1L);
        ComponentRecord last = registry.recordsOf(ship).get(MEGA_COMPONENTS - 1);

        for (int i = 0; i < 1_000; i++) {
            registry.get(last.key());
        }
        long start = System.nanoTime();
        for (int i = 0; i < 100_000; i++) {
            registry.get(last.key()).orElseThrow();
        }
        long idNs = System.nanoTime() - start;

        List<ComponentRecord> inspectable = List.of();
        start = System.nanoTime();
        for (int i = 0; i < 1_000; i++) {
            inspectable = registry.byCapability(ship, ProbeTypes.INSPECTABLE);
        }
        long capNs = System.nanoTime() - start;

        BlockRegion region = BlockRegion.between(new BlockCell(100, 0, 0), new BlockCell(116, 0, 0));
        ComponentResult<List<ComponentRecord>> spatial = registry.inRegion(ship, region);
        assertTrue(spatial.isAvailable(), "spatial query must succeed");
        assertEquals(17, spatial.orElseThrow().size());
        start = System.nanoTime();
        for (int i = 0; i < 1_000; i++) {
            ComponentResult<List<ComponentRecord>> result = registry.inRegion(ship, region);
            assertEquals(17, result.orElseThrow().size());
        }
        long spatialNs = System.nanoTime() - start;

        assertTrue(idNs < LOOKUP_CEILING_NS, "id lookup 100k took " + idNs + " ns");
        assertTrue(capNs < LOOKUP_CEILING_NS, "capability 1k took " + capNs + " ns");
        assertTrue(spatialNs < LOOKUP_CEILING_NS, "spatial 1k took " + spatialNs + " ns");
        assertEquals(MEGA_COMPONENTS / 2, inspectable.size());
        System.out.println("issue-9 mega lookups: id100k=" + idNs + "ns cap1k=" + capNs
                + "ns spatial1k=" + spatialNs + "ns inspectable=" + inspectable.size());
    }

    private static void assertIndexedGetBeatsScan(int count) {
        ComponentRegistry registry = populate(count);
        ShipKey ship = new ShipKey(1L);
        List<ComponentRecord> all = registry.recordsOf(ship);
        ComponentRecord target = all.get(all.size() - 1);
        for (int i = 0; i < 1_000; i++) {
            registry.get(target.key());
        }
        long start = System.nanoTime();
        for (int i = 0; i < 20_000; i++) {
            registry.get(target.key()).orElseThrow();
        }
        long indexedNs = System.nanoTime() - start;

        start = System.nanoTime();
        ComponentRecord found = null;
        for (int i = 0; i < 200; i++) {
            found = null;
            for (ComponentRecord record : all) {
                if (record.key().equals(target.key())) {
                    found = record;
                }
            }
        }
        long scanNs = System.nanoTime() - start;
        assertEquals(target, found);
        long indexedPer = indexedNs / 20_000;
        long scanPer = scanNs / 200;
        assertTrue(
                indexedPer < scanPer,
                count + " components: indexed get " + indexedPer + " ns/op, scan " + scanPer + " ns/op");
        assertTrue(indexedNs < LOOKUP_CEILING_NS, count + " indexed 20k took " + indexedNs + " ns");
    }

    private static ComponentRegistry populate(int count) {
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        ShipKey ship = new ShipKey(1L);
        for (int i = 0; i < count; i++) {
            registry.register(
                    ship,
                    i % 2 == 0 ? ProbeTypes.PROBE : ProbeTypes.MARKER,
                    new ComponentPlacement(new BlockCell(i, 0, 0), new ModelVector(1, 0, 0)),
                    new ComponentHealth(10, 10),
                    ComponentOperatingState.OPERATIONAL,
                    i % 2 == 0 ? Optional.of(new ProbeExtension(i)) : Optional.empty(),
                    ComponentCause.FIXTURE,
                    new TickStamp(0L)).orElseThrow();
        }
        return registry;
    }
}
