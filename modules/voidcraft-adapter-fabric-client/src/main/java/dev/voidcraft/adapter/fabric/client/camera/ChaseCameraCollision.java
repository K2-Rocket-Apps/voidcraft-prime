package dev.voidcraft.adapter.fabric.client.camera;

import dev.voidcraft.adapter.fabric.client.ship.ClientShipEngine.DrawnShipVisitor;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import java.util.function.Consumer;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;

/** #518: camera-only collision against loaded world blocks and ships where they are drawn this frame. */
public final class ChaseCameraCollision {

    private static final Matrix4dc WORLD = new Matrix4d();

    private ChaseCameraCollision() {
    }

    /**
     * @return the first obstruction on the exterior anchor-to-eye segment; zero also refuses initial overlap
     */
    public static double clearFraction(Level level, Vec3 anchor, Vec3 eye, double radius) {
        return clearFraction(visitor -> ClientShips.engine().visitDrawnShips(level, visitor),
                pos -> level.hasChunkAt(pos) ? level.getBlockState(pos).getVisualShape(
                        level, pos, CollisionContext.empty()) : Shapes.empty(), anchor, eye, radius);
    }

    static double clearFraction(Consumer<DrawnShipVisitor> drawnShips, Function<BlockPos, VoxelShape> world,
            Vec3 anchor, Vec3 eye, double radius) {
        Boom boom = new Boom(anchor, eye, radius);
        if (boom.visit(WORLD, null, world)) {
            drawnShips.accept(boom);
        }
        return boom.fraction;
    }

    /** One frame's anchor-to-eye segment, shortened by each thing it is swept against, on one shared budget. */
    private static final class Boom implements DrawnShipVisitor {
        private final Vec3 anchor;
        private final Vec3 eye;
        private final double radius;
        private final CameraCollisionGeometry.Budget budget = new CameraCollisionGeometry.Budget();
        private double fraction = 1;

        private Boom(Vec3 anchor, Vec3 eye, double radius) {
            this.anchor = anchor;
            this.eye = eye;
            this.radius = radius;
        }

        @Override
        public boolean visit(Matrix4dc renderShipToWorld, AABB modelBounds,
                Function<BlockPos, VoxelShape> visualShapes) {
            fraction = Math.min(fraction, CameraCollisionGeometry.sweep(
                    anchor, eye, radius, renderShipToWorld, modelBounds, visualShapes, budget));
            return fraction != 0;
        }
    }
}
