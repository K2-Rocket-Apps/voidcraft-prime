package dev.voidcraft.adapter.fabric.aboard;

import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Read movement boxes using the ship's current state, its own neighbours and the caller's collision context. */
public final class ShipCellShapes {
    private ShipCellShapes() {
    }

    public static List<BlockCollisionBox> read(BlockGetter ship, BlockCell cell, CollisionContext context) {
        if (ship.getMinBuildHeight() != ShipBand.MIN_Y || ship.getHeight() != ShipBand.HEIGHT
                || !ShipBand.contains(cell.x(), cell.y(), cell.z())) {
            throw new IllegalArgumentException("Expected a cell inside a private ship level");
        }
        var pos = new BlockPos(cell.x(), cell.y(), cell.z());
        var shape = ship.getBlockState(pos).getCollisionShape(ship, pos, context);
        if (shape.isEmpty()) {
            return List.of();
        }
        var boxes = new ArrayList<BlockCollisionBox>();
        shape.forAllBoxes((x0, y0, z0, x1, y1, z1) -> boxes.add(new BlockCollisionBox(x0, y0, z0, x1, y1, z1)));
        return List.copyOf(boxes);
    }
}
