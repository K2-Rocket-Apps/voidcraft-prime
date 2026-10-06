package dev.voidcraft.adapter.fabric.space.mixin;

import dev.voidcraft.adapter.fabric.space.SpaceWeightless;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0107 D6: every velocity the server sends a player goes out here, when the entity is marked
 * hurt — knockback, explosions, ADR-0035's decompression push, and the drift check's own rewind. For a
 * weightless player that velocity is a legitimate new line, and the drift check is told so.
 */
@Mixin(ServerEntity.class)
public abstract class ServerEntityImpulseMixin {

    @Shadow
    @Final
    private Entity entity;

    @Inject(method = "sendChanges", at = @At("HEAD"))
    private void voidcraft$noteImpulse(CallbackInfo callback) {
        if (entity.hurtMarked && entity instanceof ServerPlayer player) {
            SpaceWeightless.noteImpulse(player, player.getDeltaMovement());
        }
    }
}
