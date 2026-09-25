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
import dev.voidcraft.model.block.BlockTypeId;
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

    @Test
    void twentyFiveThousandComponentFreeHullPlacementsKeepDiscoveryBounded() {
        FakeShipWorld world = FakeShipWorld.withOnePlateShip();
        ShipKey ship = new ShipKey(1L);
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        IncrementalComponentDiscovery discovery = discovery(world, registry);
        discovery.scheduleAssembly(world.handleOf(ship), world.tick());
        while (discovery.hasPendingDiscovery()) {
            discovery.processDiscovery(world.tick(), 64);
        }
        int beforeComponents = registry.countOf(ship);
        List<String> palette = List.of("ablative_plate", "slag", "hull_plate",
                "belt_armor", "spall_liner", "structural_rib", "reactive_plate",
                "grate", "catwalk", "wall_panel", "light_strip");
        long start = System.nanoTime();
        for (int index = 0; index < 25_000; index++) {
            BlockCell cell = new BlockCell(index % 50, 10 + index / 2_500,
                    index / 50 % 50);
            world.authorBlockChange(ship, new BlockMutation.SetBlock(cell,
                    new BlockTypeId("voidcraft", palette.get(index % palette.size()))));
        }
        long placementNs = System.nanoTime() - start;
        assertTrue(discovery.invalidations().size() <= discovery.invalidations().capacity());
        assertTrue(discovery.invalidations().maxObserved() <= discovery.invalidations().capacity());
        int examined = 0;
        int mutations = 0;
        int ticks = 0;
        while (discovery.hasPendingDiscovery()) {
            DiscoveryTickResult result = discovery.processDiscovery(world.tick(), 64);
            assertTrue(result.examinedCells() <= 64);
            examined += result.examinedCells();
            mutations += result.componentMutations();
            assertTrue(++ticks <= 1_000, "25k placed cells failed to converge under bounded work");
        }
        assertEquals(0, mutations);
        assertEquals(beforeComponents, registry.countOf(ship));
        for (int i = 0; i < 100; i++) {
            assertEquals(0, discovery.processDiscovery(world.tick(), 64).examinedCells());
        }
        System.out.println("issue-134-hull-placement host=" + System.getProperty("os.name")
                + " cells=25000 placementMs=" + placementNs / 1_000_000
                + " discoveryTicks=" + ticks + " examined=" + examined
                + " queueMax=" + discovery.invalidations().maxObserved()
                + " componentsAdded=" + mutations + " settledSamples=0");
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
