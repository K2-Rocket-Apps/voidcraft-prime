package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.devcommand.ShipLintFinding;
import dev.voidcraft.application.devcommand.ShipLintSeverity;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentOrigin;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.power.PowerNetworkAggregates;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeContribution;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ShipLintShieldTest {

    private static final ShipKey SHIP = new ShipKey(1);
    private static final PowerNodeId GENERATOR = new PowerNodeId(1);
    private static final PowerNetworkId NETWORK = new PowerNetworkId(1);

    @Test
    void bareRegionFailsAtItsShipLocalFace() {
        Rig rig = rig();
        EnumMap<ShieldRegion, ShieldRegionState> regions = new EnumMap<>(rig.bank().regions());
        regions.put(ShieldRegion.AFT, regions.get(ShieldRegion.AFT).withEmitters(List.of()));
        ShieldBankSnapshot broken = new ShieldBankSnapshot(SHIP, 1,
                rig.bank().geometry(), regions);

        ShipLintFinding finding = ShipLintShield.check(broken, rig.emitters(), power()).stream()
                .filter(f -> f.code().equals("shield.region_bare"))
                .findFirst().orElseThrow();

        assertEquals(ShipLintSeverity.FAIL, finding.severity());
        assertEquals(new BlockCell(0, 0, -16), finding.cell().orElseThrow());
    }

    @Test
    void bareRegionRemainsAFailureWhenPowerTopologyIsUnpublished() {
        Rig rig = rig();
        EnumMap<ShieldRegion, ShieldRegionState> regions = new EnumMap<>(rig.bank().regions());
        regions.put(ShieldRegion.AFT, regions.get(ShieldRegion.AFT).withEmitters(List.of()));
        ShieldBankSnapshot broken = new ShieldBankSnapshot(SHIP, 1,
                rig.bank().geometry(), regions);

        List<ShipLintFinding> findings = ShipLintShield.check(
                broken, rig.emitters(), Optional.empty());

        assertTrue(findings.stream().anyMatch(f -> f.code().equals("shield.region_bare")
                && f.severity() == ShipLintSeverity.FAIL
                && f.cell().equals(Optional.of(new BlockCell(0, 0, -16)))));
        assertTrue(findings.stream().anyMatch(f -> f.code().equals("shield.power_unpublished")
                && f.severity() == ShipLintSeverity.WARN));
    }

    @Test
    void isolatedEmitterFailsAtItsComponentCell() {
        Rig rig = rig();
        List<ComponentRecord> moved = new ArrayList<>(rig.emitters());
        ComponentRecord aft = moved.get(1);
        BlockCell isolatedCell = new BlockCell(100, 2, 3);
        moved.set(1, record(aft.key(), isolatedCell));

        ShipLintFinding finding = ShipLintShield.check(rig.bank(), moved, power()).stream()
                .filter(f -> f.code().equals("shield.emitter_unpowered"))
                .findFirst().orElseThrow();

        assertEquals(ShipLintSeverity.FAIL, finding.severity());
        assertEquals(isolatedCell, finding.cell().orElseThrow());
    }

    @Test
    void unequalEmitterCountsFailTheUnderpopulatedRegion() {
        Rig rig = rig();
        EnumMap<ShieldRegion, ShieldRegionState> regions = new EnumMap<>(rig.bank().regions());
        ComponentKey extra = new ComponentKey(100);
        regions.put(ShieldRegion.FORWARD,
                regions.get(ShieldRegion.FORWARD).withEmitters(List.of(new ComponentKey(1), extra)));
        List<ComponentRecord> emitters = new ArrayList<>(rig.emitters());
        emitters.add(record(extra, new BlockCell(1, 0, 0)));

        List<ShipLintFinding> findings = ShipLintShield.check(
                new ShieldBankSnapshot(SHIP, 1, rig.bank().geometry(), regions), emitters,
                power());

        assertTrue(findings.stream().anyMatch(f -> f.code().equals("shield.region_imbalanced")
                && f.severity() == ShipLintSeverity.FAIL
                && f.cell().isPresent()));
    }

    @Test
    void balancedPoweredBankHasNoFailures() {
        Rig rig = rig();

        List<ShipLintFinding> findings = ShipLintShield.check(
                rig.bank(), rig.emitters(), power());

        assertTrue(findings.stream().noneMatch(f -> f.severity() == ShipLintSeverity.FAIL),
                findings.toString());
        assertTrue(findings.stream().allMatch(f -> f.severity() == ShipLintSeverity.PASS),
                findings.toString());
        assertTrue(findings.stream().anyMatch(f -> f.code().equals("shield.regions_ready")));
    }

    private static Rig rig() {
        EnumMap<ShieldRegion, ShieldRegionState> regions = new EnumMap<>(ShieldRegion.class);
        List<ComponentRecord> emitters = new ArrayList<>();
        int index = 1;
        for (ShieldRegion region : ShieldRegion.values()) {
            ComponentKey key = new ComponentKey(index++);
            regions.put(region, ShieldRegionState.charged(region, 100)
                    .withEmitters(List.of(key)));
            ModelVector axis = region.outwardAxis();
            emitters.add(record(key, new BlockCell(
                    (int) axis.x(), (int) axis.y(), (int) axis.z())));
        }
        return new Rig(new ShieldBankSnapshot(SHIP, 1,
                ShieldFieldGeometry.standard(), regions), emitters);
    }

    private static ComponentRecord record(ComponentKey key, BlockCell cell) {
        return new ComponentRecord(key, SHIP, ShieldEmitterTypes.EMITTER,
                ComponentOrigin.PHYSICAL,
                new ComponentPlacement(cell, new ModelVector(0, 0, 1)),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                new ComponentRevision(1), Optional.empty(), new TickStamp(1),
                ComponentCause.DISCOVERY);
    }

    private static PowerPublishedView power() {
        return new PowerPublishedView(SHIP, 1, true, false,
                Map.of(GENERATOR, NETWORK), Map.of(NETWORK, List.of(GENERATOR)),
                Map.of(NETWORK, new PowerNetworkAggregates(NETWORK, 10, 0, 0, 0, 0, 1)),
                Map.of(), Map.of(GENERATOR,
                        new PowerNodeContribution(PowerNodeRole.GENERATOR, 10,
                                new BlockCell(0, 0, 0))));
    }

    private record Rig(ShieldBankSnapshot bank, List<ComponentRecord> emitters) {
    }
}
