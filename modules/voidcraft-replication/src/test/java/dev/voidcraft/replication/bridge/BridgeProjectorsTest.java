package dev.voidcraft.replication.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.bridge.EngineeringStationProjection;
import dev.voidcraft.contract.bridge.HelmStationProjection;
import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.domain.bridge.BridgeAlertSystem;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.bridge.AlertSource;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.atmosphere.DecompressionDegradeReason;
import dev.voidcraft.model.atmosphere.DecompressionShipView;
import dev.voidcraft.model.atmosphere.DecompressionSource;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #19: Helm/Engineering/alert projections are role-gated, never merely relation-gated.
 */
class BridgeProjectorsTest {

    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private ComponentRegistry components;
    private PowerNetworkSystem topology;
    private PowerAllocationSystem allocation;
    private ReactorThermalSystem reactors;
    private HelmSystem helm;
    private BridgeAlertSystem alertSystem;
    private ShipKey ship;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        ThrusterTypes.registerInto(catalog);
        components = new ComponentRegistry(catalog);
        topology = new PowerNetworkSystem(
                components, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(components, topology);
        reactors = new ReactorThermalSystem(
                components, topology, allocation, ReactorTuning.defaults(), Optional.empty());
        allocation.governGeneration(reactors);
        components.addListener(topology);
        components.addListener(allocation);
        components.addListener(reactors);
        PropulsionSystem propulsion = new PropulsionSystem(components);
        components.addListener(propulsion);
        helm = new HelmSystem(propulsion, new PropulsionCommands(propulsion, components));
        alertSystem = new BridgeAlertSystem(reactors);

        ship = new ShipKey(1);
        ShipHandle untracked = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(ship, untracked.epoch().next());
        ShipHandle active = new ShipHandle(ship, discovered.epoch().next());
        ShipLifecycleTransition appear = new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, tick());
        ShipLifecycleTransition activate = new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, tick());
        topology.onLifecycleTransition(appear);
        topology.onLifecycleTransition(activate);
        allocation.onLifecycleTransition(appear);
        allocation.onLifecycleTransition(activate);
        reactors.onLifecycleTransition(appear);
        reactors.onLifecycleTransition(activate);
        helm.onLifecycleTransition(activate);
    }

    @Test
    @DisplayName("Helm station detail is omitted for a crew member without FLIGHT permission")
    void helmDetailRequiresFlightPermission() {
        var projector = new HelmStationProjector();
        HelmStationProjection denied =
                projector.project(helm, components, ship, ObserverRelation.OWNER, false);
        assertEquals(HelmStationProjection.omitted(), denied);

        HelmStationProjection granted =
                projector.project(helm, components, ship, ObserverRelation.OWNER, true);
        assertTrue(granted.present());
    }

    @Test
    @DisplayName("a degraded actuator is named in the Helm-permitted projection")
    void degradedActuatorIsNamed() {
        var actuator = components.register(
                ship, ThrusterTypes.MANEUVERING_THRUSTER, new ComponentPlacement(cell(0), UP),
                new ComponentHealth(40, 100), ComponentOperatingState.DEGRADED,
                Optional.of(new dev.voidcraft.domain.propulsion.ThrusterExtension(
                        ThrusterTypes.MANEUVERING_THRUSTER, 100.0,
                        dev.voidcraft.model.propulsion.ActuatorControlState.ENABLED, 1.0, 0.0,
                        Optional.empty())),
                ComponentCause.FIXTURE, tick()).orElseThrow();

        HelmStationProjection projection = new HelmStationProjector()
                .project(helm, components, ship, ObserverRelation.OWNER, true);
        assertTrue(projection.degradedActuators().contains(actuator.key()));
    }

    @Test
    @DisplayName("Engineering station detail is omitted without POWER permission, present with it")
    void engineeringDetailRequiresPowerPermission() {
        components.register(
                ship, PowerTypes.GENERATOR, new ComponentPlacement(cell(1), UP),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                Optional.of(new dev.voidcraft.domain.power.PowerLinkExtension(
                        PowerTypes.GENERATOR, 64, 16, true)),
                ComponentCause.FIXTURE, tick());
        drainTopology();
        topology.pumpTopology();
        var solveTick = tick();
        allocation.solve(handle(), solveTick);
        reactors.step(handle(), solveTick);
        reactors.commitQueued(handle(), solveTick);
        var projector = new EngineeringStationProjector();
        assertEquals(EngineeringStationProjection.omitted(), projector.project(reactors, ship, false));
        assertFalse(projector.project(reactors, ship, true).reactors().isEmpty());
    }

    @Test
    @DisplayName("ship-wide alert severity reaches every crew member; entries stay role-gated")
    void alertSeverityIsCrewWideButEntriesAreRoleGated() {
        var projector = new BridgeAlertProjector();
        var nonCrew = projector.project(
                alertSystem, ship, ObserverRelation.UNAUTHORIZED, true);
        assertEquals(dev.voidcraft.contract.bridge.BridgeAlertProjection.omitted(), nonCrew);

        var crewWithoutPower = projector.project(alertSystem, ship, ObserverRelation.OWNER, false);
        assertEquals(AlertLevel.NOMINAL, crewWithoutPower.shipLevel());
        assertTrue(crewWithoutPower.available());
        assertTrue(crewWithoutPower.entries().isEmpty());
    }

    @Test
    @DisplayName("atmosphere entries require Damage Control permission, not Engineering power")
    void atmosphereAlertsRequireDamageControlPermission() {
        DecompressionShipView decompression = decompressionView();
        alertSystem = new BridgeAlertSystem(
                reactors,
                Optional.empty(),
                Optional.of(requested -> requested.equals(ship)
                        ? Optional.of(decompression)
                        : Optional.empty()));
        var projector = new BridgeAlertProjector();

        assertTrue(projector
                .project(alertSystem, ship, ObserverRelation.OWNER, true, false)
                .entries()
                .isEmpty());
        var damageControl = projector.project(
                alertSystem, ship, ObserverRelation.OWNER, false, true);
        assertEquals(1, damageControl.entries().size());
        assertEquals(AlertSource.ATMOSPHERE, damageControl.entries().get(0).source());
    }

    private DecompressionShipView decompressionView() {
        DecompressionSource source = new DecompressionSource(
                new ConnectionId(7L),
                ConnectionKind.BREACH,
                new ModelPoint(4.5, 0.5, 0.5),
                new CompartmentId(1L),
                Optional.empty(),
                true,
                1,
                90_000.0,
                1.0);
        return new DecompressionShipView(
                ship,
                new TickStamp(10L),
                5L,
                9L,
                DecompressionDegradeReason.NONE,
                List.of(source),
                List.of(),
                List.of(),
                List.of(),
                0,
                false,
                false,
                false);
    }

    private void drainTopology() {
        for (int i = 0; i < 100; i++) {
            var view = topology.published(ship).orElse(null);
            if (view != null && !view.dirty() && !topology.dirty(ship)) {
                return;
            }
            topology.pumpTopology();
        }
        throw new AssertionError("topology did not converge");
    }

    private static BlockCell cell(int x) {
        return new BlockCell(x, 0, 0);
    }

    private ShipHandle handle() {
        return new ShipHandle(ship, topology.scheduler().epoch(ship));
    }

    private dev.voidcraft.model.time.TickStamp tick() {
        return new dev.voidcraft.model.time.TickStamp(tickCounter++);
    }

    private long tickCounter = 1L;
}
