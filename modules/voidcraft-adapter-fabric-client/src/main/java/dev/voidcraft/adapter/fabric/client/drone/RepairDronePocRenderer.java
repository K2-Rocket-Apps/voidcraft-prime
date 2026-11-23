package dev.voidcraft.adapter.fabric.client.drone;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.voidcraft.adapter.fabric.drone.RepairDronePocBlockEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.renderer.GeoBlockRenderer;
import software.bernie.geckolib.renderer.GeoRenderer;
import software.bernie.geckolib.renderer.layer.GeoRenderLayer;

/**
 * Draws the PoC drone with GeckoLib's own block renderer (Issue #778, ADR-0173): bones, keyframes,
 * easing and blending are GeckoLib's; Voidcraft only supplies the model. The emissive parts (status
 * lights, sensor lens, thruster exhaust, welder tip) come from {@code repair_drone_poc_glowmask.png}.
 *
 * <p>GeckoLib 4.8.4's {@code AutoGlowingGeoLayer} misbehaves for this model on the box: without a glowmask it
 * draws an emissive pass with a texture that never uploaded (the model turns solid black), and with the
 * Blockbench glowmask it cuts the glowing pixels out of the base texture and redraws them black under
 * {@code LightTexture.FULL_SKY}. The layer below instead redraws the model once with the glowmask itself as an
 * additive, full-bright {@link RenderType#eyes} pass. The base texture keeps its painted colours, so the
 * lights read correctly by day and glow at night. The layer runs only when the glowmask resource exists.
 * Block entity renderers are rebuilt on every resource reload, so checking once per renderer follows
 * resource packs.
 */
final class RepairDronePocRenderer extends GeoBlockRenderer<RepairDronePocBlockEntity> {

    RepairDronePocRenderer() {
        super(new RepairDronePocModel());
        addRenderLayer(new GlowmaskLayer(this));
    }

    /** Full-bright additive pass with the model's {@code _glowmask} texture, skipped when it is absent. */
    private static final class GlowmaskLayer extends GeoRenderLayer<RepairDronePocBlockEntity> {

        private ResourceLocation glowmask;
        private Boolean present;

        GlowmaskLayer(GeoRenderer<RepairDronePocBlockEntity> renderer) {
            super(renderer);
        }

        @Override
        public void render(PoseStack poseStack, RepairDronePocBlockEntity animatable, BakedGeoModel bakedModel,
                RenderType renderType, MultiBufferSource bufferSource, VertexConsumer buffer, float partialTick,
                int packedLight, int packedOverlay) {
            if (present == null) {
                ResourceLocation base = getTextureResource(animatable);
                glowmask = new ResourceLocation(base.getNamespace(), base.getPath().replace(".png", "_glowmask.png"));
                present = Minecraft.getInstance().getResourceManager().getResource(glowmask).isPresent();
            }
            if (!present) {
                return;
            }
            RenderType glow = RenderType.eyes(glowmask);
            getRenderer().reRender(bakedModel, poseStack, bufferSource, animatable, glow,
                    bufferSource.getBuffer(glow), partialTick, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY,
                    1, 1, 1, 1);
        }
    }
}
