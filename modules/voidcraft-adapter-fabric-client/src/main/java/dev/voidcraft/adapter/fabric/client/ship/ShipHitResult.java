package dev.voidcraft.adapter.fabric.client.ship;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** A ray hit expressed in a ship's block coordinates, retaining the level through vanilla's copy operations. */
public final class ShipHitResult extends BlockHitResult {

    private final ClientBlock block;

    /**
     * @param block the hit ship cell
     * @param location the point in the ship level
     * @param face the face in the ship level
     * @param inside whether the ray started inside
     */
    public ShipHitResult(ClientBlock block, Vec3 location, Direction face, boolean inside) {
        super(location, face, block.pos(), inside);
        this.block = block;
    }

    /** @return the ship level and its cell */
    public ClientBlock block() {
        return block;
    }

    @Override
    public ShipHitResult withDirection(Direction direction) {
        return new ShipHitResult(block, getLocation(), direction, isInside());
    }

    @Override
    public ShipHitResult withPosition(BlockPos position) {
        return new ShipHitResult(new ClientBlock(block.level(), position), getLocation(), getDirection(), isInside());
    }
}
