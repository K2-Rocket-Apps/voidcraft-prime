package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.PlacedBlock;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class PlacedBlockTest {

    private static final DimensionKey WORLD = FakeShipWorld.OVERWORLD;
    private static final BlockCell CELL = new BlockCell(8, 8, 8);
    private final FakeShipWorld world = new FakeShipWorld();

    private ShipHandle ship(double x) {
        return world.handleOf(world.addPlateShip(WORLD, new WorldPoint(x, 50, 0), 1));
    }

    @Test
    void identicalCellsInDifferentLevelsHaveDifferentOwners() {
        ShipHandle a = ship(10);
        ShipHandle b = ship(200);
        assertEquals(Optional.of(new ShipBlockSite(b, CELL)),
                world.locator().shipOwningPlacedBlock(new PlacedBlock(WORLD, Optional.of(b), CELL)));
        assertEquals(Optional.of(new ShipBlockSite(a, CELL)),
                world.locator().shipOwningPlacedBlock(new PlacedBlock(WORLD, Optional.of(a), CELL)));
    }

    @Test
    void aQueuedClickCannotBindToAnotherHullOrAnotherIncarnation() {
        ship(10);
        ShipHandle owner = ship(200);
        PlacedBlock click = new PlacedBlock(WORLD, Optional.of(owner), CELL);
        world.suspend(owner.ship());
        assertTrue(world.locator().shipOwningPlacedBlock(click).isEmpty());
        world.reload(owner.ship());
        assertTrue(world.locator().shipOwningPlacedBlock(click).isEmpty());
    }

    @Test
    void aWrongWorldOrAnUnclaimedCellIsRefusedDespiteHavingAHandle() {
        Optional<ShipHandle> handle = Optional.of(ship(10));
        assertTrue(world.locator().shipOwningPlacedBlock(new PlacedBlock(
                new DimensionKey("minecraft", "the_end"), handle, CELL)).isEmpty());
        assertTrue(world.locator().shipOwningPlacedBlock(
                new PlacedBlock(WORLD, handle, new BlockCell(100, 8, 8))).isEmpty());
    }

    @Test
    void anOrdinaryLevelStillResolvesItsUniqueShipyardClaim() {
        ShipHandle owner = ship(10);
        assertEquals(Optional.of(new ShipBlockSite(owner, CELL)),
                world.locator().shipOwningPlacedBlock(PlacedBlock.host(WORLD, CELL)));
    }
}
