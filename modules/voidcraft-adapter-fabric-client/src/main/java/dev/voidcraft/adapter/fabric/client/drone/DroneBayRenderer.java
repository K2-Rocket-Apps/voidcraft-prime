package dev.voidcraft.adapter.fabric.client.drone;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.voidcraft.adapter.fabric.drone.DroneBayControllerBlockEntity;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.Direction;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.renderer.GeoBlockRenderer;

/** The controller is at the floor of the shaft, sometimes outside the camera frustum while the hatch is visible. */
final class DroneBayRenderer extends GeoBlockRenderer<DroneBayControllerBlockEntity> {

    DroneBayRenderer() {
        super(new DroneBayModel());
        addRenderLayer(new GlowmaskLayer<>(this));
    }

    @Override
    public boolean shouldRenderOffScreen(DroneBayControllerBlockEntity bay) {
        return true;
    }

    @Override
    public void preRender(PoseStack poses, DroneBayControllerBlockEntity bay, BakedGeoModel model,
            MultiBufferSource buffers, VertexConsumer vertices, boolean rerender, float partial, int light,
            int overlay, float red, float green, float blue, float alpha) {
        super.preRender(poses, bay, model, buffers, vertices, rerender, partial, light, overlay,
                red, green, blue, alpha);
        if (!rerender && bay.motion().variant().equals("bastion")) {
            poses.translate(.5, 0, .5);
        }
    }

    @Override
    protected Direction getFacing(DroneBayControllerBlockEntity bay) {
        return bay.motion().starboard() ? Direction.SOUTH : Direction.NORTH;
    }
}
