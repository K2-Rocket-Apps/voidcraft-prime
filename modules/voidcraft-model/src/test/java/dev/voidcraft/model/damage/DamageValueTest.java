package dev.voidcraft.model.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.fault.FaultClass;
import dev.voidcraft.model.ship.ShipKey;
import java.util.EnumSet;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DamageValueTest {

    @Test
    @DisplayName("shield then hull identities hold for a representative split")
    void energyIdentities() {
        EnergyAccount shield = EnergyAccount.afterShield(100, 30, 200);
        assertEquals(20, shield.bypassed());
        assertEquals(30, shield.shieldAbsorbed());
        assertEquals(70, shield.residual());
        EnergyAccount hull = shield.withHull(10, 40, 15, 5);
        assertEquals(100, hull.incoming());
        assertEquals(70, hull.armorSpent() + hull.toughnessSpent() + hull.leftoverExit() + hull.stopped());
    }

    @Test
    @DisplayName("unknown block types receive the default profile, not Minecraft hardness")
    void unknownDefault() {
        MaterialCatalog catalog = new MaterialCatalog();
        MaterialProfile profile = catalog.profileOf(new BlockTypeId("minecraft", "obsidian"));
        assertEquals(MaterialCatalog.DEFAULT, profile);
        assertEquals(1, profile.integrity());
        assertEquals(1, profile.toughness());
        assertEquals(0, profile.armorClass());
        assertEquals(BlockTypeId.AIR, profile.remnant());
        assertThrows(IllegalArgumentException.class, () -> catalog.profileOf(BlockTypeId.AIR));
    }

    @Test
    @DisplayName("every damage fault code is pinned and classified")
    void faultCodesPinned() {
        assertEquals(10, DamageFaultCode.values().length);
        EnumSet<DamageFaultCode> codes = EnumSet.allOf(DamageFaultCode.class);
        assertTrue(codes.contains(DamageFaultCode.UNAUTHORIZED_ORIGIN));
        assertEquals(FaultClass.DEGRADED, DamageFaultCode.UNAUTHORIZED_ORIGIN.faultClass());
        assertEquals(FaultClass.TRANSIENT, DamageFaultCode.BUDGET_DEFERRED.faultClass());
        assertEquals(FaultClass.TRANSIENT, DamageFaultCode.REGION_NOT_RESIDENT.faultClass());
    }

    @Test
    @DisplayName("split migration never mints a ship key")
    void ownershipPolicy() {
        SplitObservation disconnected = new SplitObservation(PartitionVerdict.DISCONNECTED, 4, 256);
        assertTrue(DamageOwnershipPolicy.successorToMigrate(disconnected, Optional.empty()).isEmpty());
        ShipKey successor = new ShipKey(9L);
        assertEquals(successor, DamageOwnershipPolicy.successorToMigrate(
                disconnected, Optional.of(successor)).orElseThrow());
        SplitObservation inconclusive = new SplitObservation(PartitionVerdict.INCONCLUSIVE, 256, 256);
        assertTrue(DamageOwnershipPolicy.successorToMigrate(
                inconclusive, Optional.of(successor)).isEmpty());
    }

    @Test
    @DisplayName("tier budgets match ADR-0003 mutation rows")
    void tierBudgets() {
        assertEquals(new DamageBudget(64, 96), DamageBudget.forTier(DamageTier.S));
        assertEquals(new DamageBudget(192, 384), DamageBudget.forTier(DamageTier.L));
        assertEquals(new DamageBudget(320, 640), DamageBudget.forTier(DamageTier.M));
        assertEquals(new DamageBudget(256, 512), DamageBudget.forTier(DamageTier.FLEET));
    }

    @Test
    @DisplayName("journal kinds for weapon hits and damage commits exist")
    void causalKinds() {
        assertEquals(dev.voidcraft.model.telemetry.CausalKind.WEAPON_HIT,
                dev.voidcraft.model.telemetry.CausalKind.valueOf("WEAPON_HIT"));
        assertEquals(dev.voidcraft.model.telemetry.CausalKind.DAMAGE_COMMIT,
                dev.voidcraft.model.telemetry.CausalKind.valueOf("DAMAGE_COMMIT"));
    }
}
