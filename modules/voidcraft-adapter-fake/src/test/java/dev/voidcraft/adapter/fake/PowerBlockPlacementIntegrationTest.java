package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.component.MachineryAvailability;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerChecksum;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.power.ReactorThermalView;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.presentation.MachineryCondition;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import dev.voidcraft.model.topology.TopologyInvalidation;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #127 end to end through the fake Ship API: the four remaining power blocks and {@code
 * reactor_core} become the components {@code PowerNetworkIntegrationTest}, {@code
 * PowerAllocationIntegrationTest}, and {@code ReactorThermalIntegrationTest} already prove those
 * component types drive — but this is the first suite that places {@code power_storage} and
 * {@code reactor_core} rather than {@code fixture install}ing an equivalent component directly.
 *
 * <p>The suite composes only module edges adapter-fake may use: domain systems and model values,
 * no application driver and no projector.
 */
class PowerBlockPlacementIntegrationTest {

    private static final ModelVector FORWARD = new ModelVector(0, 1, 0);

    private FakeShipWorld world;
    private ShipKey key;
    private ComponentRegistry registry;
    private PowerNetworkSystem power;
    private PowerAllocationSystem allocation;
    private ReactorThermalSystem thermal;
    private IncrementalComponentDiscovery discovery;
    private long plan = 400L;

    @Test
    void queuedMachineryReplacementCannotBorrowTheOldPhysicalRecordsAppearance() {
        commit(set(cell(0), PowerTypes.REACTOR_CORE_BLOCK));
        drainDiscovery();
        ComponentRecord original = componentAt(cell(0));
        var handle = world.handleOf(key);
        assertTrue(discovery.matchesBacking(original,
                world.blocks().sample(handle, cell(0)).orElseThrow()));

        // These blocks author the same generator component type, but are different physical machinery.
        commit(set(cell(0), PowerTypes.GENERATOR_BLOCK));
        assertTrue(discovery.hasPendingDiscovery());
        assertEquals(original.revision(), componentAt(cell(0)).revision(),
                "the bounded discovery backlog still holds the old committed record");
        assertFalse(discovery.matchesBacking(original,
                world.blocks().sample(handle, cell(0)).orElseThrow()),
                "an undiscovered replacement must never borrow old active or damaged appearance");
        assertEquals(original.revision(), componentAt(cell(0)).revision(), "the guard is read-only");
        drainDiscovery();
        assertTrue(discovery.matchesBacking(componentAt(cell(0)),
                world.blocks().sample(handle, cell(0)).orElseThrow()));
    }

    @Test
    void appearanceFollowsRealPowerLossAndCommittedDamageWithoutChangingTheSimulation() {
        commit(set(cell(0), PowerTypes.REACTOR_CORE_BLOCK), set(cell(1), PowerTypes.CONDUIT_BLOCK),
                set(cell(2), PowerTypes.CONSUMER_BLOCK));
        drainDiscovery();
        ReactorThermalView view = tickOnce();
        ComponentRecord consumer = componentAt(cell(2));
        assertEquals(MachineryCondition.OFFLINE, MachineryAvailability.condition(componentAt(cell(0)), registry,
                power.published(key).orElseThrow(), allocation.last(key).orElseThrow(), null, null),
                "a reactor needs its own committed output status, not another generator's network supply");
        List<ComponentRecord> before = registry.recordsOf(key);
        assertEquals(MachineryCondition.ACTIVE, MachineryAvailability.condition(consumer, registry,
                power.published(key).orElseThrow(), allocation.last(key).orElseThrow(), view, null));
        assertEquals(before, registry.recordsOf(key), "deriving appearance must mutate no component");

        commit(new BlockMutation.RemoveBlock(cell(1)));
        drainDiscovery();
        tickOnce();
        assertEquals(MachineryCondition.OFFLINE, MachineryAvailability.condition(consumer, registry,
                power.published(key).orElseThrow(), allocation.last(key).orElseThrow(), view, null));

        var page = registry.snapshotRecordsAfter(key, Optional.empty(), 32);
        ComponentRecord injured = registry.update(consumer.key(), key, consumer.revision(),
                new ComponentHealth(consumer.health().maximum() - 1, consumer.health().maximum()),
                ComponentOperatingState.DEGRADED, consumer.extension(), ComponentCause.DAMAGE, world.tick())
                .orElseThrow();
        assertEquals(MachineryCondition.DAMAGED,
                MachineryAvailability.condition(injured, registry, null, null, null, null));
        assertTrue(page.matches().contains(consumer), "an already captured bounded page stays immutable");
        assertFalse(page.matches().contains(injured), "a later revision cannot alter the old page");
    }

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        key = world.directory().activeShips().iterator().next().ship();
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        registry = new ComponentRegistry(catalog);
        PowerTopologyScheduler scheduler = new PowerTopologyScheduler(
                PowerTopologyBudgets.tierS(), SpanningForestEngine::new);
        power = new PowerNetworkSystem(registry, scheduler);
        allocation = new PowerAllocationSystem(registry, power);
        thermal = new ReactorThermalSystem(
                registry, power, allocation, ReactorTuning.defaults(), Optional.empty());
        allocation.governGeneration(thermal);
        registry.addListener(power);
        registry.addListener(allocation);
        registry.addListener(thermal);
        world.lifecycle().addLifecycleListener(power);
        world.lifecycle().addLifecycleListener(allocation);
        world.lifecycle().addLifecycleListener(thermal);
        ComponentDiscoveryCatalog discoveryCatalog = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(discoveryCatalog);
        discovery = new IncrementalComponentDiscovery(
                registry, discoveryCatalog, world.blocks(), world.lifecycle());
        world.suspend(key);
        world.reload(key);
        drainDiscovery();
    }

    @Test
    @DisplayName("placing each of the five blocks authors a component with the extension a player actually gets")
    void placingEachBlockAuthorsTheExpectedComponent() {
        commit(
                set(cell(0), PowerTypes.BREAKER_BLOCK),
                set(cell(1), PowerTypes.GENERATOR_BLOCK),
                set(cell(2), PowerTypes.STORAGE_BLOCK),
                set(cell(3), PowerTypes.CONSUMER_BLOCK),
                set(cell(4), PowerTypes.REACTOR_CORE_BLOCK));
        drainDiscovery();

        PowerLinkExtension breaker = extensionAt(cell(0));
        assertEquals(PowerTypes.BREAKER, breaker.typeId());
        assertTrue(breaker.closed(), "a freshly placed breaker must not silently cut anything");

        PowerLinkExtension generator = extensionAt(cell(1));
        assertEquals(PowerTypes.GENERATOR, generator.typeId());
        assertEquals(PowerDiscoveryRules.DEFAULT_GENERATION_CAPACITY, generator.declaredCapacity());

        PowerLinkExtension storage = extensionAt(cell(2));
        assertEquals(PowerTypes.STORAGE, storage.typeId());
        assertEquals(PowerDiscoveryRules.DEFAULT_STORAGE_CAPACITY, storage.declaredCapacity());

        PowerLinkExtension consumer = extensionAt(cell(3));
        assertEquals(PowerTypes.CONSUMER, consumer.typeId());
        assertEquals(PowerDiscoveryRules.DEFAULT_CONSUMER_DEMAND, consumer.declaredCapacity());

        PowerLinkExtension reactorCore = extensionAt(cell(4));
        assertEquals(PowerTypes.GENERATOR, reactorCore.typeId(),
                "reactor_core authors a generator component, not a sixth power node type");
        assertEquals(PowerDiscoveryRules.DEFAULT_REACTOR_CAPACITY, reactorCore.declaredCapacity());
    }

    @Test
    @DisplayName("breaking one of the five blocks removes exactly its own component")
    void breakingOneRemovesExactlyItsOwnComponent() {
        commit(
                set(cell(0), PowerTypes.BREAKER_BLOCK),
                set(cell(1), PowerTypes.GENERATOR_BLOCK),
                set(cell(2), PowerTypes.STORAGE_BLOCK),
                set(cell(3), PowerTypes.CONSUMER_BLOCK),
                set(cell(4), PowerTypes.REACTOR_CORE_BLOCK));
        drainDiscovery();
        assertEquals(5, registry.recordsOf(key).size());

        commit(new BlockMutation.RemoveBlock(cell(2)));
        drainDiscovery();

        List<ComponentRecord> remaining = registry.recordsOf(key);
        assertEquals(4, remaining.size());
        assertTrue(remaining.stream().noneMatch(record -> record.placement().cell().equals(cell(2))),
                "the removed storage component must be gone");
        assertTrue(remaining.stream().anyMatch(record -> record.placement().cell().equals(cell(1))),
                "breaking the storage block must not touch the generator beside it");
    }

    @Test
    @DisplayName("placing a power block raises POWER_TOPOLOGY naming its own cell, not a whole-ship rescan")
    void placementRaisesALocalizedInvalidation() {
        // Drain whatever setUp's own reload queued before the mutation under test, so the
        // assertion below is about this commit's own invalidation and nothing earlier.
        drainInvalidations();

        commit(set(cell(5), PowerTypes.REACTOR_CORE_BLOCK));
        drainDiscovery();

        List<TopologyInvalidation> raised = discovery.invalidations().snapshot(key, 64);
        assertTrue(raised.stream().anyMatch(entry -> entry.topics().contains(InvalidationTopic.POWER_TOPOLOGY)),
                "PowerNetworkSystem must have something to react to");
        assertTrue(raised.stream().noneMatch(TopologyInvalidation::wholeShip),
                "one placed block must not invalidate the whole ship");
    }

    @Test
    @DisplayName("a placed reactor core is adopted under the warp-core profile; a plain generator is not")
    void reactorCoreUsesTheWarpCoreProfileAndGeneratorUsesAuxiliary() {
        commit(
                set(cell(0), PowerTypes.REACTOR_CORE_BLOCK),
                set(cell(1), PowerTypes.CONDUIT_BLOCK),
                set(cell(2), PowerTypes.CONSUMER_BLOCK),
                set(cell(6), PowerTypes.GENERATOR_BLOCK),
                set(cell(7), PowerTypes.CONDUIT_BLOCK),
                set(new BlockCell(8, 9, 0), PowerTypes.CONSUMER_BLOCK));
        drainDiscovery();
        drainTopology();

        ReactorThermalView view = tickOnce();
        assertEquals(2, view.reactors().size(), "both the reactor core and the plain generator are reactors");

        ReactorStatus reactorCore = statusAt(view, cell(0));
        ReactorStatus generator = statusAt(view, cell(6));
        assertEquals(ReactorMode.RUNNING, reactorCore.state().mode());
        assertEquals(ReactorMode.RUNNING, generator.state().mode());
        assertTrue(
                thermal.tuning().profileFor(reactorCore.declaredCapacityWatts())
                        == thermal.tuning().warpCore(),
                "a reactor core's declared capacity must select the warp-core profile");
        assertTrue(
                thermal.tuning().profileFor(generator.declaredCapacityWatts())
                        == thermal.tuning().auxiliary(),
                "an ordinary generator's declared capacity must select the auxiliary profile, or "
                        + "the two blocks are indistinguishable in play");
    }

    @Test
    @DisplayName("a block-built trunk reaches the same allocator outcome as the equivalent fixture-installed rig")
    void blockBuiltTrunkMatchesTheFixtureOracle() {
        commit(
                set(cell(0), PowerTypes.REACTOR_CORE_BLOCK),
                set(cell(1), PowerTypes.CONDUIT_BLOCK),
                set(cell(2), PowerTypes.BREAKER_BLOCK),
                set(cell(3), PowerTypes.STORAGE_BLOCK),
                set(cell(4), PowerTypes.CONSUMER_BLOCK));
        drainDiscovery();
        drainTopology();
        tickOnce();
        PowerAllocationView built = allocation.last(key).orElseThrow();
        assertTrue(built.conserves());

        // The oracle: the identical rig, at the identical cells, authored directly the way
        // `/voidcraftdev fixture install` does — a second, independently wired instance of this
        // suite over its own fresh ship, so the comparison is about rig geometry rather than
        // about discovery having run. A hand-assembled second stack with no lifecycle listener
        // was tried first and never saw its ship become ACTIVE, so PowerNetworkSystem published
        // nothing at all — the same reason `world.suspend/reload` runs once in setUp.
        PowerBlockPlacementIntegrationTest oracle = new PowerBlockPlacementIntegrationTest();
        oracle.setUp();
        oracle.installFixture(cell(0), PowerTypes.GENERATOR,
                new PowerLinkExtension(PowerTypes.GENERATOR, PowerDiscoveryRules.DEFAULT_REACTOR_CAPACITY,
                        PowerDiscoveryRules.DEFAULT_LINK_CAPACITY, true));
        oracle.installFixture(cell(1), PowerTypes.CONDUIT,
                new PowerLinkExtension(PowerTypes.CONDUIT, 0, PowerDiscoveryRules.DEFAULT_LINK_CAPACITY, true));
        oracle.installFixture(cell(2), PowerTypes.BREAKER,
                new PowerLinkExtension(PowerTypes.BREAKER, 0, PowerDiscoveryRules.DEFAULT_LINK_CAPACITY, true));
        oracle.installFixture(cell(3), PowerTypes.STORAGE,
                new PowerLinkExtension(PowerTypes.STORAGE, PowerDiscoveryRules.DEFAULT_STORAGE_CAPACITY,
                        PowerDiscoveryRules.DEFAULT_LINK_CAPACITY, true));
        oracle.installFixture(cell(4), PowerTypes.CONSUMER,
                new PowerLinkExtension(PowerTypes.CONSUMER, PowerDiscoveryRules.DEFAULT_CONSUMER_DEMAND,
                        PowerDiscoveryRules.DEFAULT_LINK_CAPACITY, true));

        oracle.tickOnce();
        PowerAllocationView expected = oracle.allocation.last(oracle.key).orElseThrow();

        assertEquals(expected.flows().values().iterator().next().generation(),
                built.flows().values().iterator().next().generation(),
                "a block-built reactor core must generate exactly what the fixture-installed one does");
        assertEquals(expected.flows().values().iterator().next().consumption(),
                built.flows().values().iterator().next().consumption());
        assertEquals(expected.conserves(), built.conserves());
    }

    @Test
    @DisplayName("a full trunk survives unload and reload with its declared capacities intact")
    void unloadReloadPreservesAFullTrunk() {
        commit(
                set(cell(0), PowerTypes.REACTOR_CORE_BLOCK),
                set(cell(1), PowerTypes.CONDUIT_BLOCK),
                set(cell(2), PowerTypes.BREAKER_BLOCK),
                set(cell(3), PowerTypes.STORAGE_BLOCK),
                set(cell(4), PowerTypes.CONSUMER_BLOCK));
        drainDiscovery();
        PowerPublishedView before = drainTopology();
        PowerChecksum expected = before.checksum();
        int capacityBefore = extensionAt(cell(0)).declaredCapacity();

        world.suspend(key);
        world.reload(key);
        drainDiscovery();
        PowerPublishedView after = drainTopology();

        assertEquals(expected, after.checksum(), "reload must rebuild the same partition");
        assertTrue(after.ownershipValid());
        assertEquals(capacityBefore, extensionAt(cell(0)).declaredCapacity(),
                "a reactor core's declared capacity must survive a reload unchanged");
        assertFalse(registry.recordsOf(key).isEmpty());
    }

    /** Authors a component directly, the way {@code /voidcraftdev fixture install} does. */
    private void installFixture(
            BlockCell cell, dev.voidcraft.model.component.ComponentTypeId type, PowerLinkExtension extension) {
        registry.register(
                key,
                type,
                new ComponentPlacement(cell, FORWARD),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(extension),
                ComponentCause.FIXTURE,
                world.tick()).orElseThrow();
    }

    private static BlockCell cell(int x) {
        return new BlockCell(x, 9, 0);
    }

    private BlockMutation set(BlockCell cellToSet, BlockTypeId block) {
        return new BlockMutation.SetBlock(cellToSet, block);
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

    private void drainInvalidations() {
        while (discovery.invalidations().poll().isPresent()) {
            // Drained for its side effect: an empty queue before the mutation under test.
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

    private ReactorThermalView tickOnce() {
        drainTopology();
        allocation.solve(world.handleOf(key), world.tick());
        ReactorThermalView view = thermal.step(world.handleOf(key), world.tick()).orElseThrow();
        thermal.commitQueued(world.handleOf(key), world.tick());
        return view;
    }

    private ReactorStatus statusAt(ReactorThermalView view, BlockCell cell) {
        ComponentRecord record = componentAt(cell);
        for (ReactorStatus status : view.reactors().values()) {
            if (status.node().value() == record.key().value()) {
                return status;
            }
        }
        throw new AssertionError("no reactor status for the component at " + cell);
    }

    private ComponentRecord componentAt(BlockCell cell) {
        for (ComponentRecord record : registry.recordsOf(key)) {
            if (record.placement().cell().equals(cell)) {
                return record;
            }
        }
        throw new AssertionError("no component at " + cell);
    }

    private PowerLinkExtension extensionAt(BlockCell cell) {
        return (PowerLinkExtension) componentAt(cell).extension().orElseThrow();
    }
}
