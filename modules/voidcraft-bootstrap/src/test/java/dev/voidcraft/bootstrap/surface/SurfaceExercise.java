package dev.voidcraft.bootstrap.surface;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.ship.surface.HullSurfaceIndex;
import dev.voidcraft.domain.ship.surface.SurfaceCellState;
import dev.voidcraft.domain.ship.surface.SurfaceFreshness;
import dev.voidcraft.domain.ship.surface.SurfaceQuery;
import dev.voidcraft.domain.ship.surface.SurfaceStatus;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Issue #661's acceptance on one real hull: a 16-cube box at her bow, her outboard tip and her keel, each first asked
 * for cold (focused reads until the answer is usable), then cell for cell against the brute-force reference once she
 * is read through; one exterior cell crushed and the cell behind it exterior on the next query with one section read;
 * and her measurements printed as {@code SURFACE} lines.
 */
final class SurfaceExercise {

    private SurfaceExercise() {
    }

    static void run(SurfaceFixture fixture, int maxTicks) {
        Map<String, BlockRegion> boxes = new LinkedHashMap<>();
        boxes.put("bow", SurfaceFixture.boxAround(fixture.extreme(2, 1)));
        boxes.put("tip", SurfaceFixture.boxAround(fixture.extreme(0, 1)));
        boxes.put("keel", SurfaceFixture.boxAround(fixture.extreme(1, -1)));
        System.out.printf(Locale.ROOT, "SURFACE %s extent=%s padded=%d blocks=%d%n", fixture.name, fixture.extent,
                fixture.padded(), fixture.source.blockCount());

        fixture.port.warm();

        // Cold: how soon a focused demand gives a usable answer at each box. The port's sections are built
        // beforehand, so the times below are the index's own work plus a cache lookup per read.
        for (Map.Entry<String, BlockRegion> box : boxes.entrySet()) {
            fixture.freshIndex();
            long reads = fixture.port.reads;
            long nanos = 0;
            long maxTick = 0;
            int ticks = 0;
            SurfaceQuery answer = null;
            while (ticks < maxTicks) {
                fixture.index.demand(fixture.key, box.getValue(), fixture.now());
                long before = fixture.port.reads;
                long began = System.nanoTime();
                fixture.index.tick(fixture.now());
                long spent = System.nanoTime() - began;
                assertTrue(fixture.port.reads - before <= HullSurfaceIndex.SECTIONS_PER_TICK,
                        fixture.name + ": reads within the tick's budget");
                nanos += spent;
                maxTick = Math.max(maxTick, spent);
                ticks++;
                answer = fixture.query(box.getValue());
                if (answer.usable()) {
                    break;
                }
            }
            assertTrue(answer != null && answer.usable(), fixture.name + " " + box.getKey() + ": no usable answer");
            SurfaceStatus status = fixture.index.status(fixture.key).orElseThrow();
            System.out.printf(Locale.ROOT,
                    "SURFACE %s first-usable %s ticks=%d sections=%d/%d work=%.2fms maxTick=%.2fms bytes=%d%n",
                    fixture.name, box.getKey(), ticks, fixture.port.reads - reads, status.boxSections(),
                    nanos / 1e6, maxTick / 1e6, status.bytes());
            fixture.assertMatches(box.getKey() + " (first usable)", box.getValue());
        }

        // Whole: read her through, then every box cell for cell.
        fixture.freshIndex();
        long reads = fixture.port.reads;
        long began = System.nanoTime();
        int ticks = fixture.buildWhole(maxTicks * 4);
        long whole = System.nanoTime() - began;
        SurfaceStatus status = fixture.index.status(fixture.key).orElseThrow();
        int exterior = 0;
        for (Map.Entry<String, BlockRegion> box : boxes.entrySet()) {
            exterior += fixture.assertMatches(box.getKey(), box.getValue());
        }
        assertTrue(exterior > 0, fixture.name + ": the boxes hold her skin");
        System.out.printf(Locale.ROOT,
                "SURFACE %s whole ticks=%d sections=%d box=%d nodes=%d bytes=%d (%.1f MiB) work=%.1fms "
                        + "maxTick=%.2fms perSection=%.1fus%n",
                fixture.name, ticks, fixture.port.reads - reads, status.boxSections(), status.airNodes(),
                status.bytes(), status.bytes() / 1048576.0, whole / 1e6, status.maxTickNanos() / 1e6,
                whole / 1e3 / Math.max(1, fixture.port.reads - reads));

        // Query cost.
        long[] samples = new long[600];
        BlockRegion[] all = boxes.values().toArray(new BlockRegion[0]);
        for (int i = 0; i < samples.length; i++) {
            long t0 = System.nanoTime();
            fixture.query(all[i % all.length]);
            samples[i] = System.nanoTime() - t0;
        }
        System.out.printf(Locale.ROOT, "SURFACE %s query16 p50=%.1fus p95=%.1fus max=%.1fus%n", fixture.name,
                SurfaceFixture.percentile(samples, 0.50) / 1e3, SurfaceFixture.percentile(samples, 0.95) / 1e3,
                SurfaceFixture.percentile(samples, 1.0) / 1e3);

        // Settled: nothing changes, nothing is read.
        long settled = fixture.port.reads;
        for (int i = 0; i < 40; i++) {
            fixture.index.demand(fixture.key, fixture.now());
            fixture.index.tick(fixture.now());
        }
        assertEquals(settled, fixture.port.reads, fixture.name + ": a settled hull costs no reads");

        // Crush one exterior cell with an enclosed cell behind it: the cell behind reads exterior next query.
        BlockRegion bow = boxes.get("bow");
        BlockCell[] pair = crushable(fixture, bow);
        if (pair == null) {
            bow = boxes.get("keel");
            pair = crushable(fixture, bow);
        }
        assertTrue(pair != null, fixture.name + ": an exterior cell with an enclosed cell behind it");
        SurfaceStatus before = fixture.index.status(fixture.key).orElseThrow();
        long beforeCrush = fixture.port.reads;
        fixture.remove(pair[0]);
        assertEquals(SurfaceFreshness.STALE, fixture.query(bow).freshness());
        long t0 = System.nanoTime();
        fixture.index.tick(fixture.now());
        long crushTick = System.nanoTime() - t0;
        SurfaceQuery after = fixture.query(bow);
        assertEquals(SurfaceFreshness.CURRENT, after.freshness());
        assertEquals(SurfaceCellState.EMPTY, after.state(pair[0]));
        assertEquals(SurfaceCellState.EXTERIOR, after.state(pair[1]), fixture.name + ": the cell behind is exposed");
        assertEquals(1, fixture.port.reads - beforeCrush, fixture.name + ": one section read, no rescan");
        SurfaceStatus crushed = fixture.index.status(fixture.key).orElseThrow();
        assertEquals(before.rebuilds(), crushed.rebuilds(), fixture.name + ": a removal needs no rebuild");
        assertEquals(before.reopens() + 1, crushed.reopens());
        fixture.rebuildReference();
        fixture.assertMatches("bow after the crush", bow);

        // Put it back: a placement can split air, so this one rebuilds her air graph, once.
        long beforeRepair = fixture.port.reads;
        fixture.restore(pair[0]);
        long t1 = System.nanoTime();
        fixture.index.tick(fixture.now());
        long repairTick = System.nanoTime() - t1;
        SurfaceStatus repaired = fixture.index.status(fixture.key).orElseThrow();
        assertEquals(1, fixture.port.reads - beforeRepair);
        assertEquals(crushed.rebuilds() + 1, repaired.rebuilds());
        fixture.rebuildReference();
        fixture.assertMatches("bow after the repair", bow);
        assertEquals(SurfaceCellState.INTERIOR, fixture.query(bow).state(pair[1]));
        // Warm: the same crush and repair eight more times, each a tick, timed.
        long[] crushes = new long[8];
        long[] repairs = new long[8];
        long[] rebuildsTimed = new long[8];
        for (int i = 0; i < crushes.length; i++) {
            fixture.remove(pair[0]);
            long p0 = fixture.port.portNanos;
            long c0 = System.nanoTime();
            fixture.index.tick(fixture.now());
            crushes[i] = System.nanoTime() - c0 - (fixture.port.portNanos - p0);
            fixture.restore(pair[0]);
            long p1 = fixture.port.portNanos;
            long r0 = System.nanoTime();
            fixture.index.tick(fixture.now());
            repairs[i] = System.nanoTime() - r0 - (fixture.port.portNanos - p1);
            rebuildsTimed[i] = fixture.index.status(fixture.key).orElseThrow().lastRebuildNanos();
        }
        assertEquals(SurfaceCellState.INTERIOR, fixture.query(bow).state(pair[1]));
        System.out.printf(Locale.ROOT,
                "SURFACE %s crush cell=%s behind=%s first (with the port): crush=%.3fms repair=%.3fms; "
                        + "warm p50/max, the index alone: crush (in place) %.3f/%.3fms, repair %.3f/%.3fms, "
                        + "of which rebuild %.3f/%.3fms; sections read 1 each%n",
                fixture.name, pair[0], pair[1], crushTick / 1e6, repairTick / 1e6,
                SurfaceFixture.percentile(crushes, 0.5) / 1e6, SurfaceFixture.percentile(crushes, 1.0) / 1e6,
                SurfaceFixture.percentile(repairs, 0.5) / 1e6, SurfaceFixture.percentile(repairs, 1.0) / 1e6,
                SurfaceFixture.percentile(rebuildsTimed, 0.5) / 1e6,
                SurfaceFixture.percentile(rebuildsTimed, 1.0) / 1e6);
    }

    /** An exterior cell in the box and a face neighbour of it that the reference calls interior. */
    private static BlockCell[] crushable(SurfaceFixture fixture, BlockRegion box) {
        for (int x = box.min().x(); x <= box.max().x(); x++) {
            for (int y = box.min().y(); y <= box.max().y(); y++) {
                for (int z = box.min().z(); z <= box.max().z(); z++) {
                    if (fixture.reference(x, y, z) != SurfaceCellState.EXTERIOR) {
                        continue;
                    }
                    for (int[] f : SurfaceFixture.FACES) {
                        BlockCell behind = new BlockCell(x + f[0], y + f[1], z + f[2]);
                        if (box.contains(behind)
                                && fixture.reference(behind.x(), behind.y(), behind.z())
                                        == SurfaceCellState.INTERIOR) {
                            return new BlockCell[] {new BlockCell(x, y, z), behind};
                        }
                    }
                }
            }
        }
        return null;
    }
}
