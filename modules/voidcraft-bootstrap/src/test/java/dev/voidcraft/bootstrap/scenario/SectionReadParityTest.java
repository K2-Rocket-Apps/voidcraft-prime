package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Reading a ship a section at a time changes how its blocks are fetched and nothing else (Issue #270,
 * ADR-0069): the same hull, read both ways, authors the same components with the same keys, the same
 * atmosphere mirror, and the same published compartments.
 */
class SectionReadParityTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000fa11");

    /**
     * A hull committed in one plan is discovered by one walk, so even the keys match: section reads
     * change how blocks are fetched, not the order they are reconciled in.
     */
    @Test
    void theEndeavourAuthorsTheSameShipWithTheSameKeysReadEitherWay() {
        Built perCell = build("sandbox", OptionalInt.empty(), SandboxScenario.ENDEAVOUR, false);
        Built bySection = build("sandbox", OptionalInt.empty(), SandboxScenario.ENDEAVOUR, true);
        assertFalse(perCell.components().isEmpty(), "the hull authored components");
        assertEquals(perCell.components(), bySection.components(),
                "every component, its key, type, placement, health and state");
        assertEquals(perCell.mirror(), bySection.mirror(), "the atmosphere mirror, region by region");
        assertEquals(perCell.compartments(), bySection.compartments(), "the published compartments");
    }

    /**
     * A streamed hull arrives as many plans. How those plans' discovery jobs coalesce depends on how
     * fast each walk finishes, and a section walk crosses empty space faster than a cell walk, so the
     * registration order (and with it the key numbering) may differ. What is authored may not.
     */
    @Test
    void aStreamedProbeHullAuthorsTheSameComponentsReadEitherWay() {
        Built perCell = build("scaleprobe", OptionalInt.of(25), ScaleProbeScenario.PROBE, false);
        Built bySection = build("scaleprobe", OptionalInt.of(25), ScaleProbeScenario.PROBE, true);
        assertFalse(perCell.components().isEmpty(), "the hull authored components");
        assertEquals(perCell.components().values().stream().sorted().toList(),
                bySection.components().values().stream().sorted().toList(),
                "every component's type, placement, health and state");
        assertEquals(perCell.mirror(), bySection.mirror(), "the atmosphere mirror, region by region");
        assertEquals(perCell.compartments(), bySection.compartments(), "the published compartments");
    }

    private record Built(Map<Long, String> components, String mirror, List<String> compartments) {
    }

    private static Built build(String scenario, OptionalInt size, String shipName, boolean sectionReads) {
        ScenarioHarness harness = new ScenarioHarness();
        harness.world.sectionReads(sectionReads);
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry()
                .register(new SandboxScenario()).register(new ScaleProbeScenario()), harness.systems, stage);
        harness.step(null);
        ScenarioStartRequest request = new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER), size);
        // The sandbox's own ship is named: its default is the million-block Cosco, a capital test's.
        manager.start(scenario, "sandbox".equals(scenario) ? request.withShip(CommandShips.ENDEAVOUR.id()) : request);
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 12_000,
                () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), (sectionReads ? "section" : "per-cell")
                + " reads: " + run.failure() + "\n" + String.join("\n", stage.announcements()));
        // Let both topologies settle on what discovery and the mirror hold.
        harness.runUntil(manager, 400, () -> false);
        ShipKey ship = run.context().ship(shipName).key();
        Map<Long, String> components = new TreeMap<>();
        for (ComponentRecord record : harness.systems.registry().recordsOf(ship)) {
            components.put(record.key().value(), record.typeId() + " " + record.placement() + " " + record.health()
                    + " " + record.operatingState());
        }
        String mirror = harness.atmosphere.grid(ship).map(SectionReadParityTest::describe).orElse("none");
        List<String> compartments = harness.atmosphere.published(ship)
                .map(view -> view.compartments().values().stream().map(SectionReadParityTest::describe).sorted()
                        .toList())
                .orElse(List.of());
        return new Built(components, mirror, compartments);
    }

    private static String describe(dev.voidcraft.domain.atmosphere.CompartmentGrid grid) {
        return grid.regions().entrySet().stream().map(entry -> {
            StringBuilder cells = new StringBuilder(entry.getKey().toString()).append(':');
            for (int i = 0; i < 512; i++) {
                cells.append(entry.getValue().stateAt(i)).append(',');
            }
            return cells.toString();
        }).sorted().reduce("", (a, b) -> a + "\n" + b);
    }

    private static String describe(CompartmentAggregates aggregates) {
        return aggregates.toString().replaceAll("CompartmentId\\[[^]]*]", "");
    }
}
