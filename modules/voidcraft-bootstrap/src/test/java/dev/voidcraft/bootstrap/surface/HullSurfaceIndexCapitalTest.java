package dev.voidcraft.bootstrap.surface;

import dev.voidcraft.bootstrap.scenario.cosco.CoscoHull;
import dev.voidcraft.bootstrap.scenario.cosco.HullProfile;
import dev.voidcraft.domain.hullfield.ExteriorShell;
import dev.voidcraft.domain.hullfield.ExteriorShellService;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.time.TickStamp;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Issue #661 on the capital hulls, in {@code ./gradlew capitalScenarioTest}: the million-block Cosco and the Tempest,
 * bow, outboard tip and keel cell for cell against a brute-force flood of the whole padded hull, the time to a first
 * usable answer, her steady memory, per-tick cost and query percentiles ({@code SURFACE} lines), and a crush.
 */
@Tag("capital")
class HullSurfaceIndexCapitalTest {

    @Test
    @DisplayName("the Cosco: exact at bow, tip and keel; first answers, memory and tick cost measured")
    void cosco() {
        SurfaceExercise.run(new SurfaceFixture("cosco", new CoscoHull(HullProfile.COSCO)), 4_000);
    }

    @Test
    @DisplayName("measured against the hull field's exterior scan: when each is usable, what each costs, how exact")
    void againstTheExteriorShell() {
        for (HullProfile profile : new HullProfile[] {HullProfile.TEMPEST, HullProfile.COSCO}) {
            SurfaceFixture fixture = new SurfaceFixture(profile.name().toLowerCase(java.util.Locale.ROOT),
                    new CoscoHull(profile));
            fixture.port.warm();
            long referenceExterior = 0;
            for (int i = fixture.occupied.nextSetBit(0); i >= 0; i = fixture.occupied.nextSetBit(i + 1)) {
                int z = i % fixture.sz + fixture.minZ;
                int y = (i / fixture.sz) % fixture.sy + fixture.minY;
                int x = i / (fixture.sy * fixture.sz) + fixture.minX;
                if (fixture.reference(x, y, z) == dev.voidcraft.domain.ship.surface.SurfaceCellState.EXTERIOR) {
                    referenceExterior++;
                }
            }
            ExteriorShellService shells = new ExteriorShellService(fixture.directory, fixture.port);
            long maxTick = 0;
            long work = 0;
            int ticks = 0;
            long heapBefore = usedHeap();
            ExteriorShell shell = null;
            while (shell == null && ticks < 20_000) {
                shells.demand(fixture.key, fixture.now());
                long t0 = System.nanoTime();
                shells.tick(fixture.now());
                long spent = System.nanoTime() - t0;
                work += spent;
                maxTick = Math.max(maxTick, spent);
                ticks++;
                if (shells.shell(fixture.key).isPresent() && !shells.scanning(fixture.key)) {
                    shell = shells.shell(fixture.key).orElseThrow();
                }
            }
            long shellHeap = usedHeap() - heapBefore;
            System.out.printf(java.util.Locale.ROOT,
                    "SURFACE %s exterior-shell ticks=%d work=%.1fms maxTick=%.2fms coarse=%s exterior=%d "
                            + "reference=%d overcount=%.1fx heapDelta~%.1fMiB%n",
                    fixture.name, ticks, work / 1e6, maxTick / 1e6, shell.coarse(), shell.exteriorCount(),
                    referenceExterior, shell.exteriorCount() / (double) referenceExterior, shellHeap / 1048576.0);
            fixture.freshIndex();
            int indexTicks = fixture.buildWhole(20_000);
            long indexExterior = 0;
            for (int i = fixture.occupied.nextSetBit(0); i >= 0; i = fixture.occupied.nextSetBit(i + 1)) {
                int z = i % fixture.sz + fixture.minZ;
                int y = (i / fixture.sz) % fixture.sy + fixture.minY;
                int x = i / (fixture.sy * fixture.sz) + fixture.minX;
                if (fixture.index.query(fixture.key, BlockRegion.of(new BlockCell(x, y, z)),
                        new TickStamp(fixture.tick)).orElseThrow().state(new BlockCell(x, y, z))
                        == dev.voidcraft.domain.ship.surface.SurfaceCellState.EXTERIOR) {
                    indexExterior++;
                }
            }
            org.junit.jupiter.api.Assertions.assertEquals(referenceExterior, indexExterior,
                    fixture.name + ": every exterior cell of the whole hull, exactly");
            System.out.printf(java.util.Locale.ROOT, "SURFACE %s index ticks=%d exterior=%d (exact) bytes=%d%n",
                    fixture.name, indexTicks, indexExterior, fixture.index.status(fixture.key).orElseThrow().bytes());
        }
    }

    private static long usedHeap() {
        Runtime runtime = Runtime.getRuntime();
        for (int i = 0; i < 3; i++) {
            System.gc();
        }
        return runtime.totalMemory() - runtime.freeMemory();
    }

    @Test
    @DisplayName("the Tempest: exact at bow, tip and keel; first answers, memory and tick cost measured")
    void tempest() {
        SurfaceExercise.run(new SurfaceFixture("tempest", new CoscoHull(HullProfile.TEMPEST)), 2_000);
    }
}
