package dev.voidcraft.adapter.fabric.sensor;

import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.ScienceProjectionCodec;
import java.util.Objects;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/** Bounded wire form of one observer's whole Science picture for one tick. */
public final class ScienceReportPacket {

    public static final ResourceLocation CHANNEL =
            new ResourceLocation("voidcraft", "science_report");

    /** Below ADR-0003's smallest 16 KiB hard per-observer tick ceiling. */
    public static final int MAX_ENCODED_BYTES = 16 * 1024;

    private static final ScienceProjectionCodec CODEC = new ScienceProjectionCodec();

    private ScienceReportPacket() {
    }

    /** Encode one observer's whole Science picture. */
    public static void write(FriendlyByteBuf buf, ScienceProjection report) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(report, "report");
        byte[] encoded = CODEC.encode(report);
        if (encoded.length > MAX_ENCODED_BYTES) {
            throw new IllegalArgumentException("science report exceeds byte budget");
        }
        buf.writeByteArray(encoded);
    }

    /** Decode and revalidate the same report contract the server projected. */
    public static ScienceProjection read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        byte[] encoded = buf.readByteArray(MAX_ENCODED_BYTES);
        return CODEC.decode(encoded);
    }
}
