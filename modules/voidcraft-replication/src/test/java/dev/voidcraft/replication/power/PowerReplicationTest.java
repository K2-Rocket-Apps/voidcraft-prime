package dev.voidcraft.replication.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.contract.power.PowerNetworkSummaryProjection;
import dev.voidcraft.contract.power.PowerShipProjection;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentTypeId;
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
import java.lang.reflect.RecordComponent;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Owners and allies receive bounded declared aggregates; an unauthorized observer receives an
 * omitted projection, and no projection ever names a member node or cell.
 */
class PowerReplicationTest {

    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private final PowerProjector projector = new PowerProjector();
    private ComponentRegistry registry;
    private PowerNetworkSystem system;
    private PowerAllocationSystem allocation;
    private long tick = 1L;

    @BeforeEach
    void setUp() {
        registry = new ComponentRegistry(PowerTypes.catalog());
        system = new PowerNetworkSystem(registry, new PowerTopologyScheduler(
                PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, system);
        registry.addListener(system);
        registry.addListener(allocation);
    }

    @Test
    @DisplayName("an unauthorized observer gets an omitted projection with no fields at all")
    void unauthorizedObserverIsOmitted() {
        ShipKey ship = admit(1);
        register(ship, PowerTypes.CONDUIT, new BlockCell(0, 0, 0), 0, 16);
        drain(ship);

        PowerShipProjection enemy =
                projector.project(system, ship, ObserverRelation.UNAUTHORIZED);
        assertEquals(PowerShipProjection.omitted(), enemy);
        assertFalse(enemy.available());
        assertTrue(enemy.networks().isEmpty());
        assertEquals(0L, enemy.topologyVersion());
        assertEquals(0, enemy.isolatedCount());
        assertEquals(0, enemy.omittedNetworkCount());
    }

    @Test
    @DisplayName("owner and ally see the same bounded aggregates matching the registered line")
    void ownerAndAllySeeMatchingAggregates() {
        ShipKey ship = admit(2);
        register(ship, PowerTypes.GENERATOR, new BlockCell(0, 0, 0), 64, 16);
        register(ship, PowerTypes.CONDUIT, new BlockCell(1, 0, 0), 0, 16);
        register(ship, PowerTypes.CONDUIT, new BlockCell(2, 0, 0), 0, 16);
        register(ship, PowerTypes.CONSUMER, new BlockCell(3, 0, 0), 8, 16);
        PowerPublishedView view = drain(ship);

        PowerShipProjection owner = projector.project(system, ship, ObserverRelation.OWNER);
        assertTrue(owner.available());
        assertFalse(owner.dirty());
        assertEquals(view.topologyVersion(), owner.topologyVersion());
        assertEquals(1, owner.networks().size());
        assertEquals(0, owner.isolatedCount());
        assertEquals(0, owner.omittedNetworkCount());
        PowerNetworkSummaryProjection network = owner.networks().get(0);
        assertEquals(4, network.nodeCount());
        assertEquals(2, network.conduitCount());
        assertEquals(0, network.breakerCount());
        assertEquals(64, network.generationCapacity());
        assertEquals(0, network.storageCapacity());
        assertEquals(8, network.consumerDemand());

        assertEquals(owner, projector.project(system, ship, ObserverRelation.ALLIED));
    }

    @Test
    @DisplayName("an allocated solve fills generation and consumption on the entitled projection")
    void allocatedWattsAreProjected() {
        ShipKey ship = admit(5);
        register(ship, PowerTypes.GENERATOR, new BlockCell(0, 0, 0), 64, 16);
        register(ship, PowerTypes.CONSUMER, new BlockCell(1, 0, 0), 8, 16);
        drain(ship);
        allocation.solve(handle(ship), stamp()).orElseThrow();

        PowerNetworkSummaryProjection network =
                projector.project(system, allocation, ship, ObserverRelation.OWNER).networks().get(0);
        assertEquals(64, network.generation());
        assertEquals(8, network.consumption());
        assertEquals(0, network.storageCharge());
        assertEquals(56, network.unused());
        PowerShipProjection enemy =
                projector.project(system, allocation, ship, ObserverRelation.UNAUTHORIZED);
        assertEquals(PowerShipProjection.omitted(), enemy);
    }

    @Test
    @DisplayName("the projection shape carries aggregates only, never member node ids or cells")
    void projectionCarriesNoRouteData() {
        assertEquals(
                List.of("available", "topologyVersion", "dirty", "networks", "isolatedCount",
                        "omittedNetworkCount"),
                Stream.of(PowerShipProjection.class.getRecordComponents())
                        .map(RecordComponent::getName).toList());
        assertEquals(
                List.of("networkToken", "nodeCount", "conduitCount", "breakerCount",
                        "generationCapacity", "storageCapacity", "consumerDemand",
                        "generation", "consumption", "storageCharge", "storageDischarge", "unused"),
                Stream.of(PowerNetworkSummaryProjection.class.getRecordComponents())
                        .map(RecordComponent::getName).toList());
    }

    @Test
    @DisplayName("beyond the network bound the list is capped and the remainder is counted")
    void networksBeyondTheBoundAreCounted() {
        ShipKey ship = admit(3);
        int total = PowerProjector.MAX_NETWORKS + 2;
        for (int i = 0; i < total; i++) {
            // Two cells apart: no face adjacency, so every conduit is its own network.
            register(ship, PowerTypes.CONDUIT, new BlockCell(i * 2, 0, 0), 0, 16);
        }
        drain(ship);

        PowerShipProjection owner = projector.project(system, ship, ObserverRelation.OWNER);
        assertEquals(PowerProjector.MAX_NETWORKS, owner.networks().size());
        assertEquals(2, owner.omittedNetworkCount());
    }

    @Test
    @DisplayName("a mutation after publication projects dirty until the scheduler catches up")
    void mutationProjectsDirty() {
        ShipKey ship = admit(4);
        register(ship, PowerTypes.CONDUIT, new BlockCell(0, 0, 0), 0, 16);
        drain(ship);
        assertFalse(projector.project(system, ship, ObserverRelation.OWNER).dirty());

        register(ship, PowerTypes.CONDUIT, new BlockCell(1, 0, 0), 0, 16);
        assertTrue(projector.project(system, ship, ObserverRelation.OWNER).dirty(),
                "the projector reports the published view as catching up, it never clears it");
    }

    private ShipKey admit(long key) {
        ShipKey ship = new ShipKey(key);
        ShipHandle untracked = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(ship, untracked.epoch().next());
        ShipHandle active = new ShipHandle(ship, discovered.epoch().next());
        system.onLifecycleTransition(new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, stamp()));
        system.onLifecycleTransition(new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, stamp()));
        allocation.onLifecycleTransition(new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, stamp()));
        allocation.onLifecycleTransition(new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, stamp()));
        return ship;
    }

    private void register(
            ShipKey ship, ComponentTypeId type, BlockCell cell, int declared, int link) {
        registry.register(
                ship,
                type,
                new ComponentPlacement(cell, UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(type, declared, link, true)),
                ComponentCause.FIXTURE,
                stamp()).orElseThrow();
    }

    private PowerPublishedView drain(ShipKey ship) {
        for (int i = 0; i < 1_000; i++) {
            PowerPublishedView view = system.published(ship).orElse(null);
            if (view != null && !view.dirty() && !system.dirty(ship)) {
                return view;
            }
            system.pumpTopology();
        }
        throw new AssertionError("published view did not converge for " + ship);
    }

    private TickStamp stamp() {
        return new TickStamp(tick++);
    }

    private ShipHandle handle(ShipKey ship) {
        return new ShipHandle(ship, system.scheduler().epoch(ship));
    }
}
