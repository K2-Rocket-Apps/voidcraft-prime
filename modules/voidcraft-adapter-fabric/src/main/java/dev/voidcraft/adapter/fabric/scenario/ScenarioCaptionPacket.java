package dev.voidcraft.adapter.fabric.scenario;

import dev.voidcraft.contract.scenario.ScenarioCaption;
import dev.voidcraft.contract.scenario.ScenarioCaptionCodec;
import java.util.Objects;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

/**
 * {@code voidcraft:scenario_caption} (chasestage, 2026-12-30): a scenario's words, as data, to the one player it is
 * told
 * to, beside the same words in chat. Server to client only; {@link ScenarioCaptionCodec} is the payload.
 */
public final class ScenarioCaptionPacket {

    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "scenario_caption");

    private static final ScenarioCaptionCodec CODEC = new ScenarioCaptionCodec();

    private ScenarioCaptionPacket() {
    }

    /**
     * @param player who is told
     * @param caption what
     * @return whether it was sent: a client without the channel is told in chat only
     */
    public static boolean send(ServerPlayer player, ScenarioCaption caption) {
        Objects.requireNonNull(caption, "caption");
        if (player == null || !ServerPlayNetworking.canSend(player, CHANNEL)) {
            return false;
        }
        FriendlyByteBuf buffer = PacketByteBufs.create();
        write(buffer, caption);
        ServerPlayNetworking.send(player, CHANNEL, buffer);
        return true;
    }

    public static void write(FriendlyByteBuf buffer, ScenarioCaption caption) {
        buffer.writeByteArray(CODEC.encode(caption));
    }

    /** @throws IllegalArgumentException when the bytes are not one caption */
    public static ScenarioCaption read(FriendlyByteBuf buffer) {
        if (buffer.readableBytes() > ScenarioCaptionCodec.MAX_BYTES + 5) {
            throw new IllegalArgumentException("a scenario caption is at most " + ScenarioCaptionCodec.MAX_BYTES
                    + " bytes");
        }
        return CODEC.decode(buffer.readByteArray(ScenarioCaptionCodec.MAX_BYTES));
    }
}
