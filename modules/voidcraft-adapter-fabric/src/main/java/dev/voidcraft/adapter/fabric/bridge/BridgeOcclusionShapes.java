package dev.voidcraft.adapter.fabric.bridge;

import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Conservative culling shapes for inset bridge shells; physical block shapes stay unchanged. */
final class BridgeOcclusionShapes {

    static final VoxelShape INSET_SHELL = Shapes.empty();

    private BridgeOcclusionShapes() {
    }
}
