package dev.voidcraft.domain.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.BreakerMover;
import dev.voidcraft.model.power.EmergencyPowerMode;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerAllocator;
import dev.voidcraft.model.power.PowerAttachedLoad;
import dev.voidcraft.model.power.PowerIsolationCause;
import dev.voidcraft.model.power.PowerNetworkAggregates;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #15: component events are the only source of graph truth, and the derived networks the
 * scheduler publishes match a full-rebuild oracle fed the same physical history.
 */
class PowerNetworkSystemTest {

    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private ComponentRegistry registry;
    private PowerTopologyScheduler scheduler;
    private PowerNetworkSystem system;
    private ComponentRegistry oracleRegistry;
    private PowerNetworkSystem oracleSystem;
    private long tick = 1L;

    @BeforeEach
    void setUp() {
        registry = new ComponentRegistry(PowerTypes.catalog());
        scheduler = new PowerTopologyScheduler(
                PowerTopologyBudgets.tierS(), SpanningForestEngine::new);
        system = new PowerNetworkSystem(registry, scheduler);
        registry.addListener(system);
        oracleRegistry = new ComponentRegistry(PowerTypes.catalog());
        oracleSystem = new PowerNetworkSystem(oracleRegistry, new PowerTopologyScheduler(
                PowerTopologyBudgets.tierS(), FullRebuildOracle::new));
        oracleRegistry.addListener(oracleSystem);
    }

    @Test
    @DisplayName("adjacent components form one capacity-bearing network with correct aggregates")
    void adjacentComponentsFormOneNetwork() {
        ShipKey ship = admitBoth(1);
        registerBoth(ship, PowerTypes.GENERATOR, cell(0), 64, 16);
        registerBoth(ship, PowerTypes.CONDUIT, cell(1), 0, 16);
        registerBoth(ship, PowerTypes.CONDUIT, cell(2), 0, 16);
        registerBoth(ship, PowerTypes.CONSUMER, cell(3), 8, 16);

        PowerPublishedView view = drain(ship);
        assertEquals(1, view.aggregates().size());
        PowerNetworkAggregates aggregates = view.aggregates().values().iterator().next();
        assertEquals(4, aggregates.nodeCount());
        assertEquals(2, aggregates.conduitCount());
        assertEquals(64, aggregates.generationCapacity());
        assertEquals(8, aggregates.consumerDemand());
        assertOracleAgrees(ship);
    }

    @Test
    @DisplayName("a gap in physical placement is a separate network; no scan ever bridges it")
    void gapSeparatesNetworks() {
        ShipKey ship = admitBoth(2);
        registerBoth(ship, PowerTypes.CONDUIT, cell(0), 0, 16);
        registerBoth(ship, PowerTypes.CONDUIT, cell(1), 0, 16);
        registerBoth(ship, PowerTypes.CONDUIT, cell(5), 0, 16);

        PowerPublishedView view = drain(ship);
        assertEquals(2, view.aggregates().size());
        assertOracleAgrees(ship);
    }

    @Test
    @DisplayName("damage splits, repair merges, and both match the oracle")
    void damageSplitsRepairMerges() {
        ShipKey ship = admitBoth(3);
        ComponentRecord[] line = new ComponentRecord[5];
        ComponentRecord[] oracleLine = new ComponentRecord[5];
        for (int i = 0; i < 5; i++) {
            line[i] = register(registry, ship, PowerTypes.CONDUIT, cell(i), 0, 16, true);
            oracleLine[i] = register(
                    oracleRegistry, ship, PowerTypes.CONDUIT, cell(i), 0, 16, true);
        }
        assertEquals(1, drain(ship).aggregates().size());

        damage(registry, line[2]);
        damage(oracleRegistry, oracleLine[2]);
        PowerPublishedView split = drain(ship);
        assertEquals(2, split.aggregates().size());
        assertEquals(Optional.of(PowerIsolationCause.DAMAGED_NODE),
                split.isolationOf(PowerNodeId.ofComponent(line[2].key())));
        assertOracleAgrees(ship);

        repair(registry, fresh(registry, line[2]));
        repair(oracleRegistry, fresh(oracleRegistry, oracleLine[2]));
        PowerPublishedView healed = drain(ship);
        assertEquals(1, healed.aggregates().size());
        assertOracleAgrees(ship);
    }

    @Test
    @DisplayName("an alternate route keeps a damaged ring connected")
    void alternateRouteSurvivesCut() {
        ShipKey ship = admitBoth(4);
        // A 3x3 open ring of conduits: eight cells around an empty centre.
        int[][] ring = {{0, 0}, {1, 0}, {2, 0}, {2, 1}, {2, 2}, {1, 2}, {0, 2}, {0, 1}};
        ComponentRecord[] records = new ComponentRecord[ring.length];
        ComponentRecord[] oracleRecords = new ComponentRecord[ring.length];
        for (int i = 0; i < ring.length; i++) {
            BlockCell cell = new BlockCell(ring[i][0], 0, ring[i][1]);
            records[i] = register(registry, ship, PowerTypes.CONDUIT, cell, 0, 16, true);
            oracleRecords[i] = register(
                    oracleRegistry, ship, PowerTypes.CONDUIT, cell, 0, 16, true);
        }
        assertEquals(1, drain(ship).aggregates().size());

        damage(registry, records[1]);
        damage(oracleRegistry, oracleRecords[1]);
        PowerPublishedView cut = drain(ship);
        assertEquals(1, cut.aggregates().size());
        assertEquals(7, cut.aggregates().values().iterator().next().nodeCount());
        assertOracleAgrees(ship);
    }

    @Test
    @DisplayName("a breaker maps onto its incident edges together and toggles only them")
    void breakerTogglesIncidentEdges() {
        ShipKey ship = admitBoth(5);
        ComponentRecord conduitA = registerBoth(ship, PowerTypes.CONDUIT, cell(0), 0, 16);
        ComponentRecord breaker = registerBoth(ship, PowerTypes.BREAKER, cell(1), 0, 16);
        registerBoth(ship, PowerTypes.CONDUIT, cell(2), 0, 16);
        // A distant cluster that no breaker action may affect.
        registerBoth(ship, PowerTypes.CONDUIT, new BlockCell(10, 0, 0), 0, 16);
        registerBoth(ship, PowerTypes.CONDUIT, new BlockCell(11, 0, 0), 0, 16);
        assertEquals(2, drain(ship).aggregates().size());

        int toggled = system.setBreaker(
                handle(ship), breaker.key(), false, stamp()).orElseThrow();
        assertEquals(2, toggled);
        openOracleBreaker(ship, breaker, false);
        PowerPublishedView open = drain(ship);
        assertEquals(4, open.aggregates().size());
        PowerNodeId isolatedConduit = PowerNodeId.ofComponent(conduitA.key());
        assertEquals(1, open.members().get(
                open.networkOf(isolatedConduit).orElseThrow()).size(),
                "the conduit behind the open breaker is a conducting singleton");
        assertOracleAgrees(ship);

        assertEquals(2, system.setBreaker(
                handle(ship), breaker.key(), true, stamp()).orElseThrow());
        openOracleBreaker(ship, breaker, true);
        assertEquals(2, drain(ship).aggregates().size());
        assertOracleAgrees(ship);
    }

    @Test
    @DisplayName("a switch command cannot create connectivity not backed by physical conduits")
    void switchCannotCreateConnectivity() {
        ShipKey ship = admitBoth(6);
        registerBoth(ship, PowerTypes.CONDUIT, cell(0), 0, 16);
        ComponentRecord breaker = registerBoth(ship, PowerTypes.BREAKER, cell(1), 0, 16);
        // The second cluster is one empty cell away from the breaker.
        registerBoth(ship, PowerTypes.CONDUIT, cell(3), 0, 16);
        assertEquals(2, drain(ship).aggregates().size());

        system.setBreaker(handle(ship), breaker.key(), false, stamp()).orElseThrow();
        drain(ship);
        system.setBreaker(handle(ship), breaker.key(), true, stamp()).orElseThrow();
        PowerPublishedView after = drain(ship);
        assertEquals(2, after.aggregates().size());
        long edges = system.graph(ship).orElseThrow().edgeCount();
        assertEquals(1, edges, "toggling minted no edge across the physical gap");
    }

    @Test
    @DisplayName("ownership migration moves nodes, drops crossing edges, and keeps both ships sane")
    void ownershipMigrationDropsCrossingEdges() {
        ShipKey source = admit(system, 7);
        ShipKey target = admit(system, 8);
        ComponentRecord left = register(registry, source, PowerTypes.CONDUIT, cell(0), 0, 16, true);
        ComponentRecord moved = register(registry, source, PowerTypes.CONDUIT, cell(1), 0, 16, true);
        assertEquals(1, drainOn(system, source).aggregates().size());

        registry.transferOwnership(
                moved.key(),
                source,
                fresh(registry, moved).revision(),
                target,
                ComponentCause.OWNERSHIP_RECONCILIATION,
                stamp()).orElseThrow();

        PowerPublishedView sourceView = drainOn(system, source);
        PowerPublishedView targetView = drainOn(system, target);
        assertEquals(1, sourceView.aggregates().size());
        assertEquals(1, sourceView.aggregates().values().iterator().next().nodeCount());
        assertEquals(1, targetView.aggregates().size());
        assertTrue(system.graph(source).orElseThrow()
                .node(PowerNodeId.ofComponent(moved.key())).isEmpty());
        assertTrue(system.graph(target).orElseThrow()
                .node(PowerNodeId.ofComponent(moved.key())).isPresent());
        assertEquals(0, system.graph(target).orElseThrow().edgeCount(),
                "the edge to the component left behind was dropped, not carried across ships");
        assertTrue(system.graph(source).orElseThrow()
                .node(PowerNodeId.ofComponent(left.key())).isPresent());
    }

    @Test
    @DisplayName("reconciling marks the view unsolvable; resolution recovers it")
    void reconcilingMarksUnsolvable() {
        ShipKey ship = admit(system, 9);
        register(registry, ship, PowerTypes.CONDUIT, cell(0), 0, 16, true);
        assertTrue(drainOn(system, ship).ownershipValid());

        ShipHandle active = handle(ship);
        ShipHandle reconciling = new ShipHandle(ship, active.epoch().next());
        system.onLifecycleTransition(new ShipLifecycleTransition(
                active, reconciling, ShipLifecycleState.ACTIVE, ShipLifecycleState.RECONCILING,
                LifecycleReason.IDENTITY_CHANGE_HINT, stamp()));
        PowerPublishedView invalid = system.published(ship).orElseThrow();
        assertFalse(invalid.ownershipValid());
        assertEquals(Optional.of(PowerIsolationCause.OWNERSHIP_INVALID),
                invalid.isolationOf(PowerNodeId.ofComponent(new ComponentKey(1L))));

        ShipHandle resolved = new ShipHandle(ship, reconciling.epoch().next());
        system.onLifecycleTransition(new ShipLifecycleTransition(
                reconciling, resolved, ShipLifecycleState.RECONCILING, ShipLifecycleState.ACTIVE,
                LifecycleReason.STRUCTURE_LOCATED, stamp()));
        assertTrue(drainOn(system, ship).ownershipValid());
    }

    @Test
    @DisplayName("a suspended ship releases its admission slot and its final graph still persists")
    void suspensionReleasesAdmissionSlot() {
        PowerTopologyBudgets tiny = new PowerTopologyBudgets(
                "test-tiny", 1, 50_000_000L, 8_192, 4_096, 1, 8_192);
        PowerTopologyScheduler smallScheduler =
                new PowerTopologyScheduler(tiny, SpanningForestEngine::new);
        ComponentRegistry smallRegistry = new ComponentRegistry(PowerTypes.catalog());
        PowerNetworkSystem smallSystem = new PowerNetworkSystem(smallRegistry, smallScheduler);
        smallRegistry.addListener(smallSystem);

        ShipKey first = admit(smallSystem, 20);
        ShipKey second = admit(smallSystem, 21);
        ShipKey third = admit(smallSystem, 22);
        register(smallRegistry, first, PowerTypes.CONDUIT, cell(0), 0, 16, true);
        assertTrue(smallSystem.graph(first).isPresent());
        assertTrue(smallSystem.graph(second).isPresent());
        assertTrue(smallSystem.graph(third).isEmpty(), "capacity 2 refuses the third ship");

        ShipHandle firstActive = new ShipHandle(first, smallScheduler.epoch(first));
        ShipHandle quiescing = new ShipHandle(first, firstActive.epoch().next());
        ShipHandle suspended = new ShipHandle(first, quiescing.epoch().next());
        smallSystem.onLifecycleTransition(new ShipLifecycleTransition(
                firstActive, quiescing, ShipLifecycleState.ACTIVE, ShipLifecycleState.QUIESCING,
                LifecycleReason.ABSENT_FROM_LOADED_SET, stamp()));
        smallSystem.onLifecycleTransition(new ShipLifecycleTransition(
                quiescing, suspended, ShipLifecycleState.QUIESCING, ShipLifecycleState.SUSPENDED,
                LifecycleReason.PERSISTENCE_ACKNOWLEDGED, stamp()));
        assertTrue(smallSystem.graph(first).isEmpty(), "suspension released the slot");
        boolean stillPersisted = smallSystem.snapshotDirtyGraphs().stream()
                .anyMatch(state -> state.ship().equals(first)
                        && state.snapshot().nodes().size() == 1);
        assertTrue(stillPersisted, "the suspended ship's final graph is still written in P10");

        register(smallRegistry, third, PowerTypes.CONDUIT, cell(0), 0, 16, true);
        assertTrue(smallSystem.graph(third).isPresent(),
                "a component event re-tries the refused admission once a slot is free");
        assertEquals(1, smallSystem.graph(third).orElseThrow().nodeCount());
    }

    @Test
    @DisplayName("an idle converged system pumps nothing")
    void idlePumpsNothing() {
        ShipKey ship = admit(system, 10);
        register(registry, ship, PowerTypes.CONDUIT, cell(0), 0, 16, true);
        drainOn(system, ship);
        PowerTickResult idle = system.pumpTopology();
        assertEquals(0, idle.examinedDirty());
        assertEquals(0, idle.syncVisits());
    }

    @Test
    @DisplayName("link capacity feeds edge capacity as the smaller endpoint rating")
    void edgeCapacityIsMinOfEndpointRatings() {
        ShipKey ship = admit(system, 11);
        register(registry, ship, PowerTypes.CONDUIT, cell(0), 0, 16, true);
        register(registry, ship, PowerTypes.CONDUIT, cell(1), 0, 4, true);
        drainOn(system, ship);
        PowerGraph graph = system.graph(ship).orElseThrow();
        assertEquals(1, graph.edgeCount());
        assertEquals(4, graph.edges().get(0).capacity());
    }

    @Test
    @DisplayName("automatic physical rerouting restores an isolated load, then reopens its tie after repair")
    void emergencyReroutingAndRepair() {
        ShipKey ship = admit(system, 30);
        register(registry, ship, PowerTypes.GENERATOR, cell(0), 64, 64, true);
        var tie = register(registry, ship, PowerTypes.BREAKER, cell(1), 0, 64, false);
        var consumer = register(registry, ship, PowerTypes.CONSUMER, cell(2), 8, 64, true);
        var local = register(registry, ship, PowerTypes.GENERATOR, cell(3), 64, 64, true);
        var id = PowerNodeId.ofComponent(consumer.key());
        damage(registry, local);
        var view = drainOn(system, ship);
        var baseline = dev.voidcraft.model.power.PowerAllocator.allocate(
                view, java.util.Map.of(), java.util.Map.of(), java.util.Map.of(), java.util.List.of());
        assertEquals(0, baseline.consumers().get(id).served());
        assertTrue(system.configureEmergency(handle(ship), dev.voidcraft.model.power.EmergencyPowerMode.AUTO));
        for (int i = 0; i < 1000 && !closed(tie); i++) {
            emergencyTick(ship);
            system.emergency().awaitEvaluation();
        }
        assertTrue(closed(tie), "the real physical breaker was automatically closed");
        var restored = dev.voidcraft.model.power.PowerAllocator.allocate(drainOn(system, ship),
                java.util.Map.of(), java.util.Map.of(), java.util.Map.of(), java.util.List.of());
        assertEquals(8, restored.consumers().get(id).served());
        repair(registry, fresh(registry, local));
        for (int i = 0; i < 1000 && closed(tie); i++) {
            emergencyTick(ship);
            system.emergency().awaitEvaluation();
        }
        assertFalse(closed(tie), "repaired local generation allows the normal isolation to return");
        assertTrue(system.emergency().status(ship).operations() >= 2);
    }

    @Test
    @DisplayName("a manual breaker override is never selected by emergency restoration")
    void emergencyManualOverride() {
        ShipKey ship = admit(system, 31);
        register(registry, ship, PowerTypes.GENERATOR, cell(0), 64, 64, true);
        var tie = register(registry, ship, PowerTypes.BREAKER, cell(1), 0, 64, false);
        register(registry, ship, PowerTypes.CONSUMER, cell(2), 8, 64, true);
        drainOn(system, ship);
        assertTrue(system.configureEmergency(handle(ship), dev.voidcraft.model.power.EmergencyPowerMode.AUTO));
        system.setBreaker(handle(ship), tie.key(), false, stamp()).orElseThrow();
        for (int i = 0; i < 300; i++) {
            emergencyTick(ship);
            system.emergency().awaitEvaluation();
        }
        assertFalse(closed(tie));
        assertEquals(1, system.emergency().status(ship).manualOverrides());
    }

    /** The Engineering panel's breaker rows: a crew order reads CREW, and Auto may no longer use that breaker. */
    @Test
    void aHandFlippedBreakerReadsCrewAndAutoMayNotUseIt() {
        ShipKey ship = admit(system, 40);
        register(registry, ship, PowerTypes.GENERATOR, cell(0), 64, 64, true);
        var tie = register(registry, ship, PowerTypes.BREAKER, cell(1), 0, 64, false);
        register(registry, ship, PowerTypes.CONSUMER, cell(2), 8, 64, true);
        drainOn(system, ship);
        assertTrue(system.configureEmergency(handle(ship), EmergencyPowerMode.AUTO));
        var asBuilt = system.breakerRows(ship).get(tie.key());
        assertEquals(BreakerMover.AS_BUILT, asBuilt.lastBy());
        assertFalse(asBuilt.closed());
        assertTrue(asBuilt.autoMayUse());
        assertTrue(asBuilt.tie(), "an open breaker between two networks is a tie Auto could close");
        system.setBreaker(handle(ship), tie.key(), true, stamp()).orElseThrow();
        drainOn(system, ship);
        var flipped = system.breakerRows(ship).get(tie.key());
        assertEquals(BreakerMover.CREW, flipped.lastBy());
        assertTrue(flipped.closed());
        assertFalse(flipped.autoMayUse());
        assertEquals(List.of(new PowerNetworkSystem.BreakerChange(tie.key(), true, BreakerMover.CREW)),
                system.drainBreakerChanges().get(ship));
        assertTrue(system.drainBreakerChanges().isEmpty(), "a drain takes the changes once");
    }

    /** Auto's close reads AUTO, and an overload trip reads TRIPPED and takes the breaker from Auto. */
    @Test
    void anAutoCloseAndATripAreToldApart() {
        ShipKey ship = admit(system, 41);
        register(registry, ship, PowerTypes.GENERATOR, cell(0), 64, 64, true);
        var tie = register(registry, ship, PowerTypes.BREAKER, cell(1), 0, 64, false);
        register(registry, ship, PowerTypes.CONSUMER, cell(2), 8, 64, true);
        var local = register(registry, ship, PowerTypes.GENERATOR, cell(3), 64, 64, true);
        damage(registry, local);
        drainOn(system, ship);
        assertTrue(system.configureEmergency(handle(ship), EmergencyPowerMode.AUTO));
        for (int i = 0; i < 1000 && !closed(tie); i++) {
            emergencyTick(ship);
            system.emergency().awaitEvaluation();
        }
        drainOn(system, ship);
        var auto = system.breakerRows(ship).get(tie.key());
        assertEquals(BreakerMover.AUTO, auto.lastBy());
        assertTrue(auto.closed());
        assertTrue(auto.autoMayUse());
        assertTrue(auto.tie(), "a tie Auto closed still reads as a tie");
        system.tripBreaker(handle(ship), tie.key(), stamp()).orElseThrow();
        drainOn(system, ship);
        var tripped = system.breakerRows(ship).get(tie.key());
        assertEquals(BreakerMover.TRIPPED, tripped.lastBy());
        assertFalse(tripped.closed());
        assertFalse(tripped.autoMayUse());
        assertEquals(List.of(new PowerNetworkSystem.BreakerChange(tie.key(), true, BreakerMover.AUTO),
                new PowerNetworkSystem.BreakerChange(tie.key(), false, BreakerMover.TRIPPED)),
                system.drainBreakerChanges().get(ship));
    }

    /** A press that does not move the breaker, or names no breaker, commits no change. */
    @Test
    void anUnchangedOrRefusedPressRecordsNoChange() {
        ShipKey ship = admit(system, 42);
        register(registry, ship, PowerTypes.GENERATOR, cell(0), 64, 64, true);
        var breaker = register(registry, ship, PowerTypes.BREAKER, cell(1), 0, 64, true);
        var consumer = register(registry, ship, PowerTypes.CONSUMER, cell(2), 8, 64, true);
        drainOn(system, ship);
        assertEquals(0, system.setBreaker(handle(ship), breaker.key(), true, stamp()).orElseThrow());
        assertFalse(system.setBreaker(handle(ship), consumer.key(), false, stamp()).isAvailable());
        assertTrue(system.drainBreakerChanges().isEmpty());
        assertEquals(BreakerMover.AS_BUILT, system.breakerRows(ship).get(breaker.key()).lastBy());
    }

    @Test
    void automaticTieClosesWhileAnotherBatteryDrains() {
        ShipKey ship = admit(system, 32);
        register(registry, ship, PowerTypes.GENERATOR, cell(0), 64, 64, true);
        var tie = register(registry, ship, PowerTypes.BREAKER, cell(1), 0, 64, false);
        register(registry, ship, PowerTypes.CONSUMER, cell(2), 8, 64, true);
        var battery = register(registry, ship, PowerTypes.STORAGE, cell(8), 102_400, 64, true);
        register(registry, ship, PowerTypes.CONSUMER, cell(9), 1, 64, true);
        var batteryId = PowerNodeId.ofComponent(battery.key());
        Map<PowerNodeId, Integer> energy = Map.of(batteryId, 80_000);
        assertTrue(system.configureEmergency(handle(ship), EmergencyPowerMode.AUTO));
        for (int i = 0; i < 300 && !closed(tie); i++) {
            energy = emergencyTick(ship, energy);
            system.emergency().awaitEvaluation();
        }
        assertTrue(energy.get(batteryId) < 80_000);
        assertTrue(closed(tie), "unrelated ongoing discharge must not discard the tie plan");
    }

    @Test
    void automaticTieStaysClosedWhenOnlyBatteryCouldFeedItsIsolatedSection() {
        ShipKey ship = admit(system, 33);
        register(registry, ship, PowerTypes.GENERATOR, cell(0), 64, 64, true);
        var tie = register(registry, ship, PowerTypes.BREAKER, cell(1), 0, 64, false);
        register(registry, ship, PowerTypes.CONSUMER, cell(2), 8, 64, true);
        var battery = register(registry, ship, PowerTypes.STORAGE, cell(3), 102_400, 64, true);
        assertTrue(system.configureEmergency(handle(ship), EmergencyPowerMode.AUTO));
        for (int i = 0; i < 300 && !closed(tie); i++) {
            emergencyTick(ship);
            system.emergency().awaitEvaluation();
        }
        assertTrue(closed(tie));
        var full = Map.of(PowerNodeId.ofComponent(battery.key()), 102_400);
        for (int i = 0; i < 400 && closed(tie); i++) {
            emergencyTick(ship, full);
            system.emergency().awaitEvaluation();
        }
        assertTrue(closed(tie), "even a full battery is not recovered local generation");
        assertEquals(1, system.emergency().status(ship).operations());
    }

    /**
     * A dead side with air and no battery, tied to a battery bank: Auto closes the tie so the battery feeds the air,
     * and the lock then keeps that battery for the air alone.
     */
    @Test
    void autoClosesATieToReachABatteryForAir() {
        ShipKey ship = admit(system, 34);
        var battery = register(registry, ship, PowerTypes.STORAGE, cell(0), 102_400, 64, true);
        var tie = register(registry, ship, PowerTypes.BREAKER, cell(1), 0, 64, false);
        register(registry, ship, PowerTypes.CONDUIT, cell(2), 0, 64, true);
        PowerAttachedLoad air = new PowerAttachedLoad(new ComponentKey(9_001L), new BlockCell(2, 1, 0), 4,
                PowerPriority.NORMAL, true);
        LifeSupportLock lock = new LifeSupportLock();
        Map<PowerNodeId, Integer> energy = Map.of(PowerNodeId.ofComponent(battery.key()), 102_400);
        assertTrue(system.configureEmergency(handle(ship), EmergencyPowerMode.AUTO));
        for (int i = 0; i < 300 && !closed(tie); i++) {
            energy = lockedTick(ship, energy, List.of(air), lock).storedEnergy();
            system.emergency().awaitEvaluation();
        }
        assertTrue(closed(tie), "Auto reached the battery for the air");
        PowerAllocationView after = null;
        for (int i = 0; i < 3; i++) {
            after = lockedTick(ship, energy, List.of(air), lock);
            energy = after.storedEnergy();
        }
        assertEquals(4, after.attached().get(air.key()).served(), "the air is fed");
        assertTrue(lock.status(ship).active(), "the merged side has no plant: its battery feeds only the air");
    }

    /**
     * A locked dead side (battery, air and a gun) tied to a live plant whose own load takes all it makes. Closing the
     * tie would feed the gun only by dropping the lock, so Auto leaves it open.
     */
    @Test
    void autoDoesNotCloseATieThatOnlyFeedsGunsUnderTheLock() {
        ShipKey ship = admit(system, 35);
        register(registry, ship, PowerTypes.CONSUMER, cell(-1), 64, 64, true);
        register(registry, ship, PowerTypes.GENERATOR, cell(0), 64, 64, true);
        var tie = register(registry, ship, PowerTypes.BREAKER, cell(1), 0, 64, false);
        var battery = register(registry, ship, PowerTypes.STORAGE, cell(2), 102_400, 64, true);
        var gun = register(registry, ship, PowerTypes.CONSUMER, cell(3), 8, 64, true);
        PowerAttachedLoad air = new PowerAttachedLoad(new ComponentKey(9_002L), new BlockCell(2, 1, 0), 4,
                PowerPriority.NORMAL, true);
        LifeSupportLock lock = new LifeSupportLock();
        Map<PowerNodeId, Integer> energy = Map.of(PowerNodeId.ofComponent(battery.key()), 102_400);
        assertTrue(system.configureEmergency(handle(ship), EmergencyPowerMode.AUTO));
        PowerAllocationView view = null;
        for (int i = 0; i < 300; i++) {
            view = lockedTick(ship, energy, List.of(air), lock);
            energy = view.storedEnergy();
            system.emergency().awaitEvaluation();
        }
        assertTrue(lock.status(ship).active(), "the dead side is locked");
        assertEquals(0, view.consumers().get(PowerNodeId.ofComponent(gun.key())).served(), "the gun gets nothing");
        assertEquals(4, view.attached().get(air.key()).served(), "the air is fed from the battery");
        assertFalse(closed(tie), "no tie is closed only to spend the locked battery on a gun");
    }

    /** One P5 tick as {@link PowerAllocationSystem#solve} runs it: judge the lock, solve under it, let Auto look. */
    private PowerAllocationView lockedTick(ShipKey ship, Map<PowerNodeId, Integer> stored,
            List<PowerAttachedLoad> attached, LifeSupportLock lock) {
        var view = drainOn(system, ship);
        var index = PowerAllocator.index(view);
        var now = stamp();
        var normal = PowerAllocator.allocate(view, index, stored, Map.of(), Map.of(), attached, Map.of());
        var locks = lock.select(ship, now.tick(), view, index, normal, attached,
                dev.voidcraft.model.combat.ShipCombatStatus.OPERATIONAL, dev.voidcraft.model.bridge.AlertLevel.NOMINAL,
                () -> PowerAllocator.allocate(view, Map.of(), Map.of(), Map.of(), attached, Map.of()));
        var solved = locks.isEmpty() ? normal
                : PowerAllocator.allocate(view, index, stored, Map.of(), Map.of(), attached, Map.of(), locks);
        lock.measure(ship, view, solved, () -> solved);
        system.emergency().observe(handle(ship), now, view, solved, stored, Map.of(), Map.of(), attached, Map.of(),
                locks);
        system.emergency().commit(handle(ship), now);
        return solved;
    }

    private boolean closed(ComponentRecord breaker) {
        return ((PowerLinkExtension) fresh(registry, breaker).extension().orElseThrow()).closed();
    }

    private void emergencyTick(ShipKey ship) {
        emergencyTick(ship, Map.of());
    }

    private Map<PowerNodeId, Integer> emergencyTick(ShipKey ship, Map<PowerNodeId, Integer> stored) {
        var view = drainOn(system, ship);
        var baseline = PowerAllocator.allocate(view, stored, Map.of(), Map.of(), List.of());
        var now = stamp();
        system.emergency().observe(handle(ship), now, view, baseline, stored, Map.of(), Map.of(), List.of(), Map.of(),
                Set.of());
        system.emergency().commit(handle(ship), now);
        return baseline.storedEnergy();
    }

    private ShipKey admitBoth(long key) {
        admit(oracleSystem, key);
        return admit(system, key);
    }

    private ShipKey admit(PowerNetworkSystem target, long key) {
        ShipKey ship = new ShipKey(key);
        ShipHandle untracked = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(ship, untracked.epoch().next());
        ShipHandle active = new ShipHandle(ship, discovered.epoch().next());
        target.onLifecycleTransition(new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, stamp()));
        target.onLifecycleTransition(new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, stamp()));
        return ship;
    }

    private ComponentRecord registerBoth(
            ShipKey ship, ComponentTypeId type, BlockCell cell, int declared, int link) {
        register(oracleRegistry, ship, type, cell, declared, link, true);
        return register(registry, ship, type, cell, declared, link, true);
    }

    private ComponentRecord register(
            ComponentRegistry target,
            ShipKey ship,
            ComponentTypeId type,
            BlockCell cell,
            int declared,
            int link,
            boolean closed) {
        return target.register(
                ship,
                type,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(type, declared, link, closed)),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private void damage(ComponentRegistry target, ComponentRecord record) {
        ComponentRecord live = fresh(target, record);
        target.update(
                live.key(),
                live.ship(),
                live.revision(),
                new ComponentHealth(0, 100),
                ComponentOperatingState.INOPERATIVE,
                live.extension(),
                ComponentCause.DAMAGE,
                stamp()).orElseThrow();
    }

    private void repair(ComponentRegistry target, ComponentRecord live) {
        target.update(
                live.key(),
                live.ship(),
                live.revision(),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                live.extension(),
                ComponentCause.REPAIR,
                stamp()).orElseThrow();
    }

    private void openOracleBreaker(ShipKey ship, ComponentRecord breaker, boolean closed) {
        ComponentRecord live = oracleRegistry.get(breaker.key(), ship).orElseThrow();
        PowerLinkExtension extension = (PowerLinkExtension) live.extension().orElseThrow();
        oracleRegistry.update(
                live.key(),
                ship,
                live.revision(),
                live.health(),
                live.operatingState(),
                Optional.of(extension.withClosed(closed)),
                ComponentCause.EXPLICIT_MUTATION,
                stamp()).orElseThrow();
    }

    private ComponentRecord fresh(ComponentRegistry target, ComponentRecord record) {
        return target.get(record.key(), record.ship()).orElseThrow();
    }

    private PowerPublishedView drain(ShipKey ship) {
        drainOn(oracleSystem, ship);
        return drainOn(system, ship);
    }

    private PowerPublishedView drainOn(PowerNetworkSystem target, ShipKey ship) {
        for (int i = 0; i < 1_000; i++) {
            PowerPublishedView view = target.published(ship).orElse(null);
            if (view != null && !view.dirty() && !target.dirty(ship)) {
                return view;
            }
            target.pumpTopology();
        }
        throw new AssertionError("published view did not converge for " + ship);
    }

    /** The derived partition must equal a full-rebuild oracle fed the same physical history. */
    private void assertOracleAgrees(ShipKey ship) {
        PowerPublishedView actual = drainOn(system, ship);
        PowerPublishedView expected = drainOn(oracleSystem, ship);
        assertEquals(expected.checksum(), actual.checksum(),
                "incremental partition diverged from the full-rebuild oracle");
    }

    private ShipHandle handle(ShipKey ship) {
        return new ShipHandle(ship, scheduler.epoch(ship));
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }

    private static BlockCell cell(int x) {
        return new BlockCell(x, 0, 0);
    }
}
