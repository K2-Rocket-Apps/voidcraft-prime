package dev.voidcraft.adapter.fabric.client.hull;

import dev.voidcraft.adapter.fabric.hull.HullShapeRegistrations;
import net.fabricmc.fabric.api.blockrenderlayer.v1.BlockRenderLayerMap;
import net.minecraft.client.renderer.RenderType;

/** The sculpted hull's client side: canopy glass is drawn translucent, so the space outside shows through it. */
public final class HullShapeClientRegistrations {

    private HullShapeClientRegistrations() {
    }

    /** Called once at client start. */
    public static void registerAll() {
        BlockRenderLayerMap.INSTANCE.putBlocks(RenderType.translucent(), HullShapeRegistrations.CANOPY_GLASS_BLOCK,
                HullShapeRegistrations.CANOPY_SLOPE_BLOCK);
    }
}
