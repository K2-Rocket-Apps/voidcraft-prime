package dev.voidcraft.adapter.fabric.client.audio;

import dev.voidcraft.adapter.fabric.client.ship.ClientBlock;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.joml.Vector3d;

/**
 * Where in the world a sound that happened at a block, or at a point in a ship's own frame, is heard from.
 *
 * <p>A block on a ship is stored in the ship's shipyard cells, far from where the ship is drawn; a sound played at
 * those coordinates is out of everyone's earshot. This is the one conversion every such sound goes through: the
 * ship's render transform, as its visuals use.
 */
public final class ShipPoints {

    private ShipPoints() {
    }

    /**
     * The world position of a block's centre, whether it stands in the world or on a ship.
     *
     * @param level the client level
     * @param pos the block as the level stores it
     * @return the centre in world space; empty when the block's ship is known but has no render transform. A block
     *     whose ship this client does not hold at all is not known to be on a ship, and comes back as its stored
     *     position, which is far out of anyone's earshot
     */
    public static Optional<Vector3d> ofBlock(Level level, BlockPos pos) {
        ClientBlock block = new ClientBlock(level, pos);
        Optional<Long> ship = block.owner();
        if (level instanceof ClientBlock.Aboard && (ship.isEmpty() || !block.current(block.host()))) {
            return Optional.empty();
        }
        Vector3d centre = new Vector3d(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        return ship.isEmpty() ? Optional.of(centre) : ofShip(block.host(), ship.get(), centre.x, centre.y, centre.z);
    }

    /**
     * The world position of a point in a ship's frame.
     *
     * @param level the client level
     * @param shipId the ship
     * @param x ship-local x
     * @param y ship-local y
     * @param z ship-local z
     * @return the point in world space, or empty when this client is not drawing the ship
     */
    public static Optional<Vector3d> ofShip(Level level, long shipId, double x, double y, double z) {
        return ClientShips.engine().renderShipToWorld(level, shipId)
                .map(transform -> transform.transformPosition(new Vector3d(x, y, z)));
    }
}
