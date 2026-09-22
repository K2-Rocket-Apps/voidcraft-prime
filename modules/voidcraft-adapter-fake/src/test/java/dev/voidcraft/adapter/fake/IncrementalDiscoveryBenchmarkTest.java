package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.component.DiscoveryTickResult;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Non-reference-VM sanity benchmarks for idle and pathological edit-burst work. */
class IncrementalDiscoveryBenchmarkTest {

    private static final long CEILING_NS = TimeUnit.SECONDS.toNanos(5);

    @Test
    void idleCallsPerformNoSamplesAndBurstWorkStaysBoundedThenConverges() {
        FakeShipWorld world = FakeShipWorld.withOnePlateShip();
        ShipKey ship = new ShipKey(1L);
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        IncrementalComponentDiscovery discovery = discovery(world, registry);
        discovery.scheduleAssembly(world.handleOf(ship), world.tick());
        while (discovery.hasPendingDiscovery()) {
            discovery.processDiscovery(world.tick(), 32);
        }
        ComponentRecord stable = registry.inRegion(ship, BlockRegion.of(new BlockCell(0, 8, 0)))
                .orElseThrow()
                .get(0);

        long idleStart = System.nanoTime();
        int idleSamples = 0;
        for (int i = 0; i < 100_000; i++) {
            idleSamples += discovery.processDiscovery(world.tick(), 32).examinedCells();
        }
        long idleNs = System.nanoTime() - idleStart;
        assertEquals(0, idleSamples);

        long burstStart = System.nanoTime();
        for (int i = 0; i < 2_000; i++) {
            BlockMutation mutation = i % 2 == 0
                    ? new BlockMutation.RemoveBlock(stable.placement().cell())
                    : new BlockMutation.SetBlock(stable.placement().cell(), FakeShipWorld.STONE);
            world.blocks().commit(new BlockMutationPlan(
                    world.handleOf(ship), new PlanId(i + 1L), List.of(mutation))).orElseThrow();
        }
        DiscoveryTickResult converged = discovery.processDiscovery(world.tick(), 1);
        long burstNs = System.nanoTime() - burstStart;

        assertEquals(1, converged.examinedCells());
        assertEquals(0, converged.componentMutations());
        assertEquals(stable.key(), registry.inRegion(ship, BlockRegion.of(stable.placement().cell()))
                .orElseThrow()
                .get(0)
                .key());
        assertTrue(discovery.invalidations().size() <= discovery.invalidations().capacity());
        assertTrue(idleNs < CEILING_NS, "100k idle calls took " + idleNs + " ns");
        assertTrue(burstNs < CEILING_NS, "2k edit burst took " + burstNs + " ns");
        System.out.println("issue-10 idleCalls=100000 idleNs=" + idleNs
                + " editEvents=2000 burstNs=" + burstNs
                + " queueMax=" + discovery.invalidations().maxObserved());
    }

    private static IncrementalComponentDiscovery discovery(
            FakeShipWorld world, ComponentRegistry registry) {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        catalog.register(
                FakeShipWorld.STONE,
                ProbeTypes.MARKER,
                Set.of(InvalidationTopic.COMPONENT_INDEX),
                sample -> Optional.of(new DiscoveredComponent(
                        ProbeTypes.MARKER,
                        new ComponentPlacement(sample.cell(), new ModelVector(0, 1, 0)),
                        new ComponentHealth(10, 10),
                        ComponentOperatingState.OPERATIONAL,
                        Optional.empty())));
        return new IncrementalComponentDiscovery(registry, catalog, world.blocks(), world.lifecycle());
    }
}
