package dev.voidcraft.bootstrap.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.fixture.ProbeExtension;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.persistence.component.ComponentCodec;
import dev.voidcraft.persistence.component.ComponentPersister;
import dev.voidcraft.persistence.component.FileComponentStore;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Fake Ship API integration for Issue #9: components survive unload/reload of a fake ship using
 * the same {@link ShipKey} the identity layer would restore after a restart.
 */
class ComponentFakeShipIntegrationTest {

    @Test
    @DisplayName("components keep their ids across fake-ship suspend, persist, and reload")
    void componentsSurviveUnloadAndReload(@TempDir Path directory) {
        FakeShipWorld world = new FakeShipWorld();
        ShipKey ship = world.addPlateShip(FakeShipWorld.OVERWORLD, new WorldPoint(1000, 70, 2000), 1.0);
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        ComponentRecord original = registry.register(
                ship,
                ProbeTypes.PROBE,
                new ComponentPlacement(new BlockCell(4, 8, 4), new ModelVector(1, 0, 0)),
                new ComponentHealth(10, 10),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new ProbeExtension(99)),
                ComponentCause.FIXTURE,
                world.tick()).orElseThrow();
        ComponentKey stable = original.key();

        ComponentPersister persister =
                new ComponentPersister(new FileComponentStore(directory, new ComponentCodec(ProbeTypes.catalog())));
        persister.saveDirty(registry);
        registry.dropLiveState(ship);
        world.suspend(ship);
        assertTrue(registry.get(stable).fault().isPresent());

        world.reload(ship);
        ComponentRegistry rehydrated = new ComponentRegistry(ProbeTypes.catalog());
        persister.loadAll(rehydrated);
        ComponentRecord restored = rehydrated.get(stable, ship).orElseThrow();
        assertEquals(stable, restored.key());
        assertEquals(ship, restored.ship());
        assertEquals(original.extension(), restored.extension());
        assertEquals(original.placement(), restored.placement());
        assertEquals(world.handleOf(ship).ship(), restored.ship());
    }
}
