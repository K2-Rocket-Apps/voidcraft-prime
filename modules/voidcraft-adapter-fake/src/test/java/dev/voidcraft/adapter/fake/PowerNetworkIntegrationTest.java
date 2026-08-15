package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.power.PowerCommandOrigin;
import dev.voidcraft.domain.power.PowerCommands;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerChecksum;
import dev.voidcraft.model.power.PowerNetworkAggregates;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #15 end to end through the fake Ship API: placed power blocks are discovered under a
 * bounded cell budget, become registry components, and form capacity-bearing networks; block
 * edits, breaker commands, and unload/reload all reach the published view without any whole-ship
 * scan outside the discovery budget.
 *
 * <p>This test deliberately composes only module edges the architecture rules allow from
 * adapter-fake: domain systems and model values, no application driver and no projector.
 */
class PowerNetworkIntegrationTest {

    private static final ActorKey CHIEF = new ActorKey(7L);

    private FakeShipWorld world;
    private ShipKey key;
    private ComponentRegistry registry;
    private PowerTopologyScheduler scheduler;
    private PowerNetworkSystem power;
    private PowerCommands commands;
    private IncrementalComponentDiscovery discovery;
    private long plan = 100L;

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        key = world.directory().activeShips().iterator().next().ship();
        registry = new ComponentRegistry(PowerTypes.catalog());
        scheduler = new PowerTopologyScheduler(
                PowerTopologyBudgets.tierS(), SpanningForestEngine::new);
        power = new PowerNetworkSystem(registry, scheduler);
        commands = new PowerCommands(power, (actor, ship) -> actor.equals(CHIEF));
        registry.addListener(power);
        world.lifecycle().addLifecycleListener(power);
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(catalog);
        discovery = new IncrementalComponentDiscovery(
                registry, catalog, world.blocks(), world.lifecycle());
        // The fake's initial ship was born ACTIVE before any listener existed; one unload/reload
        // round is the honest way for a late subscriber to observe its lifecycle, and it is also
        // the path a real server takes on every restart.
        world.suspend(key);
        world.reload(key);
        drainDiscovery();
    }

    @Test
    @DisplayName("placed power blocks form capacity-bearing networks from physical placement")
    void placedBlocksFormNetworks() {
        commit(
                set(cell(0), PowerTypes.GENERATOR_BLOCK),
                set(cell(1), PowerTypes.CONDUIT_BLOCK),
                set(cell(2), PowerTypes.CONDUIT_BLOCK),
                set(cell(3), PowerTypes.CONSUMER_BLOCK),
                set(new BlockCell(9, 9, 14), PowerTypes.CONDUIT_BLOCK));
        drainDiscovery();
        PowerPublishedView view = drainTopology();

        assertEquals(2, view.aggregates().size());
        PowerNetworkAggregates line = largest(view);
        assertEquals(4, line.nodeCount());
        assertEquals(2, line.conduitCount());
        assertEquals(PowerDiscoveryRules.DEFAULT_GENERATION_CAPACITY, line.generationCapacity());
        assertEquals(PowerDiscoveryRules.DEFAULT_CONSUMER_DEMAND, line.consumerDemand());
    }

    @Test
    @DisplayName("removing and replacing a conduit block splits and re-merges the network")
    void blockEditsSplitAndMerge() {
        commit(
                set(cell(0), PowerTypes.CONDUIT_BLOCK),
                set(cell(1), PowerTypes.CONDUIT_BLOCK),
                set(cell(2), PowerTypes.CONDUIT_BLOCK));
        drainDiscovery();
        assertEquals(1, drainTopology().aggregates().size());
        ComponentRecord middle = componentAt(cell(1));

        commit(new BlockMutation.RemoveBlock(cell(1)));
        drainDiscovery();
        assertEquals(2, drainTopology().aggregates().size());

        commit(set(cell(1), PowerTypes.CONDUIT_BLOCK));
        drainDiscovery();
        PowerPublishedView merged = drainTopology();
        assertEquals(1, merged.aggregates().size());
        assertNotEquals(middle.key(), componentAt(cell(1)).key(),
                "a physically replaced block is a new component, not a resurrected key");
    }

    @Test
    @DisplayName("a breaker authored by a block gates exactly its physical links")
    void breakerBlockGatesItsLinks() {
        commit(
                set(cell(0), PowerTypes.CONDUIT_BLOCK),
                set(cell(1), PowerTypes.BREAKER_BLOCK),
                set(cell(2), PowerTypes.CONDUIT_BLOCK));
        drainDiscovery();
        assertEquals(1, drainTopology().aggregates().size());

        ComponentRecord breaker = componentAt(cell(1));
        int toggled = commands.setBreaker(
                PowerCommandOrigin.CLIENT,
                world.handleOf(key),
                CHIEF,
                breaker.key(),
                false,
                1L,
                world.tick()).orElseThrow();
        assertEquals(2, toggled);
        assertEquals(3, drainTopology().aggregates().size());

        commands.setBreaker(
                PowerCommandOrigin.CLIENT, world.handleOf(key), CHIEF, breaker.key(), true, 2L,
                world.tick()).orElseThrow();
        assertEquals(1, drainTopology().aggregates().size());
    }

    @Test
    @DisplayName("unload and reload preserve component keys and the derived partition")
    void unloadReloadPreservesTopology() {
        commit(
                set(cell(0), PowerTypes.GENERATOR_BLOCK),
                set(cell(1), PowerTypes.CONDUIT_BLOCK),
                set(cell(2), PowerTypes.CONSUMER_BLOCK));
        drainDiscovery();
        PowerPublishedView before = drainTopology();
        PowerChecksum expected = before.checksum();
        ComponentRecord conduit = componentAt(cell(1));

        world.suspend(key);
        world.reload(key);
        drainDiscovery();
        PowerPublishedView after = drainTopology();

        assertEquals(expected, after.checksum(), "reload rebuilt the same partition");
        assertEquals(conduit.key(), componentAt(cell(1)).key(), "revalidation kept the stable key");
        assertTrue(after.ownershipValid());
    }

    private static BlockCell cell(int x) {
        return new BlockCell(x, 9, 0);
    }

    private BlockMutation set(BlockCell cell, BlockTypeId block) {
        return new BlockMutation.SetBlock(cell, block);
    }

    private void commit(BlockMutation... mutations) {
        world.blocks().commit(new BlockMutationPlan(
                world.handleOf(key), new PlanId(plan++), List.of(mutations)))
                .orElseThrow();
    }

    private void drainDiscovery() {
        int guard = 0;
        while (discovery.hasPendingDiscovery()) {
            discovery.processDiscovery(world.tick(), 64);
            if (++guard > 10_000) {
                throw new AssertionError("discovery did not converge");
            }
        }
    }

    private PowerPublishedView drainTopology() {
        for (int i = 0; i < 1_000; i++) {
            PowerPublishedView view = power.published(key).orElse(null);
            if (view != null && !view.dirty() && !power.dirty(key)) {
                return view;
            }
            power.pumpTopology();
        }
        throw new AssertionError("published view did not converge");
    }

    private ComponentRecord componentAt(BlockCell cell) {
        for (ComponentRecord record : registry.recordsOf(key)) {
            if (record.placement().cell().equals(cell)) {
                return record;
            }
        }
        throw new AssertionError("no component at " + cell);
    }

    private PowerNetworkAggregates largest(PowerPublishedView view) {
        PowerNetworkAggregates best = null;
        for (PowerNetworkAggregates aggregates : view.aggregates().values()) {
            if (best == null || aggregates.nodeCount() > best.nodeCount()) {
                best = aggregates;
            }
        }
        return best;
    }
}
