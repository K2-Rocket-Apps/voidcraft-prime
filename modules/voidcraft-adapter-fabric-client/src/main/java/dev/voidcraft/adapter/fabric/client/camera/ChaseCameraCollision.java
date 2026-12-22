package dev.voidcraft.adapter.fabric.client.camera;

import dev.voidcraft.adapter.fabric.client.ship.ClientShipEngine.DrawnShipVisitor;
import java.util.function.Consumer;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/** #518: how far a camera may stand from its anchor before it meets the world or a drawn ship. Not written yet. */
public final class ChaseCameraCollision {

    private ChaseCameraCollision() {
    }

    static double clearFraction(Consumer<DrawnShipVisitor> drawnShips, Function<BlockPos, VoxelShape> world,
            Vec3 anchor, Vec3 eye, double radius) {
        return Double.NaN;
    }
}
