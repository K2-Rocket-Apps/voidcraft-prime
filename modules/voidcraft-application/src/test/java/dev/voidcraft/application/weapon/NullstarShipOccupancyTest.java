package dev.voidcraft.application.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The terrain wave's view of ships: a solid block of hers, sampled through her own frame, never her claim. */
class NullstarShipOccupancyTest {

    @Test
    @DisplayName("a world cell holding one of her blocks is hers; her hatch, the space beside her and another"
            + " dimension are not")
    void occupancyIsHerBlocksThroughHerFrame() {
        // The fake's plate: 16x16 stone at y = 8 with a hatch at (8, 8, 8), turned a quarter about y.
        FakeShipWorld world = FakeShipWorld.withOnePlateShip();
        ShipKey ship = world.directory().activeShips().iterator().next().ship();
        NullstarShipOccupancy occupancy = new NullstarShipOccupancy(
                world.directory(), world.state(), world.blocks(), () -> world.tick().tick());

        assertEquals(Optional.of(ship), occupancy.occupying(FakeShipWorld.OVERWORLD, worldCell(world, ship, 2, 8, 3)));
        assertEquals(Optional.of(ship), occupancy.occupying(FakeShipWorld.OVERWORLD,
                worldCell(world, ship, 15, 8, 0)));
        assertEquals(Optional.empty(), occupancy.occupying(FakeShipWorld.OVERWORLD,
                worldCell(world, ship, 8, 8, 8)), "the hatch is inside her box and holds nothing");
        assertEquals(Optional.empty(), occupancy.occupying(FakeShipWorld.OVERWORLD,
                worldCell(world, ship, 2, 9, 3)), "the cell above her deck");
        assertEquals(Optional.empty(), occupancy.occupying(FakeShipWorld.DEEP_SPACE,
                worldCell(world, ship, 2, 8, 3)), "the same coordinates in another dimension");

        world.authorBlockChange(ship, new BlockMutation.SetBlock(new BlockCell(8, 8, 8),
                new BlockTypeId("minecraft", "water")));
        assertEquals(Optional.empty(), occupancy.occupying(FakeShipWorld.OVERWORLD,
                worldCell(world, ship, 8, 8, 8)), "water in the hatch is no block of hers");
    }

    @Test
    @DisplayName("her box is read again on the next tick, so a ship that moved is found where she now is")
    void aMovedShipIsFoundWhereSheIsNow() {
        FakeShipWorld world = FakeShipWorld.withOnePlateShip();
        ShipKey ship = world.directory().activeShips().iterator().next().ship();
        NullstarShipOccupancy occupancy = new NullstarShipOccupancy(
                world.directory(), world.state(), world.blocks(), () -> world.tick().tick());
        BlockCell before = worldCell(world, ship, 2, 8, 3);
        assertEquals(Optional.of(ship), occupancy.occupying(FakeShipWorld.OVERWORLD, before));

        world.reposition(ship, new WorldPoint(1000, 170, 2000), world.frameOf(ship).rotation());
        world.advanceTick();

        assertEquals(Optional.empty(), occupancy.occupying(FakeShipWorld.OVERWORLD, before));
        assertEquals(Optional.of(ship), occupancy.occupying(FakeShipWorld.OVERWORLD, worldCell(world, ship, 2, 8, 3)));
    }

    private static BlockCell worldCell(FakeShipWorld world, ShipKey ship, int x, int y, int z) {
        WorldPoint at = world.frameOf(ship).toWorld(new ModelPoint(x + 0.5, y + 0.5, z + 0.5));
        return new BlockCell((int) Math.floor(at.x()), (int) Math.floor(at.y()), (int) Math.floor(at.z()));
    }
}
