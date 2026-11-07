package dev.voidcraft.adapter.fabric.transporter;

import net.minecraft.resources.ResourceLocation;

/**
 * The transporter beam's particle ids (plan section 14.3), apart from {@link TransporterIds}: those are blocks and
 * items, which the asset gate pairs with models; these are particles, whose sprites
 * {@code assets/voidcraft/particles/} names.
 */
public final class TransporterParticleIds {

    /** The beam's mote particle. */
    public static final ResourceLocation MOTE = new ResourceLocation("voidcraft", "transporter_mote");

    /** The beam's spark particle. */
    public static final ResourceLocation SPARK = new ResourceLocation("voidcraft", "transporter_spark");

    private TransporterParticleIds() {
    }
}
