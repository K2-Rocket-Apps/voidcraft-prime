package dev.voidcraft.domain.damage;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.damage.DamageBudget;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.ProtectionVerdict;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DamagePipelineBenchmarkTest {

    @Test
    @DisplayName("canonical and pathological hulls stay inside documented visit and mutation caps")
    void visitCaps() {
        int hard = DamageBudget.forTier(DamageTier.S).hardLimit();
        Visit ray = runRay(8);
        Visit blast = runBlast(3);
        Visit bar = runBar(64);
        assertTrue(ray.dirtyCells <= hard, "ray dirty " + ray.dirtyCells);
        assertTrue(blast.dirtyCells <= hard, "blast dirty " + blast.dirtyCells);
        assertTrue(bar.splitVisited <= DamagePipeline.PARTITION_VISIT_BUDGET, "bar visits " + bar.splitVisited);
        assertTrue(ray.nanos > 0 && blast.nanos > 0 && bar.nanos > 0);
        System.out.println("issue-23-benchmark rayDirty=" + ray.dirtyCells
                + " rayNanos=" + ray.nanos
                + " blastDirty=" + blast.dirtyCells
                + " blastNanos=" + blast.nanos
                + " barSplitVisited=" + bar.splitVisited
                + " barNanos=" + bar.nanos
                + " hardLimit=" + hard);
    }

    private static Visit runRay(int length) {
        ShipHandle handle = new ShipHandle(new ShipKey(1L), ShipEpoch.INITIAL);
        DamageHull hull = new DamageHull(handle);
        for (int x = 0; x < length; x++) {
            hull.put(new BlockCell(x, 0, 0), DamagePipelineGoldenTest.THIN);
        }
        DamagePipeline pipeline = pipeline(handle, hull);
        long start = System.nanoTime();
        DamagePlan plan = pipeline.resolve(
                DamageOrigin.SERVER,
                new dev.voidcraft.model.damage.DamageHit(
                        handle, 1L, new WorldPoint(0.5, 0.5, 0.5),
                        Optional.of(new WorldVector(1, 0, 0)),
                        32, 0, 0, DamageKind.RAY, 0, "bench-ray", 1L),
                ProtectionVerdict.ALLOW).orElseThrow();
        return new Visit(plan.dirtyCells().size(), pipeline.lastSplit().orElseThrow().cellsVisited(),
                System.nanoTime() - start);
    }

    private static Visit runBlast(int radius) {
        ShipHandle handle = new ShipHandle(new ShipKey(2L), ShipEpoch.INITIAL);
        DamageHull hull = new DamageHull(handle);
        for (int x = -radius; x <= radius; x++) {
            for (int y = -radius; y <= radius; y++) {
                for (int z = -radius; z <= radius; z++) {
                    hull.put(new BlockCell(x, y, z), DamagePipelineGoldenTest.THIN);
                }
            }
        }
        DamagePipeline pipeline = pipeline(handle, hull);
        long start = System.nanoTime();
        DamagePlan plan = pipeline.resolve(
                DamageOrigin.SERVER,
                new dev.voidcraft.model.damage.DamageHit(
                        handle, 1L, new WorldPoint(0.5, 0.5, 0.5), Optional.empty(),
                        80, 0, 0, DamageKind.BLAST, radius, "bench-blast", 1L),
                ProtectionVerdict.ALLOW).orElseThrow();
        return new Visit(plan.dirtyCells().size(), pipeline.lastSplit().orElseThrow().cellsVisited(),
                System.nanoTime() - start);
    }

    private static Visit runBar(int length) {
        ShipHandle handle = new ShipHandle(new ShipKey(3L), ShipEpoch.INITIAL);
        DamageHull hull = new DamageHull(handle);
        for (int x = 0; x < length; x++) {
            hull.put(new BlockCell(x, 0, 0), DamagePipelineGoldenTest.THIN);
        }
        DamagePipeline pipeline = pipeline(handle, hull);
        long start = System.nanoTime();
        DamagePlan plan = pipeline.resolve(
                DamageOrigin.SERVER,
                new dev.voidcraft.model.damage.DamageHit(
                        handle, 1L, new WorldPoint((length / 2) + 0.5, 0.5, 0.5), Optional.empty(),
                        4, 0, 0, DamageKind.RAY, 0, "bench-bar", 1L),
                ProtectionVerdict.ALLOW).orElseThrow();
        return new Visit(plan.dirtyCells().size(), pipeline.lastSplit().orElseThrow().cellsVisited(),
                System.nanoTime() - start);
    }

    private static DamagePipeline pipeline(ShipHandle handle, DamageHull hull) {
        DamagePipeline pipeline = new DamagePipeline(
                hull, DamagePipelineGoldenTest.catalog(), DamageBudget.forTier(DamageTier.S));
        pipeline.bindFrame(handle, 1L, new ShipFrame(
                new DimensionKey("minecraft", "overworld"),
                ModelPoint.ORIGIN,
                WorldPoint.ORIGIN,
                Rotation.IDENTITY,
                1.0));
        pipeline.beginTick(new TickStamp(1L));
        return pipeline;
    }

    private record Visit(int dirtyCells, int splitVisited, long nanos) {
    }
}
