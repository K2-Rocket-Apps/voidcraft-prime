package dev.voidcraft.domain.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.damage.DamageFaultCode;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.ProtectionVerdict;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DamageThreatTest {

    @Test
    @DisplayName("CLIENT origin is refused before any hull sample")
    void clientRefusedBeforeHull() {
        DamagePipelineGoldenTest.Fixture fx = DamagePipelineGoldenTest.fixture();
        fx.hull().put(new BlockCell(0, 0, 0), DamagePipelineGoldenTest.THIN);
        int samples = fx.hull().sampleCount();
        DamageResult<DamagePlan> result = fx.commands().resolve(
                DamageOrigin.CLIENT,
                new DamageHit(
                        fx.handle(), 1L, new WorldPoint(0.5, 0.5, 0.5), Optional.empty(),
                        8, 0, 0, DamageKind.RAY, 0, "spoof", 1L),
                ProtectionVerdict.ALLOW);
        assertEquals(DamageFaultCode.UNAUTHORIZED_ORIGIN, result.fault().orElseThrow().code());
        assertEquals(samples, fx.hull().sampleCount());
    }

    @Test
    @DisplayName("a client-claimed cell list is refused and unread")
    void claimCellsUnread() {
        DamagePipelineGoldenTest.Fixture fx = DamagePipelineGoldenTest.fixture();
        int samples = fx.hull().sampleCount();
        List<BlockCell> claimed = List.of(
                new BlockCell(0, 0, 0), new BlockCell(1, 0, 0), new BlockCell(2, 0, 0));
        DamageResult<DamagePlan> result = fx.commands().claimCells(
                DamageOrigin.CLIENT, fx.handle(), claimed);
        assertEquals(DamageFaultCode.UNAUTHORIZED_ORIGIN, result.fault().orElseThrow().code());
        assertEquals(samples, fx.hull().sampleCount());
    }

    @Test
    @DisplayName("the hit record cannot carry a spoofed cell list")
    void hitHasNoCellList() {
        List<String> names = Arrays.stream(DamageHit.class.getRecordComponents())
                .map(RecordComponent::getName)
                .toList();
        assertTrue(names.contains("impact"));
        assertTrue(names.contains("energy"));
        assertTrue(names.stream().noneMatch(name -> name.equals("cells") || name.contains("mutation")
                || name.contains("component") || name.contains("outcome")));
    }

    @Test
    @DisplayName("malformed hits are refused at construction")
    void malformedHit() {
        DamagePipelineGoldenTest.Fixture fx = DamagePipelineGoldenTest.fixture();
        assertThrows(IllegalArgumentException.class, () -> new DamageHit(
                fx.handle(), 1L, new WorldPoint(0.5, 0.5, 0.5), Optional.empty(),
                -1, 0, 0, DamageKind.RAY, 0, "bad", 1L));
        assertThrows(IllegalArgumentException.class, () -> new DamageHit(
                fx.handle(), 1L, new WorldPoint(0.5, 0.5, 0.5), Optional.empty(),
                1, 0, 1001, DamageKind.RAY, 0, "bad", 1L));
        assertThrows(IllegalArgumentException.class, () -> new DamageHit(
                fx.handle(), 0L, new WorldPoint(0.5, 0.5, 0.5), Optional.empty(),
                1, 0, 0, DamageKind.RAY, 0, "bad", 1L));
    }

    @Test
    @DisplayName("CLIENT commit is refused")
    void clientCommit() {
        DamagePipelineGoldenTest.Fixture fx = DamagePipelineGoldenTest.fixture();
        fx.hull().put(new BlockCell(0, 0, 0), DamagePipelineGoldenTest.THIN);
        DamagePlan plan = fx.commands().resolve(
                DamageOrigin.SERVER,
                new DamageHit(
                        fx.handle(), 1L, new WorldPoint(0.5, 0.5, 0.5), Optional.empty(),
                        4, 0, 0, DamageKind.RAY, 0, "ok", 1L),
                ProtectionVerdict.ALLOW).orElseThrow();
        DamageResult<?> commit = fx.commands().commit(DamageOrigin.CLIENT, plan, fx.pipeline().lastCommit()
                .map(dev.voidcraft.model.damage.DamageCommit::tick)
                .orElse(new dev.voidcraft.model.time.TickStamp(1L)));
        assertEquals(DamageFaultCode.UNAUTHORIZED_ORIGIN, commit.fault().orElseThrow().code());
        assertEquals(1, fx.hull().occupiedCount());
    }
}
