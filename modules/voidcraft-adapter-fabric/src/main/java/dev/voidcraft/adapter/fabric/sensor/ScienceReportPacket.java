package dev.voidcraft.adapter.fabric.sensor;

import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.ScienceProjectionCodec;
import java.util.Arrays;
import java.util.Objects;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/** Bounded wire form of one observer's whole Science picture for one tick. */
public final class ScienceReportPacket {

    public static final ResourceLocation CHANNEL =
            new ResourceLocation("voidcraft", "science_report");

    /** Below ADR-0003's smallest 16 KiB hard per-observer tick ceiling. */
    public static final int MAX_ENCODED_BYTES = 16 * 1024;

    // Leave space for the array length and keep the whole packet strictly below the tick cap.
    private static final int FRAME_LIMIT = MAX_ENCODED_BYTES - 4;
    private static final int EXPANDED_LIMIT = 128 * 1024;
    // Raw v4 begins with a big-endian version int. Only oversize pictures need an envelope.
    private static final byte COMPRESSED = -1;

    private static final ScienceProjectionCodec CODEC = new ScienceProjectionCodec();

    private ScienceReportPacket() {
    }

    /** Encode one observer's whole Science picture. */
    public static void write(FriendlyByteBuf buf, ScienceProjection report) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(report, "report");
        byte[] encoded = CODEC.encode(report);
        if (encoded.length <= FRAME_LIMIT) {
            buf.writeByteArray(encoded);
            return;
        }
        if (encoded.length > EXPANDED_LIMIT) {
            throw new IllegalArgumentException("science report exceeds expanded budget");
        }
        Deflater codec = new Deflater(Deflater.BEST_SPEED);
        try {
            byte[] frame = new byte[FRAME_LIMIT];
            frame[0] = COMPRESSED;
            codec.setInput(encoded);
            codec.finish();
            int used = codec.deflate(frame, 1, frame.length - 1);
            if (!codec.finished()) {
                throw new IllegalArgumentException("science report exceeds byte budget");
            }
            buf.writeByteArray(Arrays.copyOf(frame, used + 1));
        } finally {
            codec.end();
        }
    }

    /** Decode and revalidate the same report contract the server projected. */
    public static ScienceProjection read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        byte[] frame = buf.readByteArray(FRAME_LIMIT);
        if (frame.length == 0 || frame[0] != COMPRESSED) {
            return CODEC.decode(frame);
        }
        Inflater codec = new Inflater();
        try {
            codec.setInput(frame, 1, frame.length - 1);
            byte[] decoded = new byte[EXPANDED_LIMIT];
            int used = codec.inflate(decoded);
            if (!codec.finished() || codec.getRemaining() != 0 || used <= FRAME_LIMIT) {
                throw new IllegalArgumentException("invalid compressed science report length");
            }
            return CODEC.decode(Arrays.copyOf(decoded, used));
        } catch (DataFormatException invalid) {
            throw new IllegalArgumentException("invalid compressed science report", invalid);
        } finally {
            codec.end();
        }
    }
}
