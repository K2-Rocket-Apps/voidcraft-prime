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
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DamageLifecycleTest {

    @Test
    @DisplayName("unload refuses resolve before any further hull mutation")
    void unload() {
        DamagePipelineGoldenTest.Fixture fx = DamagePipelineGoldenTest.fixture();
        fx.hull().put(new BlockCell(0, 0, 0), DamagePipelineGoldenTest.THIN);
        fx.hull().setLoaded(false);
        DamageResult<DamagePlan> result = fx.commands().resolve(
                DamageOrigin.SERVER,
                hit(fx.handle(), 1L),
                ProtectionVerdict.ALLOW);
        assertEquals(DamageFaultCode.SHIP_NOT_LOADED, result.fault().orElseThrow().code());
        assertEquals(1, fx.hull().occupiedCount());
    }

    @Test
    @DisplayName("a non-resident cell defers the whole interaction")
    void chunkBoundary() {
        DamagePipelineGoldenTest.Fixture fx = DamagePipelineGoldenTest.fixture();
        fx.hull().put(new BlockCell(0, 0, 0), DamagePipelineGoldenTest.THIN);
        fx.hull().put(new BlockCell(1, 0, 0), DamagePipelineGoldenTest.THIN);
        fx.hull().markNonResident(new BlockCell(1, 0, 0));
        DamageResult<DamagePlan> result = fx.commands().resolve(
                DamageOrigin.SERVER,
                new DamageHit(
                        fx.handle(), 1L, new WorldPoint(0.5, 0.5, 0.5),
                        Optional.of(new WorldVector(1, 0, 0)),
                        8, 0, 0, DamageKind.RAY, 0, "chunk", 1L),
                ProtectionVerdict.ALLOW);
        assertEquals(DamageFaultCode.REGION_NOT_RESIDENT, result.fault().orElseThrow().code());
        assertEquals(2, fx.hull().occupiedCount());
    }

    @Test
    @DisplayName("a resolved but uncommitted plan leaves occupancy unchanged")
    void saveInterruption() {
        DamagePipelineGoldenTest.Fixture fx = DamagePipelineGoldenTest.fixture();
        fx.hull().put(new BlockCell(0, 0, 0), DamagePipelineGoldenTest.THIN);
        DamagePlan plan = fx.commands().resolve(
                DamageOrigin.SERVER, hit(fx.handle(), 1L), ProtectionVerdict.ALLOW).orElseThrow();
        assertEquals(1, plan.mutations().size());
        assertEquals(1, fx.hull().occupiedCount());
    }

    @Test
    @DisplayName("a duplicate sequence is stale")
    void duplicateEvent() {
        DamagePipelineGoldenTest.Fixture fx = DamagePipelineGoldenTest.fixture();
        fx.hull().put(new BlockCell(0, 0, 0), DamagePipelineGoldenTest.THIN);
        fx.commands().resolve(DamageOrigin.SERVER, hit(fx.handle(), 1L), ProtectionVerdict.ALLOW).orElseThrow();
        DamageResult<DamagePlan> replay = fx.commands().resolve(
                DamageOrigin.SERVER, hit(fx.handle(), 1L), ProtectionVerdict.ALLOW);
        assertEquals(DamageFaultCode.STALE_SEQUENCE, replay.fault().orElseThrow().code());
    }

    @Test
    @DisplayName("protection denial mutates nothing")
    void protectionRollback() {
        DamagePipelineGoldenTest.Fixture fx = DamagePipelineGoldenTest.fixture();
        fx.hull().put(new BlockCell(0, 0, 0), DamagePipelineGoldenTest.THIN);
        DamageResult<DamagePlan> result = fx.commands().resolve(
                DamageOrigin.SERVER,
                hit(fx.handle(), 1L),
                ProtectionVerdict.deny("SALVAGE"));
        assertEquals(DamageFaultCode.PROTECTED, result.fault().orElseThrow().code());
        assertEquals(1, fx.hull().occupiedCount());
    }

    @Test
    @DisplayName("a hit aimed at another ship is CROSS_OWNER")
    void crossOwner() {
        DamagePipelineGoldenTest.Fixture fx = DamagePipelineGoldenTest.fixture();
        ShipHandle other = new ShipHandle(new ShipKey(99L), ShipEpoch.INITIAL);
        DamageResult<DamagePlan> result = fx.commands().resolve(
                DamageOrigin.SERVER, hit(other, 1L), ProtectionVerdict.ALLOW);
        assertEquals(DamageFaultCode.CROSS_OWNER, result.fault().orElseThrow().code());
    }

    @Test
    @DisplayName("a stale epoch is refused")
    void epochSuperseded() {
        DamagePipelineGoldenTest.Fixture fx = DamagePipelineGoldenTest.fixture();
        ShipHandle stale = new ShipHandle(fx.handle().ship(), fx.handle().epoch().next());
        DamageResult<DamagePlan> result = fx.commands().resolve(
                DamageOrigin.SERVER, hit(stale, 1L), ProtectionVerdict.ALLOW);
        assertEquals(DamageFaultCode.EPOCH_SUPERSEDED, result.fault().orElseThrow().code());
    }

    @Test
    @DisplayName("an unbound or scaled frame is INVALID_HIT")
    void invalidHit() {
        DamagePipelineGoldenTest.Fixture fx = DamagePipelineGoldenTest.fixture();
        fx.pipeline().bindFrame(fx.handle(), 1L, new ShipFrame(
                new DimensionKey("minecraft", "overworld"),
                ModelPoint.ORIGIN,
                WorldPoint.ORIGIN,
                Rotation.IDENTITY,
                2.0));
        DamageResult<DamagePlan> scaled = fx.commands().resolve(
                DamageOrigin.SERVER, hit(fx.handle(), 1L), ProtectionVerdict.ALLOW);
        assertEquals(DamageFaultCode.INVALID_HIT, scaled.fault().orElseThrow().code());
        fx.pipeline().bindFrame(fx.handle(), 1L, new ShipFrame(
                new DimensionKey("minecraft", "overworld"),
                ModelPoint.ORIGIN,
                WorldPoint.ORIGIN,
                Rotation.IDENTITY,
                1.0));
        DamageResult<DamagePlan> huge = fx.commands().resolve(
                DamageOrigin.SERVER,
                new DamageHit(
                        fx.handle(), 1L, new WorldPoint(0.5, 0.5, 0.5), Optional.empty(),
                        8, 0, 0, DamageKind.BLAST, 99, "huge", 2L),
                ProtectionVerdict.ALLOW);
        assertEquals(DamageFaultCode.INVALID_HIT, huge.fault().orElseThrow().code());
    }

    @Test
    @DisplayName("more than eight resolves in one tick are rate limited")
    void rateLimited() {
        DamagePipelineGoldenTest.Fixture fx = DamagePipelineGoldenTest.fixture();
        fx.hull().put(new BlockCell(0, 0, 0), DamagePipelineGoldenTest.THIN);
        DamageFaultCode last = null;
        for (long seq = 1L; seq <= 9L; seq++) {
            DamageResult<DamagePlan> result = fx.commands().resolve(
                    DamageOrigin.SERVER, hit(fx.handle(), seq), ProtectionVerdict.ALLOW);
            last = result.fault().map(fault -> fault.code()).orElse(null);
        }
        assertEquals(DamageFaultCode.RATE_LIMITED, last);
    }

    @Test
    @DisplayName("hull restore rolls occupancy back")
    void explicitRestore() {
        DamagePipelineGoldenTest.Fixture fx = DamagePipelineGoldenTest.fixture();
        fx.hull().put(new BlockCell(0, 0, 0), DamagePipelineGoldenTest.THIN);
        DamageHull.Snapshot snapshot = fx.hull().snapshot();
        fx.hull().applyBlock(new BlockCell(0, 0, 0), dev.voidcraft.model.block.BlockTypeId.AIR);
        assertEquals(0, fx.hull().occupiedCount());
        fx.hull().restore(snapshot);
        assertEquals(1, fx.hull().occupiedCount());
    }

    private static DamageHit hit(ShipHandle ship, long sequence) {
        return new DamageHit(
                ship, 1L, new WorldPoint(0.5, 0.5, 0.5), Optional.empty(),
                4, 0, 0, DamageKind.RAY, 0, "life-" + sequence, sequence);
    }
}
