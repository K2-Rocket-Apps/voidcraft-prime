package dev.voidcraft.model.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.weapon.TerrainProbe.Kind;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class NullstarFrontierTest {
    static final MaterialCatalog CAT = ProductionMaterialCatalogFixture.create();
    static final BlockCell ORIGIN = new BlockCell(0, 0, 0);
    static final int UNCAPPED = Integer.MAX_VALUE;

    static TerrainProbe.Cell solid(String ns, String path) {
        return new TerrainProbe.Cell(Kind.SOLID, new BlockTypeId(ns, path), Optional.empty());
    }

    static TerrainProbe.Cell air() {
        return new TerrainProbe.Cell(Kind.AIR, BlockTypeId.AIR, Optional.empty());
    }

    static TerrainProbe.Cell of(Kind kind, String path) {
        return new TerrainProbe.Cell(kind, new BlockTypeId("minecraft", path), Optional.empty());
    }

    static TerrainProbe groundAtY0(Kind below) {
        return c -> c.y() < 0
                ? new TerrainProbe.Cell(below, new BlockTypeId("minecraft", below == Kind.SOLID ? "dirt" : "bedrock"),
                        Optional.empty())
                : air();
    }

    static int cheb(BlockCell c) {
        return Math.max(Math.abs(c.x()), Math.max(Math.abs(c.y()), Math.abs(c.z())));
    }

    long runToEnd(NullstarFrontier f, TerrainProbe p, long pool, NullstarTuning t, int[] ticks, int[] maxBreaks) {
        long spent = 0;
        while (true) {
            var s = f.step(p, pool - spent, t.breaksPerTick(), t.popsPerTick());
            assertTrue(s.breaks().size() <= t.breaksPerTick());
            maxBreaks[0] = Math.max(maxBreaks[0], s.breaks().size());
            f.confirm(s.breaks(), List.of());
            spent += s.cost();
            ticks[0]++;
            if (s.exhausted() || ticks[0] >= t.maxWaveTicks()) {
                return spent;
            }
        }
    }

    @Test
    void capitalGroundFireOnDirtClearsTensOfThousandsWithinCaps() {
        NullstarTuning t = NullstarTuning.of(ComponentGrade.CAPITAL);
        var f = NullstarFrontier.start(new BlockCell(0, -1, 0), t, CAT);
        int[] ticks = {0};
        int[] max = {0};
        long spent = runToEnd(f, groundAtY0(Kind.SOLID), 250_000, t, ticks, max);
        assertTrue(spent / 2 >= 1_000);
        assertTrue(spent >= 249_000, "budget is the limit on open dirt, not the radius");
        // Confirm-deferred solid expand adds a short ramp vs same-step expand (≈62).
        assertTrue(ticks[0] <= 90, "≈77 ticks expected with deferred expand, got " + ticks[0]);
        assertEquals(2_048, max[0]);
    }

    @Test
    void doesNotTunnelThroughUnaffordableShell() {
        TerrainProbe p = c -> cheb(c) == 3 ? solid("voidcraft", "capital_armor") : solid("minecraft", "dirt");
        var f = NullstarFrontier.start(ORIGIN, NullstarTuning.of(ComponentGrade.LIGHT), CAT);
        long spent = 0;
        int held = 0;
        for (int i = 0; i < 64; i++) {
            var s = f.step(p, 2_000 - spent, 512, 2_048);
            assertTrue(s.breaks().stream().allMatch(c -> cheb(c) < 3));
            held += s.heldCount();
            f.confirm(s.breaks(), List.of());
            spent += s.cost();
            if (s.exhausted()) {
                break;
            }
        }
        assertTrue(held > 0);
        assertEquals(2_368, f.cheapestHeldCost());
    }

    @Test
    void airRunCapStopsSkyFlood() {
        TerrainProbe sky = c -> air();
        var f = NullstarFrontier.start(ORIGIN, NullstarTuning.of(ComponentGrade.CAPITAL), CAT);
        var s = f.step(sky, 250_000, 2_048, 8_192);
        assertTrue(s.exhausted());
        assertEquals(NullstarFrontier.EndReason.FRONTIER_EMPTY, s.reason());
        assertTrue(s.radiusReached() <= NullstarTuning.AIR_RUN_CELLS + 1);
        assertEquals(0, s.cost());
    }

    @Test
    void unbreakableBlockEntitiesAndShipsCostNothingAndShipsAreReported() {
        ShipKey ship = new ShipKey(7);
        TerrainProbe p = c -> {
            if (c.equals(ORIGIN)) {
                return air();
            }
            if (c.x() == 1) {
                return of(Kind.UNBREAKABLE, "bedrock");
            }
            if (c.x() == -1) {
                return of(Kind.BLOCK_ENTITY, "chest");
            }
            if (c.y() != 0 || c.z() != 0) {
                return new TerrainProbe.Cell(Kind.SHIP, new BlockTypeId("voidcraft", "hull_plate"), Optional.of(ship));
            }
            return air();
        };
        var f = NullstarFrontier.start(ORIGIN, NullstarTuning.of(ComponentGrade.LIGHT), CAT);
        var s = f.step(p, 10_000, UNCAPPED, UNCAPPED);
        assertEquals(0, s.cost());
        assertTrue(s.breaks().isEmpty());
        assertEquals(2, s.heldCount());
        assertEquals(1, s.shipTouches().size());
        assertEquals(ship, s.shipTouches().get(0).ship());
        assertTrue(s.exhausted());
        assertEquals(0, f.step(p, 10_000, UNCAPPED, UNCAPPED).shipTouches().size());
    }

    @Test
    void unloadedCellsAreSkippedNotCharged() {
        TerrainProbe p = c -> c.x() > 2 ? of(Kind.UNLOADED, "dirt") : solid("minecraft", "dirt");
        var f = NullstarFrontier.start(ORIGIN, NullstarTuning.of(ComponentGrade.LIGHT), CAT);
        int unloaded = 0;
        int breaks = 0;
        long cost = 0;
        for (int i = 0; i < 64; i++) {
            var s = f.step(p, 100_000_000 - cost, UNCAPPED, UNCAPPED);
            assertTrue(s.breaks().stream().allMatch(c -> c.x() <= 2));
            unloaded += s.unloadedCount();
            breaks += s.breaks().size();
            cost += s.cost();
            f.confirm(s.breaks(), List.of());
            if (s.exhausted()) {
                break;
            }
        }
        assertTrue(unloaded > 0);
        assertEquals(2L * breaks, cost);
    }

    @Test
    void popCapBoundsWorkPerStep() {
        AtomicInteger calls = new AtomicInteger();
        TerrainProbe p = c -> {
            calls.incrementAndGet();
            return solid("minecraft", "dirt");
        };
        var f = NullstarFrontier.start(ORIGIN, NullstarTuning.of(ComponentGrade.CAPITAL), CAT);
        for (int i = 0; i < 5; i++) {
            calls.set(0);
            var s = f.step(p, 1_000_000, UNCAPPED, 100);
            assertTrue(calls.get() <= 100, "probe calls " + calls.get());
            f.confirm(s.breaks(), List.of());
        }
    }

    @Test
    void radiusCapEndsWithRadiusReason() {
        TerrainProbe p = c -> solid("minecraft", "dirt");
        var f = NullstarFrontier.start(ORIGIN, NullstarTuning.of(ComponentGrade.LIGHT), CAT);
        NullstarFrontier.Step last = null;
        // Uncapped pops/breaks so each confirm advances one full frontier layer to the radius.
        for (int i = 0; i < 256; i++) {
            last = f.step(p, Long.MAX_VALUE / 2, UNCAPPED, UNCAPPED);
            f.confirm(last.breaks(), List.of());
            if (last.exhausted()) {
                break;
            }
        }
        assertTrue(last.exhausted());
        assertEquals(NullstarFrontier.EndReason.RADIUS, last.reason());
        assertEquals(48, last.radiusReached());
    }

    @Test
    void deterministicOrder() {
        TerrainProbe p = groundAtY0(Kind.SOLID);
        NullstarTuning t = NullstarTuning.of(ComponentGrade.STANDARD);
        List<BlockCell> a = collectBreaks(new BlockCell(3, -1, 5), t, p, 5_000);
        List<BlockCell> b = collectBreaks(new BlockCell(3, -1, 5), t, p, 5_000);
        assertEquals(a, b);
        assertTrue(!a.isEmpty());
    }

    static List<BlockCell> collectBreaks(BlockCell origin, NullstarTuning t, TerrainProbe p, long pool) {
        var f = NullstarFrontier.start(origin, t, CAT);
        List<BlockCell> out = new java.util.ArrayList<>();
        long spent = 0;
        for (int i = 0; i < 8; i++) {
            var s = f.step(p, pool - spent, 1_024, 4_096);
            out.addAll(s.breaks());
            f.confirm(s.breaks(), List.of());
            spent += s.cost();
            if (s.exhausted()) {
                break;
            }
        }
        return out;
    }

    @Test
    void failedBreaksBecomeHeld() {
        var f = NullstarFrontier.start(ORIGIN, NullstarTuning.of(ComponentGrade.LIGHT), CAT);
        var s = f.step(c -> solid("minecraft", "dirt"), 100, 1, 10);
        f.confirm(List.of(), s.breaks());
        assertEquals(2, f.cheapestHeldCost());
        assertEquals(s.breaks(), f.held());
    }

    @Test
    void failedInteriorBreakDoesNotTunnelBehind() {
        // Dirt corridor on +X; everything else unbreakable so the wave cannot flank.
        TerrainProbe p = c -> {
            if (c.y() == 0 && c.z() == 0 && c.x() >= 0 && c.x() <= 5) {
                return solid("minecraft", "dirt");
            }
            return of(Kind.UNBREAKABLE, "bedrock");
        };
        var f = NullstarFrontier.start(ORIGIN, NullstarTuning.of(ComponentGrade.LIGHT), CAT);

        var s0 = f.step(p, 1_000, 1, 100);
        assertEquals(List.of(ORIGIN), s0.breaks());
        f.confirm(s0.breaks(), List.of());

        var s1 = f.step(p, 1_000, 1, 100);
        assertEquals(List.of(new BlockCell(1, 0, 0)), s1.breaks());
        // Server refuses the interior cell — must not open cells behind it.
        f.confirm(List.of(), s1.breaks());

        for (int i = 0; i < 20; i++) {
            var s = f.step(p, 1_000, 10, 100);
            assertTrue(
                    s.breaks().stream().noneMatch(c -> c.x() >= 2),
                    "tunnelled past refused cell to " + s.breaks());
            f.confirm(s.breaks(), List.of());
            if (s.exhausted()) {
                break;
            }
        }
        assertTrue(f.held().contains(new BlockCell(1, 0, 0)));
    }

    @Test
    void aWaveStartingInsideTheStruckShipIsCarriedThroughHerToTheGroundBeyond() {
        // Her hull: a solid 9-cell cube about the origin; dirt from y = -6 down, one air cell under her keel.
        ShipKey her = new ShipKey(7L);
        TerrainProbe probe = c -> {
            if (Math.abs(c.x()) <= 4 && Math.abs(c.y()) <= 4 && Math.abs(c.z()) <= 4) {
                return new TerrainProbe.Cell(Kind.SHIP, BlockTypeId.AIR, Optional.of(her));
            }
            return c.y() <= -6 ? solid("minecraft", "dirt") : air();
        };
        NullstarTuning t = NullstarTuning.of(ComponentGrade.CAPITAL);

        NullstarFrontier walled = NullstarFrontier.start(ORIGIN, t, CAT);
        var first = walled.step(probe, 10_000, t.breaksPerTick(), t.popsPerTick());
        assertTrue(first.exhausted(), "her own cells wall a wave in at its first cell");
        assertEquals(List.of(new NullstarFrontier.ShipTouch(her, ORIGIN)), first.shipTouches());
        assertTrue(first.breaks().isEmpty());

        NullstarFrontier carried = NullstarFrontier.start(ORIGIN, t, CAT, Optional.of(her));
        int[] ticks = {0};
        int[] max = {0};
        long spent = runToEnd(carried, probe, 10_000, t, ticks, max);
        assertTrue(spent > 0, "the wave reached the dirt under her");
        var after = carried.step(probe, 0, t.breaksPerTick(), t.popsPerTick());
        assertTrue(after.shipTouches().isEmpty(), "the conduit is never splashed by its own wave");
    }
}
