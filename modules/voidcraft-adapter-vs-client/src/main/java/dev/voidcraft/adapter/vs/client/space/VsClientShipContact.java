package dev.voidcraft.adapter.vs.client.space;

import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.primitives.AABBd;
import org.joml.primitives.AABBic;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.core.api.world.ClientShipWorld;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/**
 * What a box in the world touches of the ships' blocks, for ADR-0107's weightless contact probe and for the crew a
 * ship's gravity holds.
 *
 * <p>Ship blocks live in the shipyard, not where the hull is drawn, so the world's own collision
 * query cannot see them. This takes the box into each candidate ship's frame — the axis-aligned
 * bound of the transformed corners, which is conservative for a rotated hull by at most the box's
 * own diagonal — and asks the level about the shipyard cells there. A transform is the only
 * Valkyrien Skies type touched, and none crosses this class's public signature.
 */
public final class VsClientShipContact {

    private VsClientShipContact() {
    }

    /** One touched ship: its id and its velocity at the touch point, in metres per tick. */
    public record Touch(long shipId, double velocityX, double velocityY, double velocityZ) {
    }

    /**
     * @param level the client level
     * @param box a world-space box, already inflated by the contact margin
     * @return the first ship whose blocks the box touches, with that ship's velocity there
     */
    public static Optional<Touch> touching(Level level, AABB box) {
        if (level == null) {
            return Optional.empty();
        }
        AABBd query = new AABBd(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
        for (Ship ship : ValkyrienSkies.getShipsIntersecting(level, query)) {
            AABB inShipyard = toShip(ship.getTransform().getWorldToShip(), box);
            if (!level.noCollision(inShipyard)) {
                Vector3d centre = new Vector3d((box.minX + box.maxX) / 2, (box.minY + box.maxY) / 2,
                        (box.minZ + box.maxZ) / 2);
                Vector3d inShip = ship.getTransform().getWorldToShip().transformPosition(new Vector3d(centre));
                Vector3d before = ship.getPrevTickTransform().getShipToWorld().transformPosition(inShip);
                Vector3d perTick = centre.sub(before);
                return Optional.of(new Touch(ship.getId(), perTick.x, perTick.y, perTick.z));
            }
        }
        return Optional.empty();
    }

    /**
     * Every solid box of the other loaded ships' blocks that a world box may meet, for somebody a ship's gravity holds
     * (ADR-0079 Amendment 8).
     *
     * @param level the client level
     * @param except the engine id of the ship to leave out
     * @param box a world-space box
     * @param found told of each solid: its ship's tick transform, and the box in her frame
     */
    public static void solidsOfOthers(Level level, long except, AABB box, BiConsumer<Matrix4dc, AABB> found) {
        ClientShipWorld ships = ValkyrienSkies.api().getClientShipWorld(Minecraft.getInstance());
        if (ships != null) {
            solidsOfOthers(ships.getLoadedShips(), ValkyrienSkies.api().getDimensionId(level), except, box,
                    inShipyard -> level.getBlockCollisions(null, inShipyard), found);
        }
    }

    static void solidsOfOthers(Iterable<? extends Ship> ships, String dimension, long except, AABB box,
            Function<AABB, Iterable<VoxelShape>> collisions, BiConsumer<Matrix4dc, AABB> found) {
        for (Ship ship : ships) {
            AABBic blocks = ship.getShipAABB();
            if (ship.getId() == except || blocks == null || !dimension.equals(ship.getChunkClaimDimension())) {
                continue;
            }
            // Read from the blocks and the live transform, not from the ship's world box, which can lag a moving hull.
            AABB inShipyard = toShip(ship.getTransform().getWorldToShip(), box);
            if (!inShipyard.intersects(blocks.minX(), blocks.minY(), blocks.minZ(), blocks.maxX() + 1,
                    blocks.maxY() + 1, blocks.maxZ() + 1)) {
                continue;
            }
            for (VoxelShape shape : collisions.apply(inShipyard)) {
                shape.toAabbs().forEach(solid -> found.accept(ship.getTransform().getShipToWorld(), solid));
            }
        }
    }

    private static AABB toShip(Matrix4dc worldToShip, AABB box) {
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        Vector3d corner = new Vector3d();
        for (int i = 0; i < 8; i++) {
            worldToShip.transformPosition(corner.set((i & 1) == 0 ? box.minX : box.maxX,
                    (i & 2) == 0 ? box.minY : box.maxY, (i & 4) == 0 ? box.minZ : box.maxZ));
            minX = Math.min(minX, corner.x);
            minY = Math.min(minY, corner.y);
            minZ = Math.min(minZ, corner.z);
            maxX = Math.max(maxX, corner.x);
            maxY = Math.max(maxY, corner.y);
            maxZ = Math.max(maxZ, corner.z);
        }
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }
}
