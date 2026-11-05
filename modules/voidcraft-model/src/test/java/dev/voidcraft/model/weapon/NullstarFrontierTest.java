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
        assertTrue(ticks[0] <= 70, "≈62 ticks expected, got " + ticks[0]);
        assertEquals(2_048, max[0]);
    }

    @Test
    void doesNotTunnelThroughUnaffordableShell() {
        TerrainProbe p = c -> cheb(c) == 3 ? solid("voidcraft", "capital_armor") : solid("minecraft", "dirt");
        var f = NullstarFrontier.start(ORIGIN, NullstarTuning.of(ComponentGrade.LIGHT), CAT);
        var s = f.step(p, 2_000, 512, 2_048);
        assertTrue(s.breaks().stream().allMatch(c -> cheb(c) < 3));
        assertTrue(s.heldCount() > 0);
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
        var s = f.step(p, 100_000_000, UNCAPPED, UNCAPPED);
        assertTrue(s.unloadedCount() > 0);
        assertTrue(s.breaks().stream().allMatch(c -> c.x() <= 2));
        assertEquals(2L * s.breaks().size(), s.cost());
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
            f.step(p, 1_000_000, UNCAPPED, 100);
            assertTrue(calls.get() <= 100, "probe calls " + calls.get());
        }
    }

    @Test
    void radiusCapEndsWithRadiusReason() {
        TerrainProbe p = c -> solid("minecraft", "dirt");
        var f = NullstarFrontier.start(ORIGIN, NullstarTuning.of(ComponentGrade.LIGHT), CAT);
        var s = f.step(p, Long.MAX_VALUE / 2, UNCAPPED, UNCAPPED);
        assertTrue(s.exhausted());
        assertEquals(NullstarFrontier.EndReason.RADIUS, s.reason());
        assertEquals(48, s.radiusReached());
    }

    @Test
    void deterministicOrder() {
        TerrainProbe p = groundAtY0(Kind.SOLID);
        NullstarTuning t = NullstarTuning.of(ComponentGrade.STANDARD);
        var a = NullstarFrontier.start(new BlockCell(3, -1, 5), t, CAT).step(p, 5_000, 1_024, 4_096);
        var b = NullstarFrontier.start(new BlockCell(3, -1, 5), t, CAT).step(p, 5_000, 1_024, 4_096);
        assertEquals(a.breaks(), b.breaks());
        assertTrue(!a.breaks().isEmpty());
    }

    @Test
    void failedBreaksBecomeHeld() {
        var f = NullstarFrontier.start(ORIGIN, NullstarTuning.of(ComponentGrade.LIGHT), CAT);
        var s = f.step(c -> solid("minecraft", "dirt"), 100, 1, 10);
        f.confirm(List.of(), s.breaks());
        assertEquals(2, f.cheapestHeldCost());
        assertEquals(s.breaks(), f.held());
    }
}
