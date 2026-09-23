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
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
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
import dev.voidcraft.model.hazard.HazardKind;
import dev.voidcraft.model.hazard.HazardShipView;
import dev.voidcraft.model.hazard.HazardState;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldTuning;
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
    private ShipLifecycleTransition appear;
    private ShipLifecycleTransition activate;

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
        appear = new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, tick());
        activate = new ShipLifecycleTransition(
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

    @Test
    @DisplayName("a SHIELDS-only seat receives shield alerts and no power, thermal, hazard or atmosphere entry")
    void shieldsSeatReceivesOnlyShieldAlerts() {
        BridgeAlertSystem everySource = alertSystemRaisingEverySource();
        var projector = new BridgeAlertProjector();

        var tactical = projector.project(everySource, ship, ObserverRelation.OWNER, false, false, true);

        assertTrue(tactical.available());
        assertFalse(tactical.entries().isEmpty(), "the shield alarm must reach the seat commanding the shields");
        assertTrue(tactical.entries().stream().allMatch(alert -> alert.source() == AlertSource.SHIELDS),
                "a SHIELDS grant widens nothing but shield alerts: " + tactical.entries());
        assertEquals(everySource.view(ship).shipLevel(), tactical.shipLevel(),
                "ship-wide severity is still crew-wide");
        var unrelated = projector.project(everySource, ship, ObserverRelation.UNAUTHORIZED, true, true, true);
        assertEquals(dev.voidcraft.contract.bridge.BridgeAlertProjection.omitted(), unrelated,
                "every grant together still discloses nothing to a non-crew observer");
    }

    @Test
    @DisplayName("the overloads without a SHIELDS grant still withhold shield alerts from a seat without POWER")
    void overloadsWithoutShieldsGrantWithholdShieldAlerts() {
        BridgeAlertSystem everySource = alertSystemRaisingEverySource();
        var projector = new BridgeAlertProjector();

        var damageControl = projector.project(everySource, ship, ObserverRelation.OWNER, false, true);
        assertFalse(damageControl.entries().isEmpty());
        assertTrue(damageControl.entries().stream().allMatch(alert -> alert.source() == AlertSource.ATMOSPHERE),
                "Damage Control without POWER sees atmosphere only: " + damageControl.entries());
        assertTrue(projector.project(everySource, ship, ObserverRelation.OWNER, false).entries().isEmpty());
        assertTrue(projector.project(everySource, ship, ObserverRelation.OWNER, false, false, false)
                .entries().isEmpty());

        var engineering = projector.project(everySource, ship, ObserverRelation.OWNER, true, false);
        assertTrue(engineering.entries().stream().anyMatch(alert -> alert.source() == AlertSource.SHIELDS),
                "POWER still receives shield alerts as it did before Issue #162");
        assertTrue(engineering.entries().stream().noneMatch(alert -> alert.source() == AlertSource.ATMOSPHERE));
    }

    /**
     * A ship with a real scrammed reactor, a real shield region past its trip heat, a breach and a
     * fire, so every role filter has something of each kind to withhold.
     */
    private BridgeAlertSystem alertSystemRaisingEverySource() {
        ShieldSystem shields = new ShieldSystem(components);
        ShieldPowerSystem shieldPower = new ShieldPowerSystem(
                components, shields, allocation, topology,
                new ShieldTuning(32, 8, 1500, 25, 100, 2, 1, 20, 40, 60, true,
                        100, 5, 10, 60, 120, 5, 8, 4, 2, 10, 6, 8),
                ShieldFrequencyTuning.defaults(), Optional.empty(), Optional.empty());
        shields.onLifecycleTransition(appear);
        shields.onLifecycleTransition(activate);
        shieldPower.onLifecycleTransition(appear);
        shieldPower.onLifecycleTransition(activate);
        var reactor = components.register(
                ship, PowerTypes.GENERATOR, new ComponentPlacement(cell(1), UP),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                Optional.of(new dev.voidcraft.domain.power.PowerLinkExtension(
                        PowerTypes.GENERATOR, 64, 16, true)),
                ComponentCause.FIXTURE, tick()).orElseThrow();
        drainTopology();
        stepPowerAndShields(shieldPower);
        reactors.scram(handle(), reactor.key()).orElseThrow();
        shieldPower.injectHeat(handle(), ShieldRegion.FORWARD, 45).orElseThrow();
        stepPowerAndShields(shieldPower);

        DecompressionShipView decompression = decompressionView();
        HazardShipView hazards = new HazardShipView(ship, new TickStamp(10L), 1L,
                List.of(new HazardState(HazardKind.FIRE, cell(3), 0.5, "fixture:fire", new TickStamp(10L))),
                List.of(), false);
        BridgeAlertSystem everySource = new BridgeAlertSystem(
                reactors,
                Optional.of(shieldPower),
                Optional.of(requested -> requested.equals(ship) ? Optional.of(decompression) : Optional.empty()),
                Optional.of(requested -> requested.equals(ship) ? Optional.of(hazards) : Optional.empty()));
        var raised = everySource.view(ship).alerts().stream().map(alert -> alert.source()).toList();
        for (AlertSource source : List.of(
                AlertSource.POWER, AlertSource.SHIELDS, AlertSource.ATMOSPHERE, AlertSource.HAZARD)) {
            assertTrue(raised.contains(source), "fixture must raise a " + source + " alert, got " + raised);
        }
        return everySource;
    }

    private void stepPowerAndShields(ShieldPowerSystem shieldPower) {
        var stamp = tick();
        shieldPower.declareDemand(handle(), stamp);
        topology.pumpTopology();
        allocation.solve(handle(), stamp);
        reactors.step(handle(), stamp);
        reactors.commitQueued(handle(), stamp);
        shieldPower.step(handle(), stamp);
        shieldPower.commitQueued(handle(), stamp);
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
