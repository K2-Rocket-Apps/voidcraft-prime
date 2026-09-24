package dev.voidcraft.adapter.fabric.sensor;

import net.minecraft.resources.ResourceLocation;

/** The placed-block ids that must agree with {@code SensorTypes}' discovery ids. */
public final class SensorIds {

    public static final ResourceLocation SEARCH_ARRAY = id("search_array");
    public static final ResourceLocation SURVEY_ARRAY = id("survey_array");

    private SensorIds() {
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation("voidcraft", path);
    }
}
