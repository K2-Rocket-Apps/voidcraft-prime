package dev.voidcraft.adapter.fabric.match;

import dev.voidcraft.contract.match.MatchResultsCodec;
import dev.voidcraft.contract.match.MatchResultsProjection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/** One reliable, bounded public result; length prefix included in the 12 KiB budget. */
public final class MatchResultsPacket {
    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "match_results");
    public static final int MAX_ENCODED_BYTES = MatchResultsCodec.MAX_PACKET_BYTES - 2;
    private static final MatchResultsCodec CODEC = new MatchResultsCodec();

    private MatchResultsPacket() {
    }

    public static void write(FriendlyByteBuf buffer, MatchResultsProjection results) {
        buffer.writeByteArray(CODEC.encode(results));
    }

    public static MatchResultsProjection read(FriendlyByteBuf buffer) {
        if (buffer.readableBytes() > MatchResultsCodec.MAX_PACKET_BYTES) {
            throw new IllegalArgumentException("match results exceed packet budget");
        }
        var results = CODEC.decode(buffer.readByteArray(MAX_ENCODED_BYTES));
        if (buffer.isReadable()) {
            throw new IllegalArgumentException("trailing match results bytes");
        }
        return results;
    }
}
