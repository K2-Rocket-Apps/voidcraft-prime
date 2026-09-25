package dev.voidcraft.adapter.fabric.hull;

import net.minecraft.resources.ResourceLocation;

/** Placeable Issue #134 armour and structural palette. */
public final class HullIds {

    public static final ResourceLocation ABLATIVE_PLATE = id("ablative_plate");
    public static final ResourceLocation SLAG = id("slag");
    public static final ResourceLocation HULL_PLATE = id("hull_plate");
    public static final ResourceLocation BELT_ARMOR = id("belt_armor");
    public static final ResourceLocation SPALL_LINER = id("spall_liner");
    public static final ResourceLocation STRUCTURAL_RIB = id("structural_rib");
    public static final ResourceLocation REACTIVE_PLATE = id("reactive_plate");
    public static final ResourceLocation GRATE = id("grate");
    public static final ResourceLocation CATWALK = id("catwalk");
    public static final ResourceLocation WALL_PANEL = id("wall_panel");
    public static final ResourceLocation LIGHT_STRIP = id("light_strip");

    private HullIds() {
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation("voidcraft", path);
    }
}
