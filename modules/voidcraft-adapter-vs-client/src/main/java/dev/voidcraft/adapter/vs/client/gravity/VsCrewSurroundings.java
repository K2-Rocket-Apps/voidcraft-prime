package dev.voidcraft.adapter.vs.client.gravity;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.primitives.AABBd;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.core.api.world.ClientShipWorld;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/**
 * What is around somebody a ship's gravity holds and is not part of her: the world's blocks, other ships' blocks, and
 * the entities a body cannot walk through (ADR-0079 Amendment 6). Each comes from the query vanilla's own movement
 * makes, for the box they are about to move through and nothing beyond it.
 */
public final class VsCrewSurroundings {

    /**
     * One upright box in a frame of its own.
     *
     * @param toShip from that frame to the holding ship's
     * @param box the box in that frame
     */
    public record Solid(Matrix4dc toShip, AABB box) {
    }

    private VsCrewSurroundings() {
    }

    /**
     * @param body who is held
     * @param shipId the engine id of the ship holding them
     * @param within the box they may move through this tick, in her frame
     * @return what stands in it, usually nothing
     */
    public static List<Solid> around(Entity body, long shipId, AABB within) {
        Level level = body.level();
        Ship holder = ValkyrienSkies.getShipById(level, shipId);
        if (holder == null) {
            return List.of();
        }
        List<Solid> found = new ArrayList<>();
        Matrix4dc worldToShip = holder.getTransform().getWorldToShip();
        AABB inWorld = seen(holder.getTransform().getShipToWorld(), within);
        add(found, worldToShip, level.getBlockCollisions(body, inWorld));
        add(found, worldToShip, level.getEntityCollisions(body, inWorld));
        ClientShipWorld ships = ValkyrienSkies.api().getClientShipWorld(Minecraft.getInstance());
        if (ships == null) {
            return found;
        }
        String dimension = ValkyrienSkies.api().getDimensionId(level);
        for (ClientShip other : ships.getLoadedShips()) {
            if (other.getId() == shipId || other.getShipAABB() == null
                    || !dimension.equals(other.getChunkClaimDimension())) {
                continue;
            }
            // Read from the blocks and the live transform, not from the ship's world box, which can lag a moving hull.
            AABB inOther = seen(other.getTransform().getWorldToShip(), inWorld);
            var blocks = other.getShipAABB();
            if (inOther.intersects(blocks.minX(), blocks.minY(), blocks.minZ(), blocks.maxX() + 1,
                    blocks.maxY() + 1, blocks.maxZ() + 1)) {
                add(found, new Matrix4d(worldToShip).mul(other.getTransform().getShipToWorld()),
                        level.getBlockCollisions(null, inOther));
            }
        }
        return found;
    }

    private static AABB seen(Matrix4dc to, AABB box) {
        AABBd there = new AABBd(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ).transform(to);
        return new AABB(there.minX, there.minY, there.minZ, there.maxX, there.maxY, there.maxZ);
    }

    private static void add(List<Solid> found, Matrix4dc toShip, Iterable<VoxelShape> shapes) {
        for (VoxelShape shape : shapes) {
            for (AABB box : shape.toAabbs()) {
                found.add(new Solid(toShip, box));
            }
        }
    }
}
