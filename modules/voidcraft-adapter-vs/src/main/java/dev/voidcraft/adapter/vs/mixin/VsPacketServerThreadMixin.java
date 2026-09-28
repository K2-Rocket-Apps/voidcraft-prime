package dev.voidcraft.adapter.vs.mixin;

import net.minecraft.network.protocol.PacketUtils;
import net.minecraft.network.protocol.game.ServerboundCustomPayloadPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * ADR-0080: Valkyrien Skies' own client-to-server packets are handled on the server thread.
 *
 * <p>Valkyrien Skies 2.4.11 registers its channel with Fabric's global receiver, which Fabric runs on
 * the network thread, and its ship-motion handlers call {@code setPos} on the player and on other
 * entities right there. The server thread may at that moment be moving the same player: iterating
 * the entity sections {@code setPos} rearranges ({@code ConcurrentModificationException} in
 * {@code EntitySection.getEntities}), or reading the feet block state {@code setPos} just cleared
 * ({@code NullPointerException} in {@code LivingEntity.onClimbable}). Both crashed the integrated
 * server in this repository's live runs.
 *
 * <p>This hands that one channel to the server thread with vanilla's own
 * {@link PacketUtils#ensureRunningOnSameThread}, before Fabric (priority 999) dispatches it: on the
 * network thread it schedules the packet and unwinds; on the server thread it lets Fabric deliver it
 * to Valkyrien Skies exactly as before. The packet's buffer is released once, by the packet's own
 * {@code handle} after the delivery that runs to completion. Every other channel is untouched. No
 * Valkyrien Skies type is named: the channel is matched by its id.
 */
@Mixin(value = ServerGamePacketListenerImpl.class, priority = 900)
public abstract class VsPacketServerThreadMixin {

    /** Valkyrien Skies' one play channel ({@code VSFabricNetworking.VS_PACKET_ID}). */
    private static final ResourceLocation VOIDCRAFT$VS_PACKET = new ResourceLocation("valkyrienskies", "vs_packet");

    private static final Logger VOIDCRAFT$LOGGER = LoggerFactory.getLogger("voidcraft/vs-packets");
    private static volatile boolean voidcraft$announced;

    @Shadow
    public ServerPlayer player;

    @Inject(method = "handleCustomPayload", at = @At("HEAD"))
    private void voidcraft$valkyrienSkiesOnTheServerThread(ServerboundCustomPayloadPacket packet,
            CallbackInfo callback) {
        if (VOIDCRAFT$VS_PACKET.equals(packet.getIdentifier())) {
            if (!voidcraft$announced && !player.serverLevel().getServer().isSameThread()) {
                voidcraft$announced = true;
                VOIDCRAFT$LOGGER.info("Valkyrien Skies packets are handed to the server thread (ADR-0080)");
            }
            PacketUtils.ensureRunningOnSameThread(packet, (ServerGamePacketListenerImpl) (Object) this,
                    player.serverLevel());
        }
    }
}
