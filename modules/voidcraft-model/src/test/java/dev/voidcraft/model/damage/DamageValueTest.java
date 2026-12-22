package dev.voidcraft.model.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
    @DisplayName("the shield split is exact, and the bypass share floors")
    void energyIdentities() {
        EnergyAccount shield = EnergyAccount.afterShield(100, 30, 200);
        assertEquals(20, shield.bypassed());
        assertEquals(30, shield.shieldAbsorbed());
        assertEquals(70, shield.residual());
        EnergyAccount hull = shield.withHull(10, 40, 15, 5);
        assertEquals(100, hull.incoming());
        assertEquals(70, hull.residual());

        // The bypass share is floor(incoming * permille / 1000). A hit too small to carry a whole
        // unit past the shield carries none, which is the documented rounding rule.
        assertEquals(0, EnergyAccount.afterShield(1, 0, 999).bypassed());
        assertEquals(1, EnergyAccount.afterShield(1, 0, 1000).bypassed());
        assertEquals(2, EnergyAccount.afterShield(7, 0, 333).bypassed());
        // A shield cap larger than what reaches it absorbs only what reached it.
        assertEquals(8, EnergyAccount.afterShield(10, 500, 200).shieldAbsorbed());
        assertEquals(2, EnergyAccount.afterShield(10, 500, 200).residual());
    }

    @Test
    @DisplayName("a hull field takes after the shield and before the blocks, and the ledger still balances (ADR-0148)")
    void hullFieldSitsBetweenShieldAndHull() {
        EnergyAccount shield = EnergyAccount.afterShield(1000, 300, 0);
        EnergyAccount field = shield.withField(450);
        assertEquals(300, field.shieldAbsorbed());
        assertEquals(450, field.fieldAbsorbed());
        assertEquals(250, field.residual());
        assertEquals(250, field.leftoverExit());
        EnergyAccount hull = field.withHull(50, 150, 30, 20);
        assertEquals(450, hull.fieldAbsorbed(), "the hull spend keeps the field's share");
        assertEquals(1000, hull.shieldAbsorbed() + hull.fieldAbsorbed() + hull.residual());
        // A field larger than what reached the hull takes only what reached it.
        assertEquals(700, EnergyAccount.afterShield(1000, 300, 0).withField(5000).fieldAbsorbed());
        assertEquals(0, EnergyAccount.afterShield(1000, 300, 0).withField(5000).residual());
        // Every account built before hull fields reads as having met none.
        assertEquals(0, new EnergyAccount(10, 3, 0, 7, 7, 0, 0, 0).fieldAbsorbed());
        assertThrows(IllegalArgumentException.class, () -> new EnergyAccount(10, 3, 0, 6, 6, 0, 0, 0, 2));
        assertThrows(IllegalStateException.class, () -> hull.withField(10), "after the hull spend is too late");
    }

    @Test
    @DisplayName("an account that breaks either identity cannot be constructed")
    void identitiesAreEnforced() {
        assertThrows(IllegalArgumentException.class,
                () -> new EnergyAccount(10, 3, 0, 6, 6, 0, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new EnergyAccount(10, 3, 0, 7, 6, 0, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new EnergyAccount(10, 3, 11, 7, 7, 0, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new EnergyAccount(10, -1, 0, 11, 11, 0, 0, 0));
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
        assertFalse(profile.secondary().detonates());
        assertThrows(IllegalArgumentException.class, () -> catalog.profileOf(BlockTypeId.AIR));
        assertEquals(0, catalog.size());
    }

    @Test
    @DisplayName("material balance boundaries are enforced at construction")
    void balanceBoundaries() {
        MaterialId id = new MaterialId("voidcraft", "probe");
        // The binding constraint is the destroy cost, not any single field: a profile may sit
        // exactly on the energy boundary, and one unit past it is refused.
        MaterialProfile onTheBoundary = new MaterialProfile(
                id, 1, 1, MaterialProfile.MAX_ARMOR_CLASS, BlockTypeId.AIR);
        assertEquals(MaterialProfile.MAX_ENERGY, onTheBoundary.destroyCost());
        // The armour endpoint is reachable, so the range is a real range and not a number no
        // profile could ever hold.
        assertThrows(IllegalArgumentException.class,
                () -> new MaterialProfile(id, 1, 2, MaterialProfile.MAX_ARMOR_CLASS, BlockTypeId.AIR));
        assertThrows(IllegalArgumentException.class,
                () -> new MaterialProfile(id, 0, 1, 0, BlockTypeId.AIR));
        assertThrows(IllegalArgumentException.class,
                () -> new MaterialProfile(id, MaterialProfile.MAX_INTEGRITY + 1, 1, 0, BlockTypeId.AIR));
        assertThrows(IllegalArgumentException.class,
                () -> new MaterialProfile(id, 1, 0, 0, BlockTypeId.AIR));
        assertThrows(IllegalArgumentException.class,
                () -> new MaterialProfile(id, 1, MaterialProfile.MAX_TOUGHNESS + 1, 0, BlockTypeId.AIR));
        assertThrows(IllegalArgumentException.class,
                () -> new MaterialProfile(id, 1, 1, -1, BlockTypeId.AIR));
        assertThrows(IllegalArgumentException.class,
                () -> new MaterialProfile(id, 1, 1, MaterialProfile.MAX_ARMOR_CLASS + 1, BlockTypeId.AIR));
        // A profile whose destroy cost leaves the declared energy boundary is refused outright.
        assertThrows(IllegalArgumentException.class, () -> new MaterialProfile(
                id, MaterialProfile.MAX_INTEGRITY, MaterialProfile.MAX_TOUGHNESS,
                MaterialProfile.MAX_ARMOR_CLASS, BlockTypeId.AIR));
    }

    @Test
    @DisplayName("a secondary blast needs both a radius and energy, and stays inside the cap")
    void secondaryBoundaries() {
        assertFalse(SecondaryBlast.NONE.detonates());
        assertTrue(new SecondaryBlast(2, 12).detonates());
        assertThrows(IllegalArgumentException.class, () -> new SecondaryBlast(2, 0));
        assertThrows(IllegalArgumentException.class, () -> new SecondaryBlast(0, 12));
        assertThrows(IllegalArgumentException.class,
                () -> new SecondaryBlast(DamageConfig.RADIUS_CEILING + 1, 12));
        assertThrows(IllegalArgumentException.class, () -> new SecondaryBlast(-1, 12));
    }

    @Test
    @DisplayName("server configuration is validated, and its defaults are ADR-0020's numbers")
    void configuration() {
        DamageConfig defaults = DamageConfig.defaults(DamageTier.S);
        assertEquals(16, defaults.maxBlastRadiusCells());
        assertEquals(256, defaults.partitionVisitBudget());
        assertEquals(8, defaults.maxResolvesPerShipPerTick());
        assertEquals(768, defaults.serverUnitsPerTick());
        assertEquals(1024, defaults.maxScanCellsPerHit());
        assertThrows(IllegalArgumentException.class,
                () -> new DamageConfig(DamageTier.S, 16, 256, 8, 768, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new DamageConfig(DamageTier.S, 16, 256, 8, 768, DamageConfig.SCAN_CEILING + 1));
        assertEquals(DamageBudget.forTier(DamageTier.S), defaults.budget());
        assertThrows(IllegalArgumentException.class,
                () -> new DamageConfig(DamageTier.S, DamageConfig.RADIUS_CEILING + 1, 256, 8, 768, 1024));
        assertThrows(IllegalArgumentException.class,
                () -> new DamageConfig(DamageTier.S, 16, 0, 8, 768, 1024));
        assertThrows(IllegalArgumentException.class,
                () -> new DamageConfig(DamageTier.S, 16, DamageConfig.PARTITION_CEILING + 1, 8, 768, 1024));
        assertThrows(IllegalArgumentException.class,
                () -> new DamageConfig(DamageTier.S, 16, 256, 0, 768, 1024));
        assertThrows(IllegalArgumentException.class,
                () -> new DamageConfig(DamageTier.S, 16, 256, DamageConfig.RATE_CEILING + 1, 768, 1024));
        // A server total below one tier's largest single plan makes forward progress impossible.
        assertThrows(IllegalArgumentException.class,
                () -> new DamageConfig(DamageTier.S, 16, 256, 8, 95, 1024));
    }

    @Test
    @DisplayName("every damage fault code is pinned and classified")
    void faultCodesPinned() {
        assertEquals(14, DamageFaultCode.values().length);
        EnumSet<DamageFaultCode> codes = EnumSet.allOf(DamageFaultCode.class);
        assertTrue(codes.contains(DamageFaultCode.UNAUTHORIZED_ORIGIN));
        assertEquals(FaultClass.DEGRADED, DamageFaultCode.UNAUTHORIZED_ORIGIN.faultClass());
        assertTrue(codes.contains(DamageFaultCode.INTERNAL_INGRESS_FORBIDDEN));
        assertEquals(FaultClass.DEGRADED, DamageFaultCode.INTERNAL_INGRESS_FORBIDDEN.faultClass());
        assertEquals(FaultClass.TRANSIENT, DamageFaultCode.BUDGET_DEFERRED.faultClass());
        assertEquals(FaultClass.TRANSIENT, DamageFaultCode.SERVER_BUDGET_DEFERRED.faultClass());
        assertEquals(FaultClass.TRANSIENT, DamageFaultCode.TOPOLOGY_DEFERRED.faultClass());
        assertEquals(FaultClass.TRANSIENT, DamageFaultCode.REGION_NOT_RESIDENT.faultClass());
        assertEquals(FaultClass.DEGRADED, DamageFaultCode.STATE_CAPACITY.faultClass());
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
        SplitObservation connected = new SplitObservation(PartitionVerdict.CONNECTED, 2, 256);
        assertTrue(DamageOwnershipPolicy.successorToMigrate(
                connected, Optional.of(successor)).isEmpty());
    }

    @Test
    @DisplayName("tier budgets match ADR-0003's two mutation columns, in the declared order")
    void tierBudgets() {
        assertEquals(new DamageBudget(64, 96), DamageBudget.forTier(DamageTier.S));
        assertEquals(new DamageBudget(192, 384), DamageBudget.forTier(DamageTier.L));
        assertEquals(new DamageBudget(320, 640), DamageBudget.forTier(DamageTier.M));
        assertEquals(new DamageBudget(256, 512), DamageBudget.forTier(DamageTier.FLEET));
        for (DamageTier tier : DamageTier.values()) {
            DamageBudget budget = DamageBudget.forTier(tier);
            assertTrue(budget.maxSinglePlan() > budget.commitUnitsPerTick(),
                    tier + " must keep the forward-progress exception reachable");
        }
        // The inverted ordering ADR-0003's checker refuses is refused here too.
        assertThrows(IllegalArgumentException.class, () -> DamageBudget.of(96, 64));
        assertThrows(IllegalArgumentException.class, () -> DamageBudget.of(0, 64));
    }

    @Test
    @DisplayName("a ray hit and a secondary blast declare different follow-up rights")
    void kindRights() {
        assertFalse(DamageKind.RAY.enumeratesVolume());
        assertTrue(DamageKind.BLAST.enumeratesVolume());
        assertTrue(DamageKind.SECONDARY_BLAST.enumeratesVolume());
        assertTrue(DamageKind.RAY.mayProposeSecondary());
        assertTrue(DamageKind.BLAST.mayProposeSecondary());
        assertFalse(DamageKind.SECONDARY_BLAST.mayProposeSecondary());
        assertFalse(DamageKind.ENVIRONMENT.enumeratesVolume());
        assertFalse(DamageKind.ENVIRONMENT.mayProposeSecondary());
    }

    @Test
    @DisplayName("a proposal needs a detonating material and a real cause")
    void secondaryProposal() {
        dev.voidcraft.model.space.BlockCell cell = new dev.voidcraft.model.space.BlockCell(1, 2, 3);
        SecondaryProposal proposal = new SecondaryProposal(cell, new SecondaryBlast(2, 12), "shell");
        assertEquals(cell, proposal.cell());
        assertThrows(IllegalArgumentException.class,
                () -> new SecondaryProposal(cell, SecondaryBlast.NONE, "shell"));
        assertThrows(IllegalArgumentException.class,
                () -> new SecondaryProposal(cell, new SecondaryBlast(2, 12), " "));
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
