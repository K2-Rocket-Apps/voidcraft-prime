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
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Discovery reading whole sections (Issue #270, ADR-0069): a sparse hull costs work in proportion to
 * what it holds rather than to its bounding box, authors exactly what a cell-at-a-time walk authors,
 * keeps to its budget, and does nothing while idle.
 */
class SectionReadDiscoveryTest {

    private static final int BUDGET = 4_096;

    @Test
    void aSparseHullCostsWhatItHoldsNotItsBoundingBoxAndAuthorsTheSameComponents() {
        Walk perCell = walk(false);
        Walk bySection = walk(true);
        assertEquals(perCell.components(), bySection.components(), "the same components, in the same order");
        assertTrue(perCell.examined() > 1_000_000, "a cell walk reads the whole box: " + perCell.examined());
        assertTrue(bySection.examined() * 50 < perCell.examined(),
                "a section walk skips empty space: " + bySection.examined() + " units vs " + perCell.examined());
        System.out.println("issue-270 sparse-hull perCellExamined=" + perCell.examined() + " perCellTicks="
                + perCell.ticks() + " sectionUnits=" + bySection.examined() + " sectionTicks=" + bySection.ticks());
    }

    @Test
    void aSectionWalkKeepsToItsBudgetAndIdleDoesNoWork() {
        FakeShipWorld world = sparseHull(true);
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        IncrementalComponentDiscovery discovery = discovery(world, registry);
        discovery.scheduleAssembly(world.handleOf(SHIP), world.tick());
        while (discovery.hasPendingDiscovery()) {
            DiscoveryTickResult result = discovery.processDiscovery(world.tick(), 256);
            assertTrue(result.examinedCells() <= 256 + 16, "one run past the budget at most: " + result);
        }
        for (int i = 0; i < 1_000; i++) {
            assertEquals(0, discovery.processDiscovery(world.tick(), 256).examinedCells());
        }
    }

    private static final ShipKey SHIP = new ShipKey(1L);

    private record Walk(List<String> components, long examined, int ticks) {
    }

    private static Walk walk(boolean sectionReads) {
        FakeShipWorld world = sparseHull(sectionReads);
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        IncrementalComponentDiscovery discovery = discovery(world, registry);
        discovery.scheduleAssembly(world.handleOf(SHIP), world.tick());
        long examined = 0;
        int ticks = 0;
        while (discovery.hasPendingDiscovery()) {
            examined += discovery.processDiscovery(world.tick(), BUDGET).examinedCells();
            assertTrue(++ticks < 100_000, "discovery never converged");
        }
        List<String> components = registry.recordsOf(SHIP).stream()
                .map(record -> record.key().value() + ":" + record.placement().cell())
                .toList();
        return new Walk(components, examined, ticks);
    }

    /** A plate ship with stone markers scattered across a box about 300 x 60 x 300. */
    private static FakeShipWorld sparseHull(boolean sectionReads) {
        FakeShipWorld world = FakeShipWorld.withOnePlateShip();
        world.sectionReads(sectionReads);
        BlockTypeId plate = new BlockTypeId("voidcraft", "hull_plate");
        for (int x = 0; x <= 300; x += 37) {
            for (int z = 0; z <= 300; z += 41) {
                world.authorBlockChange(SHIP, new BlockMutation.SetBlock(new BlockCell(x, 8 + (x + z) % 60, z),
                        FakeShipWorld.STONE));
                world.authorBlockChange(SHIP, new BlockMutation.SetBlock(new BlockCell(x + 1, 8, z), plate));
            }
        }
        return world;
    }

    private static IncrementalComponentDiscovery discovery(FakeShipWorld world, ComponentRegistry registry) {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        catalog.register(FakeShipWorld.STONE, ProbeTypes.MARKER, Set.of(InvalidationTopic.COMPONENT_INDEX),
                sample -> Optional.of(new DiscoveredComponent(ProbeTypes.MARKER,
                        new ComponentPlacement(sample.cell(), new ModelVector(0, 1, 0)), new ComponentHealth(10, 10),
                        ComponentOperatingState.OPERATIONAL, Optional.empty())));
        return new IncrementalComponentDiscovery(registry, catalog, world.blocks(), world.lifecycle());
    }
}
