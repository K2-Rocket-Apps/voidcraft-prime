package dev.voidcraft.adapter.fabric.hull;

import net.minecraft.resources.ResourceLocation;

/** Registered ids for the sculpted hull: sloped plating and canopy glass. */
public final class HullShapeIds {

    /** A 45 degree wedge of hull plating, its slope facing the block's facing. */
    public static final ResourceLocation HULL_SLOPE = id("hull_slope");
    /** The same wedge hung from above: an underside bevel. */
    public static final ResourceLocation HULL_SLOPE_INVERTED = id("hull_slope_inverted");
    /** A clear, sealing canopy pane: a full cell of glass. */
    public static final ResourceLocation CANOPY_GLASS = id("canopy_glass");
    /** A raked canopy pane: a wedge of glass, its slope facing the block's facing. */
    public static final ResourceLocation CANOPY_SLOPE = id("canopy_slope");

    private HullShapeIds() {
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation("voidcraft", path);
    }
}
