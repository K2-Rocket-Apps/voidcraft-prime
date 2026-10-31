package dev.voidcraft.adapter.fabric.appearance.mixin;

import dev.voidcraft.adapter.fabric.appearance.AppearanceService;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Sends a chunk column's appearances right behind the chunk itself, whenever a player starts watching it. Every
 * chunk a player is sent passes through here, a Valkyrien Skies ship's shipyard chunks included (its chunk watch
 * tasks call the same {@code ChunkMap.updateChunkTracking}), so a ship's restyled hull arrives with her blocks.
 */
@Mixin(ServerPlayer.class)
abstract class ServerPlayerTrackChunkMixin {

    @Inject(method = "trackChunk", at = @At("TAIL"))
    private void voidcraft$sendAppearances(ChunkPos chunkPos, Packet<?> packet, CallbackInfo callback) {
        AppearanceService.sendSnapshot((ServerPlayer) (Object) this, chunkPos);
    }
}
