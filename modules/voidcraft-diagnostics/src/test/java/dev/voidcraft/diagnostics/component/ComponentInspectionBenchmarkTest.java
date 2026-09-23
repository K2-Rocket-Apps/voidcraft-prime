package dev.voidcraft.diagnostics.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentProvenance;
import dev.voidcraft.domain.component.ComponentTopologyView;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.telemetry.CausalConsumer;
import dev.voidcraft.model.telemetry.CausalEntry;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.telemetry.CausalOutcome;
import dev.voidcraft.model.telemetry.CausalSeverity;
import dev.voidcraft.model.topology.InvalidationSource;
import dev.voidcraft.model.topology.InvalidationTopic;
import dev.voidcraft.model.topology.TopologyInvalidation;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Bounded inspection overhead at ADR-0003 patrol, capital, and mega component counts. */
class ComponentInspectionBenchmarkTest {

    private static final long CEILING_NS = TimeUnit.SECONDS.toNanos(2);

    @Test
    void boundedInspectionDoesNotCopyTheWholeRegistryAtAnyDeclaredShipClass() {
        benchmark(150);
        benchmark(1_500);
        benchmark(6_000);
    }

    private static void benchmark(int components) {
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        ShipKey ship = new ShipKey(1L);
        for (int i = 0; i < components; i++) {
            registry.register(
                    ship,
                    ProbeTypes.MARKER,
                    new ComponentPlacement(new BlockCell(i, 0, 0), new ModelVector(1, 0, 0)),
                    new ComponentHealth(10, 10),
                    ComponentOperatingState.OPERATIONAL,
                    Optional.empty(),
                    ComponentCause.FIXTURE,
                    new TickStamp(0L)).orElseThrow();
        }
        ComponentInspector inspector = new ComponentInspector(
                registry, measuredTopology(ship), 64, 16, 16);
        for (int i = 0; i < 100; i++) {
            inspector.inspectShip(ship);
        }
        long start = System.nanoTime();
        ComponentInspector.ShipInspection result = null;
        for (int i = 0; i < 1_000; i++) {
            result = inspector.inspectShip(ship);
        }
        long elapsed = System.nanoTime() - start;

        assertEquals(components, result.liveCount());
        assertEquals(64, result.inspections().size());
        assertEquals(components > 64, result.truncated());
        assertTrue(elapsed < CEILING_NS, components + "-component inspection 1k took " + elapsed + " ns");
        System.out.println("issue-10 inspection components=" + components + " calls=1000 elapsedNs=" + elapsed);
    }

    private static ComponentTopologyView measuredTopology(ShipKey ship) {
        TopologyInvalidation invalidation = new TopologyInvalidation(
                ship,
                Optional.empty(),
                Optional.empty(),
                true,
                InvalidationSource.COALESCED,
                1L,
                Set.of(InvalidationTopic.COMPONENT_INDEX),
                new TickStamp(1L),
                OptionalLong.of(1L),
                4L);
        return new ComponentTopologyView() {
            @Override
            public Optional<ComponentProvenance> provenanceOf(ComponentKey component) {
                return Optional.empty();
            }

            @Override
            public Set<InvalidationTopic> dependenciesOf(ComponentKey component) {
                return Set.of(
                        InvalidationTopic.COMPONENT_INDEX,
                        InvalidationTopic.POWER_TOPOLOGY,
                        InvalidationTopic.ATMOSPHERE_TOPOLOGY);
            }

            @Override
            public List<TopologyInvalidation> queuedInvalidations(ShipKey ignored, int limit) {
                return List.of(invalidation);
            }

            @Override
            public List<TopologyInvalidation> queuedInvalidationsFor(
                    ShipKey ignored,
                    dev.voidcraft.model.component.ComponentKey ignoredComponent,
                    BlockCell ignoredCell,
                    int limit) {
                return List.of(invalidation);
            }

            @Override
            public List<CausalEntry> explain(ComponentKey component, int limit) {
                return List.of(new CausalEntry(
                        ship,
                        new TickStamp(1L),
                        1L,
                        OptionalLong.empty(),
                        CausalKind.INVALIDATION_QUEUED,
                        "benchmark",
                        InvalidationTopic.COMPONENT_INDEX,
                        Optional.empty(),
                        Optional.of(component),
                        0L,
                        1L,
                        new CausalOutcome.Invalidation(
                                InvalidationSource.COALESCED,
                                Set.of(InvalidationTopic.COMPONENT_INDEX),
                                4L),
                        Set.of(CausalConsumer.DIAGNOSTIC),
                        CausalSeverity.INFO));
            }

            @Override
            public boolean ownershipInvalidated(ShipKey ignored) {
                return false;
            }

            @Override
            public long refusedSamples(ShipKey ignored) {
                return 7L;
            }
        };
    }
}
