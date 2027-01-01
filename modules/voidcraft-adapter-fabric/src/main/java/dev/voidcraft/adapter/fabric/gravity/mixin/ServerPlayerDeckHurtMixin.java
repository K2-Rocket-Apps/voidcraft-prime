package dev.voidcraft.adapter.fabric.gravity.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.voidcraft.adapter.fabric.gravity.DeckFrame;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import org.spongepowered.asm.mixin.Mixin;

/** A player a block of a ship's hurts is hurt, and dies, where they are in the world ({@link DeckFrame#outside}). */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerDeckHurtMixin {

    @WrapMethod(method = "hurt")
    private boolean voidcraft$hurtWhereTheyAre(DamageSource source, float amount, Operation<Boolean> hurt) {
        return DeckFrame.outside((ServerPlayer) (Object) this, () -> hurt.call(source, amount));
    }
}
