package dev.voidcraft.adapter.fabric.client.drone;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.core.animatable.GeoAnimatable;
import software.bernie.geckolib.renderer.GeoRenderer;
import software.bernie.geckolib.renderer.layer.GeoRenderLayer;

/** Full-bright additive pass for authored emissive pixels. Caches are rebuilt on resource reload. */
final class GlowmaskLayer<T extends GeoAnimatable> extends GeoRenderLayer<T> {

    private final Map<ResourceLocation, Boolean> present = new HashMap<>();
    private final Map<ResourceLocation, ResourceLocation> masks = new HashMap<>();

    GlowmaskLayer(GeoRenderer<T> renderer) {
        super(renderer);
    }

    @Override
    public void render(PoseStack poseStack, T animatable, BakedGeoModel bakedModel,
            RenderType renderType, MultiBufferSource bufferSource, VertexConsumer buffer, float partialTick,
            int packedLight, int packedOverlay) {
        ResourceLocation base = getTextureResource(animatable);
        ResourceLocation glowmask = masks.computeIfAbsent(base, texture -> new ResourceLocation(texture.getNamespace(),
                texture.getPath().replace(".png", "_glowmask.png")));
        if (!present.computeIfAbsent(glowmask, texture ->
                Minecraft.getInstance().getResourceManager().getResource(texture).isPresent())) {
            return;
        }
        RenderType glow = RenderType.eyes(glowmask);
        getRenderer().reRender(bakedModel, poseStack, bufferSource, animatable, glow,
                bufferSource.getBuffer(glow), partialTick, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY,
                1, 1, 1, 1);
    }
}
