package dev.voidcraft.bootstrap.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.diagnostics.component.ComponentInspector;
import dev.voidcraft.diagnostics.component.PermissionedComponentInspector;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentOrigin;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.topology.InvalidationTopic;
import dev.voidcraft.persistence.component.ComponentCodec;
import dev.voidcraft.persistence.component.ComponentPersister;
import dev.voidcraft.persistence.component.FileComponentStore;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class IncrementalDiscoveryRestartTest {

    @Test
    void restartRehydratesStableKeysThenRebuildsProvenanceFromPhysicalBlocks(@TempDir Path directory) {
        FakeShipWorld firstWorld = new FakeShipWorld();
        ShipKey firstShip = firstWorld.addPlateShip(
                FakeShipWorld.OVERWORLD, new WorldPoint(1000, 70, 2000), 1.0);
        ComponentRegistry firstRegistry = new ComponentRegistry(ProbeTypes.catalog());
        IncrementalComponentDiscovery firstDiscovery = discovery(firstWorld, firstRegistry);
        assertTrue(firstDiscovery.scheduleAssembly(firstWorld.handleOf(firstShip), firstWorld.tick()));
        drain(firstDiscovery, firstWorld);
        ComponentRecord original = at(firstRegistry, firstShip, new BlockCell(4, 8, 4));
        original = firstRegistry.update(
                original.key(),
                firstShip,
                original.revision(),
                new ComponentHealth(6, 10),
                ComponentOperatingState.DEGRADED,
                original.extension(),
                ComponentCause.DAMAGE,
                firstWorld.tick()).orElseThrow();

        ComponentPersister persister =
                new ComponentPersister(new FileComponentStore(directory, new ComponentCodec(ProbeTypes.catalog())));
        persister.saveDirty(firstRegistry);

        FakeShipWorld restartedWorld = new FakeShipWorld();
        ShipKey restartedShip = restartedWorld.addPlateShip(
                FakeShipWorld.OVERWORLD, new WorldPoint(1000, 70, 2000), 1.0);
        assertEquals(firstShip, restartedShip);
        ComponentRegistry restartedRegistry = new ComponentRegistry(ProbeTypes.catalog());
        persister.loadAll(restartedRegistry);
        IncrementalComponentDiscovery restartedDiscovery = discovery(restartedWorld, restartedRegistry);
        assertTrue(restartedDiscovery.scheduleAssembly(
                restartedWorld.handleOf(restartedShip), restartedWorld.tick()));
        drain(restartedDiscovery, restartedWorld);

        ComponentRecord restored = at(restartedRegistry, restartedShip, original.placement().cell());
        assertEquals(original.key(), restored.key());
        assertEquals(original.revision(), restored.revision());
        assertEquals(ComponentCause.DAMAGE, restored.lastCause());
        assertEquals(ComponentOrigin.PHYSICAL, restored.origin());
        assertTrue(restartedDiscovery.provenanceOf(restored.key()).isPresent());
        assertEquals(255, restartedRegistry.recordsOf(restartedShip).size());

        PermissionedComponentInspector inspector = new PermissionedComponentInspector(
                new ComponentInspector(restartedRegistry, restartedDiscovery, 64, 16, 16),
                "developer"::equals,
                4,
                4);
        ComponentInspector.ComponentInspection inspection = inspector
                .inspect("developer", restored.key(), restartedWorld.tick())
                .value()
                .orElseThrow();
        assertTrue(inspection.provenance().isPresent());
        assertTrue(inspection.dependencies().contains(InvalidationTopic.COMPONENT_INDEX));
        assertTrue(inspection.queuedInvalidations().stream()
                .anyMatch(invalidation -> invalidation.topics().contains(InvalidationTopic.COMPONENT_DISCOVERY)));
        assertTrue(!inspection.causalChain().isEmpty());
    }

    @Test
    void restartRemovesPersistedPhysicalRecordsOutsideAShrunkenExtent(@TempDir Path directory) {
        FakeShipWorld firstWorld = FakeShipWorld.withOnePlateShip();
        ShipKey ship = new ShipKey(1L);
        ComponentRegistry firstRegistry = new ComponentRegistry(ProbeTypes.catalog());
        IncrementalComponentDiscovery firstDiscovery = discovery(firstWorld, firstRegistry);
        assertTrue(firstDiscovery.scheduleAssembly(firstWorld.handleOf(ship), firstWorld.tick()));
        drain(firstDiscovery, firstWorld);

        ComponentPersister persister =
                new ComponentPersister(new FileComponentStore(directory, new ComponentCodec(ProbeTypes.catalog())));
        persister.saveDirty(firstRegistry);

        FakeShipWorld restartedWorld = FakeShipWorld.withOnePlateShip();
        for (int z = 0; z < 16; z++) {
            restartedWorld.authorBlockChange(ship, new dev.voidcraft.model.block.BlockMutation.RemoveBlock(
                    new BlockCell(15, 8, z)));
        }
        ComponentRegistry restartedRegistry = new ComponentRegistry(ProbeTypes.catalog());
        persister.loadAll(restartedRegistry);
        IncrementalComponentDiscovery restartedDiscovery = discovery(restartedWorld, restartedRegistry);
        assertTrue(restartedDiscovery.scheduleAssembly(
                restartedWorld.handleOf(ship), restartedWorld.tick()));
        drain(restartedDiscovery, restartedWorld);

        assertEquals(239, restartedRegistry.countOf(ship));
        assertTrue(restartedRegistry.recordsOf(ship).stream()
                .noneMatch(record -> record.placement().cell().x() == 15));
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

    private static void drain(IncrementalComponentDiscovery discovery, FakeShipWorld world) {
        int guard = 0;
        while (discovery.hasPendingDiscovery()) {
            discovery.processDiscovery(world.tick(), 23);
            assertTrue(++guard < 40);
        }
    }

    private static ComponentRecord at(ComponentRegistry registry, ShipKey ship, BlockCell cell) {
        return registry.inRegion(ship, BlockRegion.of(cell)).orElseThrow().stream()
                .findFirst()
                .orElseThrow();
    }
}
