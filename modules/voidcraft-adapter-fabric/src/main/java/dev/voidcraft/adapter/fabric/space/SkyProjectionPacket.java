package dev.voidcraft.adapter.fabric.space;

import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.contract.space.SkyProjectionCodec;
import java.util.Objects;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * Wire form of ADR-0025 D6's sky projection: {@link SkyProjectionCodec}'s bytes, length-prefixed
 * and capped. Nothing positional is on the wire; see the codec.
 */
public final class SkyProjectionPacket {

    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "sky_projection");

    /**
     * The most a sky may put on the wire for one observer in one tick: ADR-0003 D5's smallest hard
     * per-tick ceiling. The codec's own cap is the absolute 256-body worst case and is larger; the
     * standard policy's worst case is about 9.7 KB, so this refuses only a misconfigured policy.
     */
    public static final int MAX_SEND_BYTES = 16 * 1024;

    private static final SkyProjectionCodec CODEC = new SkyProjectionCodec();

    private SkyProjectionPacket() {
    }

    /**
     * @param buf the buffer
     * @param sky the projection
     * @return how many payload bytes were written, for the per-observer bandwidth count
     * @throws IllegalArgumentException when the encoded sky exceeds {@link #MAX_SEND_BYTES}
     */
    public static int write(FriendlyByteBuf buf, SkyProjection sky) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(sky, "sky");
        byte[] encoded = CODEC.encode(sky);
        if (encoded.length > MAX_SEND_BYTES) {
            throw new IllegalArgumentException("sky projection exceeds the per-tick byte ceiling");
        }
        int before = buf.writerIndex();
        buf.writeByteArray(encoded);
        return buf.writerIndex() - before;
    }

    /**
     * @param buf the buffer
     * @return the decoded projection, revalidated by the contract's own rules
     */
    public static SkyProjection read(FriendlyByteBuf buf) {
        Objects.requireNonNull(buf, "buf");
        return CODEC.decode(buf.readByteArray(SkyProjectionCodec.MAX_ENCODED_BYTES));
    }
}
