package dev.voidcraft.adapter.fabric.client.drone;

import dev.voidcraft.adapter.fabric.drone.RepairDronePocBlockEntity;
import software.bernie.geckolib.renderer.GeoBlockRenderer;

/**
 * Draws the PoC drone with GeckoLib's own block renderer (Issue #778, ADR-0173): bones, keyframes,
 * easing and blending are GeckoLib's; Voidcraft only supplies the model. The emissive parts (status
 * lights, sensor lens, thruster exhaust, welder tip) come from {@code repair_drone_poc_glowmask.png}.
 *
 * <p>GeckoLib 4.8.4's {@code AutoGlowingGeoLayer} misbehaves for this model on the box: without a glowmask it
 * draws an emissive pass with a texture that never uploaded (the model turns solid black), and with the
 * Blockbench glowmask it cuts the glowing pixels out of the base texture and redraws them black under
 * {@code LightTexture.FULL_SKY}. The layer below instead redraws the model once with the glowmask itself as an
 * additive, full-bright {@code RenderType.eyes} pass. The base texture keeps its painted colours, so the
 * lights read correctly by day and glow at night. The layer runs only when the glowmask resource exists.
 * Block entity renderers are rebuilt on every resource reload, so checking once per renderer follows
 * resource packs.
 */
final class RepairDronePocRenderer extends GeoBlockRenderer<RepairDronePocBlockEntity> {

    RepairDronePocRenderer() {
        super(new RepairDronePocModel());
        addRenderLayer(new GlowmaskLayer<>(this));
    }
}
