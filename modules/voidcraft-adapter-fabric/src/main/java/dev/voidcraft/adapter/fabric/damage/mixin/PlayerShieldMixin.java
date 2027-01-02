package dev.voidcraft.adapter.fabric.damage.mixin;

import dev.voidcraft.adapter.fabric.personal.AegisServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(Player.class)
abstract class PlayerShieldMixin {
    @ModifyVariable(method = "actuallyHurt", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private float voidcraft$physical(float value, DamageSource source, float original) {
        return (Object) this instanceof ServerPlayer p ? AegisServer.physical(p, source, value) : value;
    }
}
