package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.appearance.AppearanceClientNetworking;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Forgets a chunk column's appearances when the chunk is forgotten, and every column on a respawn. A chunk that is
 * sent again needs nothing here: the server follows every chunk with a replacing snapshot of its column. That
 * snapshot is applied as it arrives even when Valkyrien Skies holds the chunk packet itself back until the ship it
 * belongs to is known, which is why nothing is forgotten when the chunk packet is finally handled.
 */
@Mixin(ClientPacketListener.class)
abstract class ClientPacketListenerAppearanceMixin {

    @Inject(method = "handleRespawn", at = @At("TAIL"))
    private void voidcraft$forgetOnRespawn(ClientboundRespawnPacket packet, CallbackInfo callback) {
        // A respawn or a dimension change makes a new client level, and the server sends every chunk again.
        AppearanceClientNetworking.forgetAll();
    }

    @Inject(method = "handleForgetLevelChunk", at = @At("TAIL"))
    private void voidcraft$forgetOnUnload(ClientboundForgetLevelChunkPacket packet, CallbackInfo callback) {
        AppearanceClientNetworking.forget(packet.getX(), packet.getZ());
    }
}
