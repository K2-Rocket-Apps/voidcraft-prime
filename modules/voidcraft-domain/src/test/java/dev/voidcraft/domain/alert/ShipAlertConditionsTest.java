package dev.voidcraft.domain.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.alert.ShipAlertCondition;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.alert.ShipAlertSubject;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.bridge.AlertSource;
import dev.voidcraft.model.bridge.BridgeAlert;
import dev.voidcraft.model.bridge.BridgeAlertView;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.ReactorAlarmCause;
import dev.voidcraft.model.propulsion.AccelerationRequest;
import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorDescriptor;
import dev.voidcraft.model.propulsion.ActuatorExclusionReason;
import dev.voidcraft.model.propulsion.ActuatorFeasibility;
import dev.voidcraft.model.propulsion.AllocationOutcome;
import dev.voidcraft.model.propulsion.AllocationResult;
import dev.voidcraft.model.propulsion.FeasibleActuator;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #161's condition half: Issue #19's bridge alerts and a ship's committed propulsion solution
 * renamed into the typed vocabulary, each carrying the own-ship subject its source named.
 *
 * <p>Bridge alerts are built exactly as {@code BridgeAlertSystem} builds them, cause keys included,
 * so a rename here that disagrees with the keys the bridge actually emits fails a test.
 */
class ShipAlertConditionsTest {

    private static final PowerNodeId REACTOR = new PowerNodeId(12L);
    private static final PowerNetworkId NETWORK = new PowerNetworkId(3L);
    private static final ConnectionId VENT = new ConnectionId(44L);
    private static final BlockCell FIRE_CELL = new BlockCell(1, 2, -3);

    @Test
    @DisplayName("a thermal alarm for exhausted or degraded coolant is COOLANT_LOW on its reactor")
    void coolantCausesMapToCoolantLow() {
        for (String cause : List.of("coolant_exhausted", "cooling_degraded")) {
            ShipAlertCondition condition = one(thermal("voidcraft:thermal." + cause, AlertLevel.WARNING));

            assertEquals(ShipAlertKind.COOLANT_LOW, condition.kind(), cause);
            assertEquals(Optional.of(ShipAlertSubject.reactor(REACTOR)), condition.subject());
            assertEquals(AlertLevel.WARNING, condition.level());
        }
    }

    @Test
    @DisplayName("every other thermal alarm is REACTOR_WARNING on its reactor")
    void otherThermalCausesMapToReactorWarning() {
        ShipAlertCondition condition = one(thermal("voidcraft:thermal.thermal_critical", AlertLevel.CRITICAL));

        assertEquals(ShipAlertKind.REACTOR_WARNING, condition.kind());
        assertEquals(Optional.of(ShipAlertSubject.reactor(REACTOR)), condition.subject());
        assertEquals(AlertLevel.CRITICAL, condition.level());
    }

    @Test
    @DisplayName("every thermal cause key the bridge can emit maps to a kind, coolant causes to COOLANT_LOW")
    void everyEmittableThermalCauseMaps() {
        for (ReactorAlarmCause cause : ReactorAlarmCause.values()) {
            String key = "voidcraft:thermal." + cause.name().toLowerCase(Locale.ROOT);
            ShipAlertCondition condition = one(thermal(key, AlertLevel.CAUTION));

            boolean coolant = cause == ReactorAlarmCause.COOLANT_EXHAUSTED
                    || cause == ReactorAlarmCause.COOLING_DEGRADED;
            assertEquals(coolant ? ShipAlertKind.COOLANT_LOW : ShipAlertKind.REACTOR_WARNING,
                    condition.kind(), key);
        }
    }

    @Test
    @DisplayName("a reactor that is not producing is REACTOR_OFFLINE on that reactor")
    void powerMapsToReactorOffline() {
        ShipAlertCondition condition = one(new BridgeAlert(AlertLevel.CAUTION, AlertSource.POWER,
                Optional.of(REACTOR), Optional.empty(), Optional.empty(), "voidcraft:power.offline.scrammed"));

        assertEquals(ShipAlertKind.REACTOR_OFFLINE, condition.kind());
        assertEquals(Optional.of(ShipAlertSubject.reactor(REACTOR)), condition.subject());
        assertEquals(AlertLevel.CAUTION, condition.level());
    }

    @Test
    @DisplayName("an overloaded conduit network is POWER_OVERLOAD on that network")
    void overloadMapsToPowerOverload() {
        ShipAlertCondition condition = one(new BridgeAlert(AlertLevel.WARNING, AlertSource.NETWORK_OVERLOAD,
                Optional.empty(), Optional.of(NETWORK), Optional.empty(), "voidcraft:power.network_overload"));

        assertEquals(ShipAlertKind.POWER_OVERLOAD, condition.kind());
        assertEquals(Optional.of(ShipAlertSubject.network(NETWORK)), condition.subject());
    }

    @Test
    @DisplayName("a collapsed shield region is SHIELDS_COLLAPSED; any other shield alarm is SHIELD_FAULT")
    void shieldsMapByCause() {
        ShipAlertCondition collapsed = one(shield(ShieldRegion.STARBOARD, "voidcraft:shields.collapse"));
        assertEquals(ShipAlertKind.SHIELDS_COLLAPSED, collapsed.kind());
        assertEquals(Optional.of(ShipAlertSubject.region(ShieldRegion.STARBOARD)), collapsed.subject());

        for (String cause : List.of("trip", "thermal_warning", "thermal_critical")) {
            ShipAlertCondition fault = one(shield(ShieldRegion.VENTRAL, "voidcraft:shields." + cause));
            assertEquals(ShipAlertKind.SHIELD_FAULT, fault.kind(), cause);
            assertEquals(Optional.of(ShipAlertSubject.region(ShieldRegion.VENTRAL)), fault.subject());
        }
    }

    @Test
    @DisplayName("a decompression source is DECOMPRESSION on its pressure path")
    void atmosphereMapsToDecompression() {
        ShipAlertCondition condition = one(new BridgeAlert(AlertLevel.CRITICAL, AlertSource.ATMOSPHERE,
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(VENT),
                "voidcraft:atmosphere.decompression.breach"));

        assertEquals(ShipAlertKind.DECOMPRESSION, condition.kind());
        assertEquals(Optional.of(ShipAlertSubject.connection(VENT)), condition.subject());
        assertEquals(AlertLevel.CRITICAL, condition.level());
    }

    @Test
    @DisplayName("a secondary hazard is FIRE on its cell")
    void hazardMapsToFire() {
        ShipAlertCondition condition = one(new BridgeAlert(AlertLevel.WARNING, AlertSource.HAZARD,
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(FIRE_CELL),
                "voidcraft:hazard.fire"));

        assertEquals(ShipAlertKind.FIRE, condition.kind());
        assertEquals(Optional.of(ShipAlertSubject.cell(FIRE_CELL)), condition.subject());
    }

    @Test
    @DisplayName("a nominal bridge view yields no condition, and a mixed view yields one per entry")
    void viewSizeIsPreserved() {
        assertEquals(List.of(), ShipAlertConditions.fromBridge(BridgeAlertView.nominal()));

        List<ShipAlertCondition> conditions = ShipAlertConditions.fromBridge(new BridgeAlertView(AlertLevel.CRITICAL,
                List.of(thermal("voidcraft:thermal.thermal_damage", AlertLevel.CRITICAL),
                        shield(ShieldRegion.FORWARD, "voidcraft:shields.collapse"))));
        assertEquals(List.of(ShipAlertKind.REACTOR_WARNING, ShipAlertKind.SHIELDS_COLLAPSED),
                conditions.stream().map(ShipAlertCondition::kind).toList());
    }

    @Test
    @DisplayName("a faulted actuator is PROPULSION_OFFLINE; a crew-disabled or misaligned one is not")
    void onlyFaultedActuatorsRaise() {
        Map<ComponentKey, ActuatorExclusionReason> exclusions = new LinkedHashMap<>();
        exclusions.put(new ComponentKey(2L), ActuatorExclusionReason.DESTROYED);
        exclusions.put(new ComponentKey(3L), ActuatorExclusionReason.DISABLED);
        exclusions.put(new ComponentKey(4L), ActuatorExclusionReason.ALIGNMENT_EXCLUDED);
        exclusions.put(new ComponentKey(5L), ActuatorExclusionReason.INOPERATIVE);
        exclusions.put(new ComponentKey(6L), ActuatorExclusionReason.HEAT_LOCKED);
        exclusions.put(new ComponentKey(7L), ActuatorExclusionReason.POWER_STARVED);

        List<ShipAlertCondition> conditions = ShipAlertConditions.fromPropulsion(solution(true, exclusions));

        assertEquals(List.of(2L, 5L, 6L, 7L), conditions.stream()
                .map(condition -> condition.subject().orElseThrow().id()).toList());
        for (ShipAlertCondition condition : conditions) {
            assertEquals(ShipAlertKind.PROPULSION_OFFLINE, condition.kind());
            assertEquals(AlertLevel.WARNING, condition.level(), "thrust remains, so this is not critical");
        }
        assertEquals(Optional.of(ShipAlertSubject.component(new ComponentKey(2L))), conditions.get(0).subject());
    }

    @Test
    @DisplayName("with no feasible actuator left every faulted one is CRITICAL")
    void noFeasibleActuatorIsCritical() {
        List<ShipAlertCondition> conditions = ShipAlertConditions.fromPropulsion(solution(false,
                Map.of(new ComponentKey(2L), ActuatorExclusionReason.DESTROYED)));

        assertEquals(1, conditions.size());
        assertEquals(AlertLevel.CRITICAL, conditions.get(0).level());
    }

    @Test
    @DisplayName("a ship whose only exclusions are crew or geometry decisions raises nothing, even with no thrust")
    void disabledAloneRaisesNothing() {
        assertEquals(List.of(), ShipAlertConditions.fromPropulsion(solution(false,
                Map.of(new ComponentKey(3L), ActuatorExclusionReason.DISABLED,
                        new ComponentKey(4L), ActuatorExclusionReason.ALIGNMENT_EXCLUDED))));
    }

    private static ShipAlertCondition one(BridgeAlert alert) {
        List<ShipAlertCondition> conditions = ShipAlertConditions.fromBridge(
                new BridgeAlertView(alert.level(), List.of(alert)));
        assertEquals(1, conditions.size());
        return conditions.get(0);
    }

    private static BridgeAlert thermal(String causeKey, AlertLevel level) {
        return new BridgeAlert(level, AlertSource.THERMAL, Optional.of(REACTOR), Optional.empty(),
                Optional.empty(), causeKey);
    }

    private static BridgeAlert shield(ShieldRegion region, String causeKey) {
        return new BridgeAlert(AlertLevel.WARNING, AlertSource.SHIELDS, Optional.empty(), Optional.empty(),
                Optional.of(region), causeKey);
    }

    private static PropulsionSolution solution(
            boolean oneFeasible, Map<ComponentKey, ActuatorExclusionReason> exclusions) {
        List<FeasibleActuator> feasible = oneFeasible
                ? List.of(FeasibleActuator.of(ActuatorDescriptor.of(
                        new ComponentKey(1L), ActuatorClass.MAIN_ENGINE, new ModelPoint(0.0, 0.0, -8.0),
                        new ModelVector(0.0, 0.0, 1.0), 50_000.0, Optional.empty()), 1.0, 1.0))
                : List.of();
        return new PropulsionSolution(
                new ShipHandle(new ShipKey(9L), ShipEpoch.INITIAL),
                new TickStamp(1L),
                AccelerationRequest.ZERO,
                Wrench.ZERO,
                new ActuatorFeasibility(feasible, exclusions),
                new AllocationResult(Wrench.ZERO, Wrench.ZERO, Wrench.ZERO, List.of(), 1, AllocationOutcome.ACHIEVED),
                ActuatorGeneration.INITIAL);
    }
}
