package dev.voidcraft.domain.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.MaterialCatalog;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Report-only same-catalog comparison of old component ids and the new hull palette. */
class ProductionHullLookupBenchmarkTest {

    private static volatile long checksum;
    private static final int WARMUP = 200;
    private static final int MEASURED = 1000;
    private static final int REPEATS = 128;

    @Test
    void addedProfilesKeepTheHashCatalogOnTheSamePerLookupPath() {
        MaterialCatalog catalog = ProductionMaterialCatalog.create();
        BlockTypeId[] existing = ids(List.of(
                "power_conduit", "power_breaker", "power_generator", "power_storage",
                "power_consumer", "reactor_core", "shield_emitter", "thruster",
                "main_engine", "reaction_wheel", "bridge_station"));
        BlockTypeId[] hull = ids(List.of(
                "ablative_plate", "slag", "hull_plate", "belt_armor", "spall_liner",
                "structural_rib", "reactive_plate", "grate", "catwalk", "wall_panel",
                "light_strip"));
        assertEquals(existing.length, hull.length);
        Measurement old = measure(catalog, existing);
        Measurement added = measure(catalog, hull);
        System.out.println("issue-134-material-lookup host=" + System.getProperty("os.name")
                + " arch=" + System.getProperty("os.arch")
                + " jvm=" + System.getProperty("java.version")
                + " cpus=" + Runtime.getRuntime().availableProcessors()
                + " warmup=" + WARMUP + " measured=" + MEASURED
                + " lookupsPerBatch=" + existing.length * REPEATS
                + " catalogRows=" + catalog.size()
                + " existingP50Ns=" + old.p50Ns + " existingP95Ns=" + old.p95Ns
                + " hullP50Ns=" + added.p50Ns + " hullP95Ns=" + added.p95Ns
                + " checksum=" + checksum);
    }

    private static BlockTypeId[] ids(List<String> names) {
        return names.stream().map(name -> new BlockTypeId("voidcraft", name))
                .toArray(BlockTypeId[]::new);
    }

    private static Measurement measure(MaterialCatalog catalog, BlockTypeId[] ids) {
        for (int warmup = 0; warmup < WARMUP; warmup++) {
            batch(catalog, ids);
        }
        long[] samples = new long[MEASURED];
        for (int measured = 0; measured < MEASURED; measured++) {
            long start = System.nanoTime();
            batch(catalog, ids);
            samples[measured] = System.nanoTime() - start;
        }
        Arrays.sort(samples);
        return new Measurement(samples[MEASURED / 2], samples[(int) (MEASURED * 0.95)]);
    }

    private static void batch(MaterialCatalog catalog, BlockTypeId[] ids) {
        long sum = 0;
        for (int repeat = 0; repeat < REPEATS; repeat++) {
            for (BlockTypeId id : ids) {
                sum += catalog.profileOf(id).integrity();
            }
        }
        checksum = sum;
    }

    private record Measurement(long p50Ns, long p95Ns) {
    }
}
