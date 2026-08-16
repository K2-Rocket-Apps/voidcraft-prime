package dev.voidcraft.domain.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.bridge.AlertSource;
import dev.voidcraft.model.bridge.BridgeAlertView;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.ReactorProfile;
import dev.voidcraft.model.power.ReactorThermalView;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #19: bridge alerts trace to real reactor, thermal, and network state, never to a fabricated
 * condition. Fixture mirrors {@link ReactorThermalSystemTest}'s production wiring.
 */
class BridgeAlertSystemTest {

    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private ComponentRegistry registry;
    private PowerNetworkSystem topology;
    private PowerAllocationSystem allocation;
    private ReactorThermalSystem thermal;
    private BridgeAlertSystem alerts;
    private long tick = 1L;

    @BeforeEach
    void setUp() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        registry = new ComponentRegistry(catalog);
        topology = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(
                        PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, topology);
        thermal = new ReactorThermalSystem(
                registry, topology, allocation, testTuning(), Optional.empty());
        allocation.governGeneration(thermal);
        registry.addListener(topology);
        registry.addListener(allocation);
        registry.addListener(thermal);
        alerts = new BridgeAlertSystem(thermal);
    }

    @Test
    @DisplayName("a ship that has never been stepped reports nominal")
    void nominalWhenNeverStepped() {
        assertEquals(BridgeAlertView.nominal(), alerts.view(new ShipKey(99)));
    }

    @Test
    @DisplayName("a scrammed reactor causes an impact-independent power-loss alert, not thermal")
    void scrammedReactorCausesPowerAlert() {
        ShipKey ship = admit(1);
        ComponentRecord reactor = register(ship, PowerTypes.GENERATOR, cell(0), 64, 16);
        register(ship, PowerTypes.CONSUMER, cell(1), 8, 16);
        drainAndTick(ship);
        thermal.scram(handle(ship), reactor.key()).orElseThrow();
        tick(ship);

        BridgeAlertView view = alerts.view(ship);
        assertEquals(AlertLevel.CAUTION, view.shipLevel());
        assertTrue(view.alerts().stream().anyMatch(alert ->
                alert.source() == AlertSource.POWER
                        && alert.causeKey().equals("voidcraft:power.offline.scrammed")));
    }

    @Test
    @DisplayName("heat above the warning threshold surfaces as a thermal caution")
    void warningHeatCausesThermalCaution() {
        ShipKey ship = admit(2);
        ComponentRecord reactor = register(ship, PowerTypes.GENERATOR, cell(0), 64, 16);
        register(ship, PowerTypes.CONSUMER, cell(1), 60, 16);
        drainAndTick(ship);
        forceHeat(ship, reactor.key(), 22);

        BridgeAlertView view = alerts.view(ship);
        assertTrue(view.alerts().stream().anyMatch(alert -> alert.source() == AlertSource.THERMAL));
        assertTrue(view.shipLevel().ordinal() >= AlertLevel.CAUTION.ordinal());
    }

    @Test
    @DisplayName("an overloaded network surfaces as a network-overload warning naming no reactor")
    void overloadedNetworkCausesWarning() {
        ShipKey ship = admit(3);
        register(ship, PowerTypes.GENERATOR, cell(0), 2_000, 16);
        register(ship, PowerTypes.CONDUIT, cell(1), 0, 16);
        register(ship, PowerTypes.BREAKER, cell(2), 0, 16);
        register(ship, PowerTypes.CONSUMER, cell(3), 200, 16);
        drainAndTick(ship);

        BridgeAlertView view = alerts.view(ship);
        assertTrue(view.alerts().stream().anyMatch(alert ->
                alert.source() == AlertSource.NETWORK_OVERLOAD
                        && alert.network().isPresent()
                        && alert.reactor().isEmpty()));
        assertEquals(AlertLevel.WARNING, view.shipLevel());
    }

    @Test
    @DisplayName("a shield region past its trip heat surfaces as a shields alert naming the region")
    void shieldTripCausesShieldsAlert() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        catalog.register(dev.voidcraft.domain.shield.ShieldEmitterTypes.emitterDescriptor());
        ComponentRegistry shieldRegistry = new ComponentRegistry(catalog);
        PowerNetworkSystem shieldTopology = new PowerNetworkSystem(
                shieldRegistry, new PowerTopologyScheduler(
                        PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem shieldAllocation = new PowerAllocationSystem(shieldRegistry, shieldTopology);
        ReactorThermalSystem shieldThermal = new ReactorThermalSystem(
                shieldRegistry, shieldTopology, shieldAllocation, testTuning(), Optional.empty());
        shieldAllocation.governGeneration(shieldThermal);
        dev.voidcraft.domain.shield.ShieldSystem shields =
                new dev.voidcraft.domain.shield.ShieldSystem(shieldRegistry);
        dev.voidcraft.domain.shield.ShieldPowerSystem shieldPower =
                new dev.voidcraft.domain.shield.ShieldPowerSystem(
                        shieldRegistry, shields, shieldAllocation, shieldTopology,
                        new dev.voidcraft.model.shield.ShieldTuning(
                                32, 8, 1500, 25, 100, 2, 1, 20, 40, 60, true,
                                100, 5, 10, 60, 120, 5, 8, 4, 2, 10, 6, 8),
                        dev.voidcraft.model.shield.ShieldFrequencyTuning.defaults(),
                        Optional.empty(), Optional.empty());
        shieldRegistry.addListener(shieldTopology);
        shieldRegistry.addListener(shieldAllocation);
        shieldRegistry.addListener(shieldThermal);
        BridgeAlertSystem shieldAlerts = new BridgeAlertSystem(shieldThermal, Optional.of(shieldPower));

        ShipKey ship = new ShipKey(5);
        ShipHandle untracked = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(ship, untracked.epoch().next());
        ShipHandle active = new ShipHandle(ship, discovered.epoch().next());
        ShipLifecycleTransition appear = new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, stamp());
        ShipLifecycleTransition activate = new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, stamp());
        shieldTopology.onLifecycleTransition(appear);
        shieldTopology.onLifecycleTransition(activate);
        shieldAllocation.onLifecycleTransition(appear);
        shieldAllocation.onLifecycleTransition(activate);
        shields.onLifecycleTransition(appear);
        shields.onLifecycleTransition(activate);
        shieldPower.onLifecycleTransition(appear);
        shieldPower.onLifecycleTransition(activate);
        ShipHandle handle = new ShipHandle(ship, shieldTopology.scheduler().epoch(ship));

        shieldPower.injectHeat(handle, dev.voidcraft.model.shield.ShieldRegion.FORWARD, 45)
                .orElseThrow();
        TickStamp stamp = stamp();
        shieldPower.declareDemand(handle, stamp);
        shieldTopology.pumpTopology();
        shieldAllocation.solve(handle, stamp);
        shieldPower.step(handle, stamp);
        shieldPower.commitQueued(handle, stamp);

        BridgeAlertView view = shieldAlerts.view(ship);
        assertTrue(view.alerts().stream().anyMatch(alert ->
                alert.source() == AlertSource.SHIELDS
                        && alert.region().map(r -> r == dev.voidcraft.model.shield.ShieldRegion.FORWARD)
                                .orElse(false)
                        && alert.reactor().isEmpty() && alert.network().isEmpty()));
    }

    @Test
    @DisplayName("damaging heat is the worst level and wins the ship-wide severity")
    void damagingHeatIsCritical() {
        // Damage is only reachable on an unprotected reactor: a protected one auto-scrams at the
        // critical threshold (ADR-0017 D4), so this test builds its own system with protection off
        // rather than reusing the shared, protected fixture.
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        ComponentRegistry unprotectedRegistry = new ComponentRegistry(catalog);
        PowerNetworkSystem unprotectedTopology = new PowerNetworkSystem(
                unprotectedRegistry, new PowerTopologyScheduler(
                        PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem unprotectedAllocation =
                new PowerAllocationSystem(unprotectedRegistry, unprotectedTopology);
        ReactorProfile unprotected = new ReactorProfile(
                8, 16, 50, 1, 100, 1, 24, 2, 100, 0, 5, 20, 25,
                30, 60, 90, false, 3, 16, 5);
        ReactorThermalSystem unprotectedThermal = new ReactorThermalSystem(
                unprotectedRegistry, unprotectedTopology, unprotectedAllocation,
                new ReactorTuning(unprotected, unprotected, 512, 32, 64, 250, 1_000, 2, 3, 10),
                Optional.empty());
        unprotectedAllocation.governGeneration(unprotectedThermal);
        unprotectedRegistry.addListener(unprotectedTopology);
        unprotectedRegistry.addListener(unprotectedAllocation);
        unprotectedRegistry.addListener(unprotectedThermal);
        BridgeAlertSystem unprotectedAlerts = new BridgeAlertSystem(unprotectedThermal);

        ShipKey ship = new ShipKey(4);
        ShipHandle untracked = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(ship, untracked.epoch().next());
        ShipHandle active = new ShipHandle(ship, discovered.epoch().next());
        ShipLifecycleTransition appear = new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, stamp());
        ShipLifecycleTransition activate = new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, stamp());
        unprotectedTopology.onLifecycleTransition(appear);
        unprotectedTopology.onLifecycleTransition(activate);
        unprotectedAllocation.onLifecycleTransition(appear);
        unprotectedAllocation.onLifecycleTransition(activate);
        unprotectedThermal.onLifecycleTransition(appear);
        unprotectedThermal.onLifecycleTransition(activate);

        ComponentRecord reactor = unprotectedRegistry.register(
                ship, PowerTypes.GENERATOR, new ComponentPlacement(cell(0), UP),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                Optional.of(new dev.voidcraft.domain.power.PowerLinkExtension(
                        PowerTypes.GENERATOR, 64, 16, true)),
                ComponentCause.FIXTURE, stamp()).orElseThrow();
        unprotectedRegistry.register(
                ship, PowerTypes.CONSUMER, new ComponentPlacement(cell(1), UP),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                Optional.of(new dev.voidcraft.domain.power.PowerLinkExtension(
                        PowerTypes.CONSUMER, 60, 16, true)),
                ComponentCause.FIXTURE, stamp()).orElseThrow();
        ShipHandle handle = new ShipHandle(ship, unprotectedTopology.scheduler().epoch(ship));
        for (int i = 0; i < 100; i++) {
            var published = unprotectedTopology.published(ship).orElse(null);
            if (published != null && !published.dirty() && !unprotectedTopology.dirty(ship)) {
                break;
            }
            unprotectedTopology.pumpTopology();
        }
        unprotectedThermal.injectCoolingDamage(handle, reactor.key(), 1000).orElseThrow();
        for (int i = 0; i < 200; i++) {
            unprotectedTopology.pumpTopology();
            TickStamp stamp = stamp();
            unprotectedAllocation.solve(handle, stamp);
            var view = unprotectedThermal.step(handle, stamp).orElseThrow();
            unprotectedThermal.commitQueued(handle, stamp);
            if (view.reactors().values().iterator().next().state().heat() >= 91) {
                break;
            }
        }

        BridgeAlertView view = unprotectedAlerts.view(ship);
        assertEquals(AlertLevel.CRITICAL, view.shipLevel());
    }

    /** Small thresholds and a short restart so scenarios converge in a few ticks. Mirrors the
     * fixture {@code ReactorThermalSystemTest} uses; duplicated rather than shared because the
     * source method is package-private to that test's own package. */
    private static ReactorTuning testTuning() {
        ReactorProfile auxiliary = new ReactorProfile(
                8, 16, 50, 1, 100, 1, 24, 2, 100, 0, 5, 20, 25,
                30, 60, 90, true, 3, 16, 5);
        ReactorProfile warpCore = ReactorTuning.defaults().warpCore();
        return new ReactorTuning(auxiliary, warpCore, 512, 32, 64, 250, 1_000, 2, 3, 10);
    }

    private void forceHeat(ShipKey ship, ComponentKey reactor, int atLeast) {
        thermal.injectCoolingDamage(handle(ship), reactor, 1000).orElseThrow();
        for (int i = 0; i < 200; i++) {
            ReactorThermalView view = tick(ship);
            if (view.reactors().values().iterator().next().state().heat() >= atLeast) {
                return;
            }
        }
        throw new AssertionError("reactor never reached " + atLeast + " heat");
    }

    private void drainAndTick(ShipKey ship) {
        for (int i = 0; i < 100; i++) {
            var view = topology.published(ship).orElse(null);
            if (view != null && !view.dirty() && !topology.dirty(ship)) {
                break;
            }
            topology.pumpTopology();
        }
        tick(ship);
    }

    private ReactorThermalView tick(ShipKey ship) {
        topology.pumpTopology();
        TickStamp stamp = stamp();
        allocation.solve(handle(ship), stamp);
        ReactorThermalView view = thermal.step(handle(ship), stamp).orElseThrow();
        thermal.commitQueued(handle(ship), stamp);
        return view;
    }

    private ComponentRecord register(ShipKey ship, ComponentTypeId type, BlockCell cell, int declared, int link) {
        return registry.register(
                ship,
                type,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new dev.voidcraft.domain.power.PowerLinkExtension(type, declared, link, true)),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private ShipKey admit(long key) {
        ShipKey ship = new ShipKey(key);
        ShipHandle untracked = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(ship, untracked.epoch().next());
        ShipHandle active = new ShipHandle(ship, discovered.epoch().next());
        ShipLifecycleTransition appear = new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, stamp());
        ShipLifecycleTransition activate = new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, stamp());
        topology.onLifecycleTransition(appear);
        topology.onLifecycleTransition(activate);
        allocation.onLifecycleTransition(appear);
        allocation.onLifecycleTransition(activate);
        thermal.onLifecycleTransition(appear);
        thermal.onLifecycleTransition(activate);
        return ship;
    }

    private ShipHandle handle(ShipKey ship) {
        return new ShipHandle(ship, topology.scheduler().epoch(ship));
    }

    private static BlockCell cell(int x) {
        return new BlockCell(x, 0, 0);
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }
}
