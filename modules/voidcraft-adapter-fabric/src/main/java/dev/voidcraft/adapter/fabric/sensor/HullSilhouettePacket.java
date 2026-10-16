package dev.voidcraft.adapter.fabric.sensor;

import dev.voidcraft.contract.sensor.HullSilhouetteCodec;
import dev.voidcraft.contract.sensor.HullSilhouetteProjection;
import java.util.Objects;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/** Bounded wire form of one contact's exterior shell, as one observer is told it (ADR-0133). */
public final class HullSilhouettePacket {

    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "hull_silhouette");

    /** {@link HullSilhouetteCodec#MAXIMUM_BYTES}: one shell, never more than 2 KiB. */
    public static final int MAX_ENCODED_BYTES = HullSilhouetteCodec.MAXIMUM_BYTES;

    private static final HullSilhouetteCodec CODEC = new HullSilhouetteCodec();

    private HullSilhouettePacket() {
    }

    /** Encode one shell. */
    public static void write(FriendlyByteBuf buf, HullSilhouetteProjection silhouette) {
        Objects.requireNonNull(buf, "buf");
        buf.writeByteArray(CODEC.encode(Objects.requireNonNull(silhouette, "silhouette")));
    }

    /** Decode and revalidate one shell. */
    public static HullSilhouetteProjection read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        return CODEC.decode(buf.readByteArray(MAX_ENCODED_BYTES));
    }
}
