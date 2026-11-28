package dev.voidcraft.adapter.fabric.defense;

import net.minecraft.resources.ResourceLocation;

/**
 * The hull field and cloaking blocks' ids (Issue #548, ADR-0148), kept apart from {@link DefenseRegistrations} so
 * they can be read without constructing a block: {@code ClientAssetCompletenessTest} reads ids by reflection.
 */
public final class DefenseIds {

    /** The standard hull field emitter. */
    public static final ResourceLocation HULL_FIELD_EMITTER = id("hull_field_emitter");

    /** The light hull field emitter. */
    public static final ResourceLocation HULL_FIELD_EMITTER_LIGHT = id("hull_field_emitter_light");

    /** The capital hull field emitter. */
    public static final ResourceLocation HULL_FIELD_EMITTER_CAPITAL = id("hull_field_emitter_capital");
    public static final ResourceLocation HULL_FIELD_EMITTER_SUPERCAPITAL = id("hull_field_emitter_supercapital");
    public static final ResourceLocation HULL_FIELD_EMITTER_STRATEGIC = id("hull_field_emitter_strategic");

    /** The standard cloaking device. */
    public static final ResourceLocation CLOAKING_DEVICE = id("cloaking_device");

    /** The light cloaking device. */
    public static final ResourceLocation CLOAKING_DEVICE_LIGHT = id("cloaking_device_light");

    /** The capital cloaking device. */
    public static final ResourceLocation CLOAKING_DEVICE_CAPITAL = id("cloaking_device_capital");
    public static final ResourceLocation CLOAKING_DEVICE_SUPERCAPITAL = id("cloaking_device_supercapital");
    public static final ResourceLocation CLOAKING_DEVICE_STRATEGIC = id("cloaking_device_strategic");

    /** The emergency breach field: a block only the field system places, with no item. */
    public static final ResourceLocation BREACH_FIELD = id("breach_field");

    private DefenseIds() {
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation("voidcraft", path);
    }
}
