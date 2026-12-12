package dev.voidcraft.adapter.fabric.transporter;

import net.minecraft.resources.ResourceLocation;

/**
 * The transporter blocks' ids (ADR-0152), kept apart from {@link TransporterRegistrations} so they can be read without
 * constructing a block: {@code ClientAssetCompletenessTest} reads ids by reflection.
 */
public final class TransporterIds {

    /** The standard transporter core. */
    public static final ResourceLocation CORE = id("transporter_core");

    /** The light transporter core. */
    public static final ResourceLocation CORE_LIGHT = id("transporter_core_light");

    /** The capital transporter core. */
    public static final ResourceLocation CORE_CAPITAL = id("transporter_core_capital");
    public static final ResourceLocation CORE_SUPERCAPITAL = id("transporter_core_supercapital");
    public static final ResourceLocation CORE_STRATEGIC = id("transporter_core_strategic");

    /** The transporter pad. */
    public static final ResourceLocation PAD = id("transporter_pad");

    /** The ceiling-hung transporter emitter. */
    public static final ResourceLocation EMITTER = id("transporter_emitter");

    /** The standard pattern buffer. */
    public static final ResourceLocation BUFFER = id("pattern_buffer");

    /** The capital pattern buffer. */
    public static final ResourceLocation BUFFER_CAPITAL = id("pattern_buffer_capital");
    public static final ResourceLocation BUFFER_SUPERCAPITAL = id("pattern_buffer_supercapital");
    public static final ResourceLocation BUFFER_STRATEGIC = id("pattern_buffer_strategic");

    /** The transporter inhibitor (ADR-0152 Amendment 9). */
    public static final ResourceLocation INHIBITOR = id("transporter_inhibitor");

    /** The light transport inhibitor (plan section 5.8). */
    public static final ResourceLocation INHIBITOR_LIGHT = id("transporter_inhibitor_light");

    /** The capital transport inhibitor (plan section 5.8). */
    public static final ResourceLocation INHIBITOR_CAPITAL = id("transporter_inhibitor_capital");
    public static final ResourceLocation INHIBITOR_SUPERCAPITAL = id("transporter_inhibitor_supercapital");
    public static final ResourceLocation INHIBITOR_STRATEGIC = id("transporter_inhibitor_strategic");
    /** The standard holographic projector table (plan section 5.7). */
    public static final ResourceLocation PROJECTOR = id("holo_projector");
    /** The capital holographic projector table. */
    public static final ResourceLocation PROJECTOR_CAPITAL = id("holo_projector_capital");
    public static final ResourceLocation PROJECTOR_SUPERCAPITAL = id("holo_projector_supercapital");
    public static final ResourceLocation PROJECTOR_STRATEGIC = id("holo_projector_strategic");

    /** The communicator (ADR-0152 Amendment 8). */
    public static final ResourceLocation COMMUNICATOR = id("communicator");

    /** The brig receiver (plan section 5.12): an involuntary transport's landing aboard a ship. */
    public static final ResourceLocation BRIG_RECEIVER = id("brig_receiver");

    /** The transport beacon (plan section 5.9): a destination and extraction point, on a ship or off one. */
    public static final ResourceLocation BEACON = id("transport_beacon");

    /** The brig field (plan section 5.12): the cage a brig receiver raises; a block with no item. */
    public static final ResourceLocation BRIG_FIELD = id("brig_field");

    /** The personal scrambler (plan section 5.11): an item, held in the off-hand. */
    public static final ResourceLocation SCRAMBLER = id("personal_scrambler");

    /**
     * @param block a block
     * @return whether it is a transporter core of any class
     */
    public static boolean isCore(net.minecraft.world.level.block.Block block) {
        return isCore(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(block));
    }

    /**
     * @param key a block id
     * @return whether it is a transporter core of any class
     */
    public static boolean isCore(ResourceLocation key) {
        return CORE.equals(key) || CORE_LIGHT.equals(key) || CORE_CAPITAL.equals(key)
                || CORE_SUPERCAPITAL.equals(key) || CORE_STRATEGIC.equals(key);
    }

    private TransporterIds() {
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation("voidcraft", path);
    }
}
