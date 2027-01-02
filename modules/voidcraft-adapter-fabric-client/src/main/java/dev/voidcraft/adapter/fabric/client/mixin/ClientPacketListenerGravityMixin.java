package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0079: when the server moves the local player (a {@code /tp}, a turbolift ride, a respawn),
 * the ship-space feet {@link CrewGravityClient} was carrying are stale. Without this the next
 * held tick would put the player straight back where they were.
 *
 * <p>Likewise a velocity the server gives the local player (a blow's knockback, a breach's blast of
 * air, an explosion's push) must reach the held simulation, or the next tick's placement overwrites
 * it. Every handler here runs only after vanilla's hop onto the client thread.
 *
 * <p>And everything the player sends leaves through {@code send}: a held player's report of their feet goes just
 * ahead of whatever the server judges by where they stand (2027-01-01, {@code HeldPoseReports}).
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerGravityMixin {

    @Inject(method = "send(Lnet/minecraft/network/protocol/Packet;)V", at = @At("HEAD"))
    private void voidcraft$reportFeetAheadOfAClick(Packet<?> packet, CallbackInfo callback) {
        CrewGravityClient.beforeSend(packet);
    }

    @Inject(method = "handleMovePlayer", at = @At("TAIL"))
    private void voidcraft$reboardAfterServerMove(ClientboundPlayerPositionPacket packet, CallbackInfo callback) {
        CrewGravityClient.onServerPositionPacket();
    }

    @Inject(method = "handleRespawn", at = @At("TAIL"))
    private void voidcraft$reboardAfterRespawn(ClientboundRespawnPacket packet, CallbackInfo callback) {
        CrewGravityClient.onServerTeleport();
    }

    @Inject(method = "handleSetEntityMotion", at = @At("TAIL"))
    private void voidcraft$heldPlayerTakesTheBlow(ClientboundSetEntityMotionPacket packet, CallbackInfo callback) {
        var player = Minecraft.getInstance().player;
        if (player != null && packet.getId() == player.getId() && CrewGravityClient.holds(player)) {
            CrewGravityClient.onServerMotion(player, packet.getXa() / 8000.0, packet.getYa() / 8000.0,
                    packet.getZa() / 8000.0);
        }
    }

    @Inject(method = "handleExplosion", at = @At("TAIL"))
    private void voidcraft$heldPlayerTakesTheBlast(ClientboundExplodePacket packet, CallbackInfo callback) {
        var player = Minecraft.getInstance().player;
        if (player != null && CrewGravityClient.holds(player)) {
            CrewGravityClient.onServerImpulse(player, packet.getKnockbackX(), packet.getKnockbackY(),
                    packet.getKnockbackZ());
        }
    }
}
