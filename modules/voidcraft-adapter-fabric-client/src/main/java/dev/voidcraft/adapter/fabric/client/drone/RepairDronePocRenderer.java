package dev.voidcraft.adapter.fabric.client.drone;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.voidcraft.adapter.fabric.drone.RepairDronePocBlockEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.renderer.GeoBlockRenderer;
import software.bernie.geckolib.renderer.GeoRenderer;
import software.bernie.geckolib.renderer.layer.AutoGlowingGeoLayer;

/**
 * Draws the PoC stand with GeckoLib's own block renderer (Issue #778, ADR-0173): bones, keyframes,
 * easing and blending are GeckoLib's; Voidcraft only supplies the model. The emissive status lights come
 * from {@code repair_drone_poc_glowmask.png} through GeckoLib's auto-glowing layer.
 *
 * <p>GeckoLib 4.8.4's auto-glowing layer draws an emissive pass over the whole model even when the
 * glowmask is absent, with a texture that never uploaded, which paints the model solid black (seen on the
 * box on 2026-11-23). The layer therefore runs only when the glowmask resource exists. Block entity
 * renderers are rebuilt on every resource reload, so checking once per renderer follows resource packs.
 */
final class RepairDronePocRenderer extends GeoBlockRenderer<RepairDronePocBlockEntity> {

    RepairDronePocRenderer() {
        super(new RepairDronePocModel());
        addRenderLayer(new GlowmaskIfPresentLayer(this));
    }

    /** {@link AutoGlowingGeoLayer} that renders only when the model's {@code _glowmask} texture exists. */
    private static final class GlowmaskIfPresentLayer extends AutoGlowingGeoLayer<RepairDronePocBlockEntity> {

        private Boolean present;

        GlowmaskIfPresentLayer(GeoRenderer<RepairDronePocBlockEntity> renderer) {
            super(renderer);
        }

        @Override
        public void render(PoseStack poseStack, RepairDronePocBlockEntity animatable, BakedGeoModel bakedModel,
                RenderType renderType, MultiBufferSource bufferSource, VertexConsumer buffer, float partialTick,
                int packedLight, int packedOverlay) {
            if (present == null) {
                ResourceLocation base = getTextureResource(animatable);
                ResourceLocation glowmask = new ResourceLocation(base.getNamespace(),
                        base.getPath().replace(".png", "_glowmask.png"));
                present = Minecraft.getInstance().getResourceManager().getResource(glowmask).isPresent();
            }
            if (present) {
                super.render(poseStack, animatable, bakedModel, renderType, bufferSource, buffer, partialTick,
                        packedLight, packedOverlay);
            }
        }
    }
}
