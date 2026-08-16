package dev.voidcraft.domain.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.damage.DamageBudget;
import dev.voidcraft.model.damage.DamageFaultCode;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageResult;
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
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DamageBudgetBurstTest {

    @Test
    @DisplayName("the first plan of a tick may exceed the hard limit; later plans are deferred")
    void firstPlanOverHardLaterDeferred() {
        ShipHandle handle = new ShipHandle(new ShipKey(1L), ShipEpoch.INITIAL);
        DamageHull hull = new DamageHull(handle);
        for (int x = 0; x < 120; x++) {
            BlockCell cell = new BlockCell(x, 0, 0);
            hull.put(cell, DamagePipelineGoldenTest.THIN);
            hull.placeOccupant(new dev.voidcraft.model.damage.DamageOccupant(
                    new dev.voidcraft.model.component.ComponentKey(x + 1L),
                    cell,
                    new dev.voidcraft.model.component.ComponentHealth(1, 1)));
        }
        DamagePipeline pipeline = new DamagePipeline(
                hull, DamagePipelineGoldenTest.catalog(), DamageBudget.forTier(DamageTier.S));
        pipeline.bindFrame(handle, 1L, identity());
        pipeline.beginTick(new TickStamp(1L));
        DamageCommands commands = new DamageCommands(pipeline);
        DamagePlan first = commands.resolve(
                DamageOrigin.SERVER,
                new DamageHit(
                        handle, 1L, new WorldPoint(0.5, 0.5, 0.5),
                        Optional.of(new dev.voidcraft.model.space.WorldVector(1, 0, 0)),
                        200, 0, 0, DamageKind.RAY, 0, "over-hard", 1L),
                ProtectionVerdict.ALLOW).orElseThrow();
        assertTrue(first.mutationUnits() > DamageBudget.forTier(DamageTier.S).hardLimit());
        commands.commit(DamageOrigin.SERVER, first, new TickStamp(1L)).orElseThrow();
        DamageResult<DamagePlan> second = commands.resolve(
                DamageOrigin.SERVER,
                new DamageHit(
                        handle, 1L, new WorldPoint(100.5, 0.5, 0.5),
                        Optional.of(new dev.voidcraft.model.space.WorldVector(1, 0, 0)),
                        20, 0, 0, DamageKind.RAY, 0, "later", 2L),
                ProtectionVerdict.ALLOW);
        assertEquals(DamageFaultCode.BUDGET_DEFERRED, second.fault().orElseThrow().code());
        pipeline.beginTick(new TickStamp(2L));
        DamagePlan retry = commands.resolve(
                DamageOrigin.SERVER,
                blast(handle, 3L, new WorldPoint(0.5, 0.5, 0.5), 400, 4),
                ProtectionVerdict.ALLOW).orElseThrow();
        commands.commit(DamageOrigin.SERVER, retry, new TickStamp(2L)).orElseThrow();
        assertTrue(retry.mutationUnits() >= 0);
    }

    @Test
    @DisplayName("a damage-burst of thin-plate hits converges without unbounded mutation")
    void burstConverges() {
        ShipHandle handle = new ShipHandle(new ShipKey(2L), ShipEpoch.INITIAL);
        DamageHull hull = new DamageHull(handle);
        for (int x = 0; x < 3; x++) {
            for (int y = 0; y < 3; y++) {
                hull.put(new BlockCell(x, y, 0), DamagePipelineGoldenTest.THIN);
            }
        }
        int initial = hull.occupiedCount();
        DamagePipeline pipeline = new DamagePipeline(
                hull, DamagePipelineGoldenTest.catalog(), DamageBudget.forTier(DamageTier.S));
        pipeline.bindFrame(handle, 1L, identity());
        DamageCommands commands = new DamageCommands(pipeline);
        long sequence = 1L;
        int ticks = 0;
        while (hull.occupiedCount() > 0 && ticks < 40) {
            ticks++;
            pipeline.beginTick(new TickStamp(ticks));
            DamageResult<DamagePlan> resolved = commands.resolve(
                    DamageOrigin.SERVER,
                    blast(handle, sequence, new WorldPoint(1.5, 1.5, 0.5), 20, 2),
                    ProtectionVerdict.ALLOW);
            if (resolved.isAvailable()) {
                commands.commit(DamageOrigin.SERVER, resolved.orElseThrow(), new TickStamp(ticks));
            }
            sequence++;
        }
        assertTrue(ticks < 40, "burst must converge");
        assertTrue(hull.occupiedCount() < initial);
        assertTrue(pipeline.admission().metrics().unitsUsed()
                <= DamageBudget.forTier(DamageTier.S).hardLimit()
                || pipeline.admission().metrics().firstPlanAdmitted());
    }

    private static ShipFrame identity() {
        return new ShipFrame(
                new DimensionKey("minecraft", "overworld"),
                ModelPoint.ORIGIN,
                WorldPoint.ORIGIN,
                Rotation.IDENTITY,
                1.0);
    }

    private static DamageHit blast(ShipHandle ship, long sequence, WorldPoint impact, int energy, int radius) {
        return new DamageHit(
                ship, 1L, impact, Optional.empty(), energy, 0, 0, DamageKind.BLAST, radius,
                "burst-" + sequence, sequence);
    }
}
