package dev.voidcraft.adapter.fabric.atmosphere;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;

/** Real codec fixture whose public surface keeps transport types inside their owning adapter. */
public final class DecompressionWireTestCodec {
    private DecompressionWireTestCodec() {
    }

    public record Encoded(byte[] bytes, DecompressionStatePacket.Payload decoded, int unreadBytes) {
    }

    public static Encoded roundTrip(DecompressionStatePacket.Payload payload) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            DecompressionStatePacket.write(buf, payload);
            byte[] bytes = new byte[buf.readableBytes()];
            buf.getBytes(buf.readerIndex(), bytes);
            DecompressionStatePacket.Payload decoded = DecompressionStatePacket.read(buf);
            return new Encoded(bytes, decoded, buf.readableBytes());
        } finally {
            buf.release();
        }
    }
}
