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

    private static final SkyProjectionCodec CODEC = new SkyProjectionCodec();

    private SkyProjectionPacket() {
    }

    /**
     * @param buf the buffer
     * @param sky the projection
     * @return how many payload bytes were written, for the per-observer bandwidth count
     */
    public static int write(FriendlyByteBuf buf, SkyProjection sky) {
        Objects.requireNonNull(buf, "buf");
        Objects.requireNonNull(sky, "sky");
        int before = buf.writerIndex();
        buf.writeByteArray(CODEC.encode(sky));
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
