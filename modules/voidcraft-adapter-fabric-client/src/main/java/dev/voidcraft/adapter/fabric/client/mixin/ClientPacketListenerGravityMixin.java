package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityClient;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0079: when the server moves the local player (a {@code /tp}, a turbolift ride, a respawn),
 * the ship-space feet {@link CrewGravityClient} was carrying are stale. Without this the next
 * held tick would put the player straight back where they were.
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerGravityMixin {

    @Inject(method = "handleMovePlayer", at = @At("TAIL"))
    private void voidcraft$reboardAfterServerMove(ClientboundPlayerPositionPacket packet, CallbackInfo callback) {
        CrewGravityClient.onServerTeleport();
    }

    @Inject(method = "handleRespawn", at = @At("TAIL"))
    private void voidcraft$reboardAfterRespawn(ClientboundRespawnPacket packet, CallbackInfo callback) {
        CrewGravityClient.onServerTeleport();
    }
}
