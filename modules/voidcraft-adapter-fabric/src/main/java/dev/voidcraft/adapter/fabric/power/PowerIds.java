package dev.voidcraft.adapter.fabric.power;

import net.minecraft.resources.ResourceLocation;

/**
 * Registered ids for Issue #127's five placeable power blocks.
 *
 * <p>Each string is load-bearing twice over: once here, where it names a Minecraft block, and
 * once in {@code PowerTypes}' matching {@code BlockTypeId} constant, where it names the thing the
 * discovery pass looks for. {@code PowerBlockRegistrationTest} asserts the two agree on every id,
 * because nothing else would — a typo on either side compiles, registers, places, and simply
 * never becomes a component.
 *
 * <p>{@code power_conduit} is not here: Issue #33 already registered it in {@code RepairIds}, and
 * this class does not re-register it.
 */
public final class PowerIds {

    public static final ResourceLocation BREAKER = id("power_breaker");
    public static final ResourceLocation GENERATOR = id("power_generator");
    public static final ResourceLocation STORAGE = id("power_storage");
    public static final ResourceLocation CONSUMER = id("power_consumer");
    public static final ResourceLocation REACTOR_CORE = id("reactor_core");

    /** Issue #271's class variants: {@code GradedBlocks.variant} of the ids above. */
    public static final ResourceLocation STORAGE_LIGHT = id("power_storage_light");
    public static final ResourceLocation STORAGE_CAPITAL = id("power_storage_capital");
    public static final ResourceLocation STORAGE_SUPERCAPITAL = id("power_storage_supercapital");
    public static final ResourceLocation STORAGE_STRATEGIC = id("power_storage_strategic");
    public static final ResourceLocation REACTOR_CORE_LIGHT = id("reactor_core_light");
    public static final ResourceLocation REACTOR_CORE_CAPITAL = id("reactor_core_capital");
    public static final ResourceLocation REACTOR_CORE_SUPERCAPITAL = id("reactor_core_supercapital");
    public static final ResourceLocation REACTOR_CORE_STRATEGIC = id("reactor_core_strategic");

    private PowerIds() {
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation("voidcraft", path);
    }
}
