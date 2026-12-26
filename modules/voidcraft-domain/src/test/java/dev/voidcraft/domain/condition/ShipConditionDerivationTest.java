package dev.voidcraft.domain.condition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.alert.ShipAlertCondition;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentOrigin;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.condition.ShipCondition;
import dev.voidcraft.model.condition.SystemFamily;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerDegradeReason;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.shield.ShieldAlarmCause;
import dev.voidcraft.model.shield.ShieldPowerView;
import dev.voidcraft.model.shield.ShieldQuadrantStatus;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0068's severity policy, one failure at a time: each committed input on its own raises the
 * condition it should, at the level the policy names, and nothing at all reads nominal.
 */
class ShipConditionDerivationTest {

    private static final ShipKey SHIP = new ShipKey(7L);
    private static final ComponentTypeId BEAM = new ComponentTypeId("voidcraft", "weapon/beam_mount");
    private static final ComponentTypeId SEARCH = new ComponentTypeId("voidcraft", "sensor/search_array");
    private static final ComponentTypeId GENERATOR = new ComponentTypeId("voidcraft", "power/generator");
    private static final ComponentTypeId THRUSTER = new ComponentTypeId("voidcraft", "thruster/maneuvering");

    @Test
    @DisplayName("a ship about which nothing is wrong is nominal")
    void nothingWrongIsNominal() {
        ShipCondition condition = ShipConditionDerivation.derive(ShipConditionDerivation.Inputs.empty(SHIP, 1L));
        assertEquals(AlertLevel.NOMINAL, condition.level());
        assertTrue(condition.causes().isEmpty());
    }

    @Test
    @DisplayName("every weapon lost is critical; one of two lost is a warning; one worn is a caution")
    void weaponsByHowMuchIsLost() {
        assertEquals(AlertLevel.CRITICAL, derive(family(SystemFamily.WEAPONS, 2,
                impaired(1, BEAM, ComponentOperatingState.DESTROYED),
                impaired(2, BEAM, ComponentOperatingState.INOPERATIVE))).levelOf(ShipAlertKind.WEAPONS_DAMAGED));
        ShipCondition half = derive(family(SystemFamily.WEAPONS, 2,
                impaired(1, BEAM, ComponentOperatingState.DESTROYED)));
        assertEquals(AlertLevel.WARNING, half.level());
        assertEquals(1, half.count(ShipAlertKind.WEAPONS_DAMAGED));
        assertEquals(AlertLevel.CAUTION, derive(family(SystemFamily.WEAPONS, 2,
                impaired(1, BEAM, ComponentOperatingState.DEGRADED))).level());
    }

    @Test
    @DisplayName("sensors, generators and propulsion each go critical when every core piece is gone")
    void everyCapabilityGoesCriticalWhenLost() {
        assertEquals(AlertLevel.CRITICAL, derive(family(SystemFamily.SENSORS, 1,
                impaired(3, SEARCH, ComponentOperatingState.DESTROYED))).levelOf(ShipAlertKind.SENSORS_DAMAGED));
        assertEquals(AlertLevel.CRITICAL, derive(family(SystemFamily.POWER, 1,
                impaired(4, GENERATOR, ComponentOperatingState.DESTROYED))).levelOf(ShipAlertKind.POWER_DAMAGED));
        assertEquals(AlertLevel.CRITICAL, derive(family(SystemFamily.PROPULSION, 1,
                impaired(5, THRUSTER, ComponentOperatingState.DESTROYED))).levelOf(ShipAlertKind.PROPULSION_OFFLINE));
    }

    @Test
    @DisplayName("a worn thruster is owed a repair, not a PROPULSION OFFLINE alarm")
    void wornThrusterIsNotOffline() {
        ShipCondition condition = derive(family(SystemFamily.PROPULSION, 2,
                impaired(5, THRUSTER, ComponentOperatingState.DEGRADED)));
        assertFalse(condition.has(ShipAlertKind.PROPULSION_OFFLINE));
        assertEquals(AlertLevel.CAUTION, condition.levelOf(ShipAlertKind.SYSTEMS_DAMAGED));
    }

    @Test
    @DisplayName("a durable breach is critical, whether or not air is still leaving")
    void breachIsCritical() {
        ShipCondition condition = ShipConditionDerivation.derive(with(List.of(new BlockCell(1, 2, 3)), 1, List.of()));
        assertEquals(AlertLevel.CRITICAL, condition.level());
        assertTrue(condition.has(ShipAlertKind.HULL_BREACH));
        ShipCondition counted = ShipConditionDerivation.derive(with(List.of(), 40, List.of()));
        assertEquals(AlertLevel.CRITICAL, counted.levelOf(ShipAlertKind.HULL_BREACH), "a count with no cells listed");
    }

    @Test
    @DisplayName("a destroyed block still owed a rebuild is a warning, however much hull is left")
    void destroyedBlockIsAWarning() {
        ShipCondition condition = ShipConditionDerivation.derive(
                with(List.of(), 0, List.of(new BlockCell(0, 0, 0), new BlockCell(0, 0, 1))));
        assertEquals(AlertLevel.WARNING, condition.level());
        assertEquals(2, condition.count(ShipAlertKind.HULL_DAMAGED));
    }

    @Test
    @DisplayName("supply: nothing served is critical, a quarter short a warning, a little short a caution")
    void supplyBands() {
        assertEquals(AlertLevel.CRITICAL, supply(1_000, 50).levelOf(ShipAlertKind.POWER_SUPPLY_LOW));
        assertEquals(AlertLevel.WARNING, supply(1_000, 500).levelOf(ShipAlertKind.POWER_SUPPLY_LOW));
        assertEquals(AlertLevel.CAUTION, supply(1_000, 900).levelOf(ShipAlertKind.POWER_SUPPLY_LOW));
        assertFalse(supply(1_000, 1_000).has(ShipAlertKind.POWER_SUPPLY_LOW));
    }

    @Test
    @DisplayName("intact equipment cut off is listed unpowered; a destroyed consumer is its own damage")
    void unpoweredIsIntactEquipmentOnly() {
        ComponentRecord intact = record(10, SEARCH, ComponentOperatingState.OPERATIONAL, 10);
        ComponentRecord destroyed = record(11, BEAM, ComponentOperatingState.DESTROYED, 0);
        Map<PowerNodeId, PowerConsumerShare> consumers = new LinkedHashMap<>();
        consumers.put(PowerNodeId.ofComponent(intact.key()),
                new PowerConsumerShare(100, 0, PowerPriority.NORMAL, PowerShedReason.ISOLATED));
        consumers.put(PowerNodeId.ofComponent(destroyed.key()),
                new PowerConsumerShare(100, 0, PowerPriority.NORMAL, PowerShedReason.ISOLATED));
        PowerAllocationView view = new PowerAllocationView(SHIP, 1L, PowerDegradeReason.NONE, Map.of(), consumers,
                Map.of(), Map.of(), 200);
        ShipConditionDerivation.Inputs inputs = new ShipConditionDerivation.Inputs(SHIP, 1L,
                dev.voidcraft.model.bridge.BridgeAlertView.nominal(), Optional.empty(), Map.of(), Optional.of(view),
                key -> key.equals(intact.key()) ? Optional.of(intact)
                        : key.equals(destroyed.key()) ? Optional.of(destroyed) : Optional.empty(),
                List.of(), 0, Optional.empty(), Optional.empty(), List.of(), List.of(), InterferenceBand.NONE);
        ShipCondition condition = ShipConditionDerivation.derive(inputs);
        assertEquals(1, condition.unpowered().size(), condition.unpowered().toString());
        assertEquals(intact.key(), condition.unpowered().get(0).component());
        assertEquals(PowerShedReason.ISOLATED, condition.unpowered().get(0).reason());
        assertEquals(AlertLevel.WARNING, condition.levelOf(ShipAlertKind.SYSTEMS_UNPOWERED),
                "cut off from every generator is a warning");
        assertEquals(AlertLevel.CRITICAL, condition.levelOf(ShipAlertKind.POWER_SUPPLY_LOW));
    }

    @Test
    @DisplayName("an unsolvable allocation says nothing about supply")
    void degradedAllocationIsNotASupplyClaim() {
        PowerAllocationView view = new PowerAllocationView(SHIP, 1L, PowerDegradeReason.DIRTY, Map.of(),
                Map.of(new PowerNodeId(3L),
                        new PowerConsumerShare(100, 0, PowerPriority.NORMAL, PowerShedReason.DEGRADED)),
                Map.of(), Map.of(), 100);
        ShipConditionDerivation.Inputs inputs = new ShipConditionDerivation.Inputs(SHIP, 1L,
                dev.voidcraft.model.bridge.BridgeAlertView.nominal(), Optional.empty(), Map.of(), Optional.of(view),
                key -> Optional.empty(), List.of(), 0, Optional.empty(), Optional.empty(), List.of(), List.of(),
                InterferenceBand.NONE);
        assertEquals(AlertLevel.NOMINAL, ShipConditionDerivation.derive(inputs).level());
    }

    @Test
    @DisplayName("a raised face at 0% is a warning; every raised face down is critical; a lowered face is nothing")
    void shieldFaces() {
        Map<ShieldRegion, ShieldQuadrantStatus> regions = new EnumMap<>(ShieldRegion.class);
        for (ShieldRegion region : ShieldRegion.values()) {
            regions.put(region, face(region, region == ShieldRegion.STARBOARD ? 0.0 : 100.0, true));
        }
        ShipCondition one = shields(regions);
        assertEquals(AlertLevel.WARNING, one.levelOf(ShipAlertKind.SHIELD_FAULT));
        assertEquals(1, one.count(ShipAlertKind.SHIELD_FAULT));
        for (ShieldRegion region : ShieldRegion.values()) {
            regions.put(region, face(region, 0.0, true));
        }
        assertEquals(AlertLevel.CRITICAL, shields(regions).levelOf(ShipAlertKind.SHIELD_FAULT));
        for (ShieldRegion region : ShieldRegion.values()) {
            regions.put(region, face(region, 0.0, false));
        }
        assertEquals(AlertLevel.NOMINAL, shields(regions).level(), "lowered by the crew is not a fault");
    }

    @Test
    @DisplayName("the level is always the worst cause's clamped level")
    void levelIsTheWorstCause() {
        ShipCondition condition = ShipConditionDerivation.derive(new ShipConditionDerivation.Inputs(SHIP, 1L,
                dev.voidcraft.model.bridge.BridgeAlertView.nominal(), Optional.empty(),
                Map.of(SystemFamily.WEAPONS, family(SystemFamily.WEAPONS, 3,
                        impaired(1, BEAM, ComponentOperatingState.DEGRADED)).get(SystemFamily.WEAPONS)),
                Optional.empty(), key -> Optional.empty(), List.of(), 0, Optional.empty(), Optional.empty(),
                List.of(), List.of(new ComponentKey(9L)), InterferenceBand.SEVERE));
        assertEquals(ShipCondition.levelOf(condition.causes()), condition.level());
        assertEquals(AlertLevel.WARNING, condition.level());
        for (ShipAlertCondition cause : condition.causes()) {
            assertTrue(cause.kind().clamp(cause.level()).compareTo(condition.level()) <= 0);
        }
    }

    @Test
    @DisplayName("a hull held by a tractor beam is a caution, a warning past half strain, and never names who")
    void tractorHeldIsAConditionThatNamesNoSource() {
        assertEquals(AlertLevel.NOMINAL, held(Optional.empty()).level(), "nobody holding it is nothing");
        ShipCondition light = held(Optional.of(0.1));
        assertEquals(AlertLevel.CAUTION, light.level());
        assertEquals(AlertLevel.CAUTION, light.levelOf(ShipAlertKind.TRACTOR_HELD));
        assertEquals(AlertLevel.WARNING,
                held(Optional.of(ShipConditionDerivation.TRACTOR_HELD_WARNING_STRAIN))
                        .levelOf(ShipAlertKind.TRACTOR_HELD));
        assertEquals(AlertLevel.WARNING, held(Optional.of(0.95)).level());
        for (ShipAlertCondition cause : held(Optional.of(0.95)).causes()) {
            assertTrue(cause.subject().isEmpty(), "the held crew is not told which hull holds it: " + cause);
        }
    }

    @Test
    @DisplayName("heat and radiation raise their own causes, so lights, HUD and automation hear them")
    void environmentRaisesCauses() {
        dev.voidcraft.model.environment.EnvironmentTuning tuning =
                dev.voidcraft.model.environment.EnvironmentTuning.defaults();
        dev.voidcraft.model.environment.ShipEnvironmentBook book =
                new dev.voidcraft.model.environment.ShipEnvironmentBook();
        book.restore(SHIP, dev.voidcraft.model.environment.ShipThermalState.atCelsius(150.0, 60.0),
                dev.voidcraft.model.environment.CrewDoseState.NONE, 0L);
        book.sample(SHIP, 20L, new dev.voidcraft.model.environment.StellarExposure(
                500.0, 1_000, Optional.empty(), 0.0), dev.voidcraft.model.environment.EnvironmentProtection.NONE,
                tuning);
        var readout = dev.voidcraft.model.environment.EnvironmentReadout.of(
                book.reading(SHIP).orElseThrow(), tuning);
        ShipCondition condition = ShipConditionDerivation.derive(
                with(List.of(), 0, List.of()).withEnvironment(Optional.of(readout)));
        assertEquals(AlertLevel.CRITICAL, condition.levelOf(ShipAlertKind.HULL_HEAT));
        assertEquals(AlertLevel.CRITICAL, condition.levelOf(ShipAlertKind.RADIATION_EXPOSURE));
        assertEquals(AlertLevel.NOMINAL, ShipConditionDerivation.derive(with(List.of(), 0, List.of())).level());
    }

    private static ShipCondition held(Optional<Double> strain) {
        return ShipConditionDerivation.derive(new ShipConditionDerivation.Inputs(SHIP, 1L,
                dev.voidcraft.model.bridge.BridgeAlertView.nominal(), Optional.empty(), Map.of(), Optional.empty(),
                key -> Optional.empty(), List.of(), 0, Optional.empty(), Optional.empty(), List.of(), List.of(),
                InterferenceBand.NONE, strain));
    }

    private static ShipCondition shields(Map<ShieldRegion, ShieldQuadrantStatus> regions) {
        return ShipConditionDerivation.derive(new ShipConditionDerivation.Inputs(SHIP, 1L,
                dev.voidcraft.model.bridge.BridgeAlertView.nominal(), Optional.empty(), Map.of(), Optional.empty(),
                key -> Optional.empty(), List.of(), 0, Optional.of(new ShieldPowerView(SHIP, 1L, regions)),
                Optional.empty(), List.of(), List.of(), InterferenceBand.NONE));
    }

    private static ShieldQuadrantStatus face(ShieldRegion region, double charge, boolean enabled) {
        ShieldRegionState state = new ShieldRegionState(region, 100.0, charge, enabled, false, 5.0,
                List.of(new ComponentKey(100L + region.ordinal())));
        return new ShieldQuadrantStatus(region, state, 100, 1, 10, 10, PowerShedReason.NONE,
                ThermalAlarmLevel.NOMINAL, ShieldAlarmCause.NONE);
    }

    private static ShipCondition supply(int demand, int served) {
        PowerAllocationView view = new PowerAllocationView(SHIP, 1L, PowerDegradeReason.NONE, Map.of(),
                Map.of(new PowerNodeId(3L), new PowerConsumerShare(demand, served, PowerPriority.NORMAL,
                        served < demand ? PowerShedReason.PRIORITY : PowerShedReason.NONE)),
                Map.of(), Map.of(), 0);
        return ShipConditionDerivation.derive(new ShipConditionDerivation.Inputs(SHIP, 1L,
                dev.voidcraft.model.bridge.BridgeAlertView.nominal(), Optional.empty(), Map.of(), Optional.of(view),
                key -> Optional.empty(), List.of(), 0, Optional.empty(), Optional.empty(), List.of(), List.of(),
                InterferenceBand.NONE));
    }

    private static ShipConditionDerivation.Inputs with(List<BlockCell> breaches, int breachCount,
            List<BlockCell> destroyed) {
        return new ShipConditionDerivation.Inputs(SHIP, 1L, dev.voidcraft.model.bridge.BridgeAlertView.nominal(),
                Optional.empty(), Map.of(), Optional.empty(), key -> Optional.empty(), breaches, breachCount,
                Optional.empty(), Optional.empty(), destroyed, List.of(), InterferenceBand.NONE);
    }

    private static ShipCondition derive(Map<SystemFamily, ComponentConditionLedger.FamilyCondition> families) {
        return ShipConditionDerivation.derive(new ShipConditionDerivation.Inputs(SHIP, 1L,
                dev.voidcraft.model.bridge.BridgeAlertView.nominal(), Optional.empty(), families, Optional.empty(),
                key -> Optional.empty(), List.of(), 0, Optional.empty(), Optional.empty(), List.of(), List.of(),
                InterferenceBand.NONE));
    }

    private static Map<SystemFamily, ComponentConditionLedger.FamilyCondition> family(
            SystemFamily family, int installed, ComponentConditionLedger.Impaired... impaired) {
        int coreLost = 0;
        for (ComponentConditionLedger.Impaired each : impaired) {
            if (each.core() && each.lost()) {
                coreLost++;
            }
        }
        return Map.of(family, new ComponentConditionLedger.FamilyCondition(installed, installed, coreLost,
                List.of(impaired)));
    }

    private static ComponentConditionLedger.Impaired impaired(long key, ComponentTypeId type,
            ComponentOperatingState state) {
        return new ComponentConditionLedger.Impaired(new ComponentKey(key), type, new BlockCell(0, 0, (int) key), state,
                SystemFamily.core(type));
    }

    private static ComponentRecord record(long key, ComponentTypeId type, ComponentOperatingState state, int health) {
        return new ComponentRecord(new ComponentKey(key), SHIP, type, ComponentOrigin.EXPLICIT,
                new ComponentPlacement(new BlockCell(0, 0, (int) key), new ModelVector(0, 0, 1)),
                new ComponentHealth(health, 10), state, new ComponentRevision(1L), Optional.empty(), new TickStamp(1L),
                ComponentCause.EXPLICIT_MUTATION);
    }
}
