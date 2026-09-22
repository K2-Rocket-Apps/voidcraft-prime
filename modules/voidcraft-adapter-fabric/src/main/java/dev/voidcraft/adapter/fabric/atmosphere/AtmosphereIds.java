package dev.voidcraft.adapter.fabric.atmosphere;

import net.minecraft.resources.ResourceLocation;

/** Resource ids for Issue #128's atmosphere and sealing palette blocks. */
public final class AtmosphereIds {

    public static final ResourceLocation PRESSURE_DOOR = id("pressure_door");
    public static final ResourceLocation BLAST_DOOR = id("blast_door");
    public static final ResourceLocation LIFE_SUPPORT_UNIT = id("life_support_unit");
    public static final ResourceLocation BULKHEAD_PLATING = id("bulkhead_plating");
    public static final ResourceLocation VIEWPORT_PANEL = id("viewport_panel");
    public static final ResourceLocation ATMOSPHERE_VENT = id("atmosphere_vent");

    private AtmosphereIds() {
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation("voidcraft", path);
    }
}
