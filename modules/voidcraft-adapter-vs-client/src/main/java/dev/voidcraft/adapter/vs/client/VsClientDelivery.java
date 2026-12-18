package dev.voidcraft.adapter.vs.client;

import net.minecraft.network.protocol.PacketUtils;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundCustomPayloadPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.thread.BlockableEventLoop;

/** Apply the same packet-thread rule to ship motion as to vanilla entity motion. */
public final class VsClientDelivery {
    private static final ResourceLocation PLAY_CHANNEL = new ResourceLocation("valkyrienskies", "vs_packet");

    private VsClientDelivery() {}

    public static void route(ClientboundCustomPayloadPacket packet, ClientGamePacketListener listener,
                             BlockableEventLoop<?> client) {
        if (PLAY_CHANNEL.equals(packet.getIdentifier())) {
            PacketUtils.ensureRunningOnSameThread(packet, listener, client);
        }
    }
}
