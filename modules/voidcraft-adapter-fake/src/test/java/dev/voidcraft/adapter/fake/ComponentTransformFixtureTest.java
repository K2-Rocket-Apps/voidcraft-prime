package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.fixture.ProbeExtension;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ComponentTransformFixtureTest {

    @Test
    @DisplayName("a ship transform change moves the component in the world and leaves ship-local placement alone")
    void transformChangeDoesNotRewritePlacement() {
        FakeShipWorld world = new FakeShipWorld();
        ShipKey ship = world.addPlateShip(FakeShipWorld.OVERWORLD, new WorldPoint(1000, 70, 2000), 1.0);
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        ComponentPlacement placement =
                new ComponentPlacement(new BlockCell(4, 8, 4), new ModelVector(1, 0, 0));
        ComponentRecord record = registry.register(
                ship,
                ProbeTypes.PROBE,
                placement,
                new ComponentHealth(10, 10),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new ProbeExtension(1)),
                ComponentCause.FIXTURE,
                world.tick()).orElseThrow();

        ShipFrame before = world.frameOf(ship);
        WorldPoint worldBefore = record.placement().toWorld(before);
        world.reposition(ship, new WorldPoint(1500, 80, 2500), Rotation.IDENTITY);
        ShipFrame after = world.frameOf(ship);
        WorldPoint worldAfter = record.placement().toWorld(after);

        assertEquals(placement, registry.get(record.key()).orElseThrow().placement());
        assertNotEquals(worldBefore, worldAfter);
        assertEquals(after.toWorld(placement.modelCentre()), worldAfter);
        assertEquals(after.toWorld(placement.forward()), record.placement().forwardInWorld(after));
    }
}
