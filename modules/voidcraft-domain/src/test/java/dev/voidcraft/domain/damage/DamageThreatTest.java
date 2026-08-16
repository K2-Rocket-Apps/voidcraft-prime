package dev.voidcraft.domain.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageFaultCode;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DamageThreatTest {

    private static final WorldPoint CENTRE = new WorldPoint(0.5, 0.5, 0.5);

    @Test
    @DisplayName("CLIENT origin is refused before any hull sample")
    void clientRefusedBeforeHull() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THIN);
        int samples = fx.hull().sampleCount();
        DamageResult<DamagePlan> result = fx.commands().resolve(
                DamageOrigin.CLIENT, DamageFixture.ray(fx.handle(), 1L, CENTRE, 8));
        assertEquals(DamageFaultCode.UNAUTHORIZED_ORIGIN, result.fault().orElseThrow().code());
        assertEquals(samples, fx.hull().sampleCount());
        // The gate is on the pipeline too, not only on the command surface in front of it.
        assertEquals(DamageFaultCode.UNAUTHORIZED_ORIGIN, fx.pipeline().resolve(
                DamageOrigin.CLIENT,
                DamageFixture.ray(fx.handle(), 1L, CENTRE, 8)).fault().orElseThrow().code());
        assertEquals(samples, fx.hull().sampleCount());
    }

    @Test
    @DisplayName("a client-claimed cell list is refused and unread")
    void claimCellsUnread() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        int samples = fx.hull().sampleCount();
        List<BlockCell> claimed = List.of(
                new BlockCell(0, 0, 0), new BlockCell(1, 0, 0), new BlockCell(2, 0, 0));
        DamageResult<DamagePlan> result = fx.commands().claimCells(
                DamageOrigin.CLIENT, fx.handle(), claimed);
        assertEquals(DamageFaultCode.UNAUTHORIZED_ORIGIN, result.fault().orElseThrow().code());
        assertEquals(samples, fx.hull().sampleCount());
    }

    @Test
    @DisplayName("neither the hit nor the command surface lets a caller name cells or outcomes")
    void hitHasNoCellList() {
        List<String> names = Arrays.stream(DamageHit.class.getRecordComponents())
                .map(RecordComponent::getName)
                .toList();
        assertTrue(names.contains("impact"));
        assertTrue(names.contains("energy"));
        assertTrue(names.stream().noneMatch(name -> name.equals("cells") || name.contains("mutation")
                || name.contains("component") || name.contains("outcome")));
        // Nor can a caller hand in the protection verdict: the pipeline holds the policy.
        assertTrue(Arrays.stream(DamageCommands.class.getMethods())
                .filter(method -> method.getName().equals("resolve"))
                .flatMap(method -> Arrays.stream(method.getParameterTypes()))
                .noneMatch(type -> type.getSimpleName().equals("ProtectionVerdict")));
    }

    @Test
    @DisplayName("malformed hits are refused at construction")
    void malformedHit() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        assertThrows(IllegalArgumentException.class, () -> new DamageHit(
                fx.handle(), 1L, CENTRE, Optional.empty(),
                -1, 0, 0, DamageKind.RAY, 0, "negative-energy", 1L));
        assertThrows(IllegalArgumentException.class, () -> new DamageHit(
                fx.handle(), 1L, CENTRE, Optional.empty(),
                1, 0, 1001, DamageKind.RAY, 0, "bypass-over-1000", 1L));
        assertThrows(IllegalArgumentException.class, () -> new DamageHit(
                fx.handle(), 0L, CENTRE, Optional.empty(),
                1, 0, 0, DamageKind.RAY, 0, "no-frame", 1L));
        assertThrows(IllegalArgumentException.class, () -> new DamageHit(
                fx.handle(), 1L, CENTRE, Optional.empty(),
                1, 0, 0, DamageKind.RAY, 4, "ray-with-a-radius", 1L));
        assertThrows(IllegalArgumentException.class, () -> new DamageHit(
                fx.handle(), 1L, CENTRE, Optional.empty(),
                MaterialProfile.MAX_ENERGY + 1, 0, 0, DamageKind.BLAST, 1, "over-energy", 1L));
        assertThrows(IllegalArgumentException.class, () -> new DamageHit(
                fx.handle(), 1L, CENTRE, Optional.empty(),
                1, 0, 0, DamageKind.RAY, 0, "  ", 1L));
        assertThrows(IllegalArgumentException.class, () -> new DamageHit(
                fx.handle(), 1L, CENTRE, Optional.empty(),
                1, 0, 0, DamageKind.RAY, 0, "zero-sequence", 0L));
    }

    @Test
    @DisplayName("a blast radius past the server's configured cap never enumerates a cell")
    void radiusCap() {
        DamageFixture.Fixture tight = DamageFixture.of(
                new dev.voidcraft.model.ship.ShipHandle(
                        new dev.voidcraft.model.ship.ShipKey(1L),
                        dev.voidcraft.model.ship.ShipEpoch.INITIAL),
                new DamageConfig(dev.voidcraft.model.damage.DamageTier.S, 2, 256, 8, 768, 1024),
                dev.voidcraft.model.damage.ProtectionPolicy.ALLOW_ALL,
                Optional.empty());
        tight.hull().put(new BlockCell(0, 0, 0), DamageFixture.THIN);
        int samples = tight.hull().sampleCount();
        assertEquals(DamageFaultCode.INVALID_HIT, tight.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.blast(tight.handle(), 1L, CENTRE, 8, 3)).fault().orElseThrow().code());
        assertEquals(samples, tight.hull().sampleCount());
        assertTrue(tight.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.blast(tight.handle(), 2L, CENTRE, 8, 2)).isAvailable());
    }

    @Test
    @DisplayName("CLIENT commit is refused and mutates nothing")
    void clientCommit() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THIN);
        DamagePlan plan = fx.commands().resolve(
                DamageOrigin.SERVER, DamageFixture.ray(fx.handle(), 1L, CENTRE, 4)).orElseThrow();
        assertEquals(DamageFaultCode.UNAUTHORIZED_ORIGIN, fx.commands()
                .commit(DamageOrigin.CLIENT, plan, new TickStamp(1L)).fault().orElseThrow().code());
        assertEquals(DamageFaultCode.UNAUTHORIZED_ORIGIN, fx.pipeline()
                .commit(DamageOrigin.CLIENT, plan, new TickStamp(1L)).fault().orElseThrow().code());
        assertEquals(1, fx.hull().occupiedCount());
    }

    @Test
    @DisplayName("out-of-order sequences fail closed in both directions")
    void reordered() {
        DamageFixture.Fixture fx = DamageFixture.tierS();
        for (int x = 0; x < 4; x++) {
            fx.hull().put(new BlockCell(x, 0, 0), DamageFixture.THIN);
        }
        assertTrue(fx.commands().resolve(
                DamageOrigin.SERVER, DamageFixture.ray(fx.handle(), 5L, CENTRE, 1)).isAvailable());
        // Anything at or below the watermark is refused, however plausible it looks.
        for (long stale : new long[] {1L, 4L, 5L}) {
            assertEquals(DamageFaultCode.STALE_SEQUENCE, fx.commands().resolve(
                    DamageOrigin.SERVER,
                    DamageFixture.ray(fx.handle(), stale, CENTRE, 1)).fault().orElseThrow().code());
        }
        assertTrue(fx.commands().resolve(
                DamageOrigin.SERVER, DamageFixture.ray(fx.handle(), 6L, CENTRE, 1)).isAvailable());
    }
}
