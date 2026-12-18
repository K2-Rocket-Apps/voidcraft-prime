package dev.voidcraft.adapter.vs.client.camera;

import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import org.joml.Matrix4d;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.core.api.world.ClientShipWorld;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/** #518: camera-only collision against loaded world blocks and ships at their current render transforms. */
public final class VsChaseCameraCollision {

    private VsChaseCameraCollision() {
    }

    /**
     * @return the first obstruction on the exterior anchor-to-eye segment; zero also refuses initial overlap
     */
    public static double clearFraction(Level level, Vec3 anchor, Vec3 eye, double radius) {
        return clearFraction(level, anchor, eye, radius, new CameraCollisionGeometry.Budget());
    }

    /** Use a single bounded query budget across alternative views in the same frame. */
    public static double clearFraction(Level level, Vec3 anchor, Vec3 eye, double radius,
            CameraCollisionGeometry.Budget budget) {
        if (budget.exhausted()) return 0;
        double fraction = CameraCollisionGeometry.sweep(anchor, eye, radius, new Matrix4d(), null,
                pos -> level.hasChunkAt(pos) ? level.getBlockState(pos).getVisualShape(
                        level, pos, CollisionContext.empty()) : Shapes.empty(), budget);
        ClientShipWorld ships = ValkyrienSkies.api().getClientShipWorld(Minecraft.getInstance());
        if (ships == null) {
            return fraction;
        }
        // The public spatial index uses tick bounds. It can exclude a moving hull's interpolated render position.
        // Enumerate only loaded ships, then reject each in double-precision model space before reading any blocks.
        for (ClientShip ship : ships.getLoadedShips()) {
            var box = ship.getShipAABB();
            if (box == null || !ship.getChunkClaimDimension().equals(ValkyrienSkies.api().getDimensionId(level))) {
                continue;
            }
            double hit = CameraCollisionGeometry.sweep(anchor, eye, radius,
                    ship.getRenderTransform().getShipToWorld(),
                    new AABB(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ()),
                    pos -> level.hasChunkAt(pos) ? level.getBlockState(pos).getVisualShape(
                            level, pos, CollisionContext.empty()) : Shapes.empty(), budget);
            fraction = Math.min(fraction, hit);
            if (fraction == 0) {
                break;
            }
        }
        return fraction;
    }
}
