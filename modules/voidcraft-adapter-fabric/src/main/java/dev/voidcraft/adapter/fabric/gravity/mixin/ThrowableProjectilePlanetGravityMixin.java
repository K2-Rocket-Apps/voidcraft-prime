package dev.voidcraft.adapter.fabric.gravity.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.voidcraft.adapter.fabric.gravity.PlanetEntityGravity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.ThrowableProjectile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * ADR-0176 D6: a planet surface's gravity for everything thrown (snowballs, eggs, pearls, potions, experience
 * bottles). Each names its own pull, so the answer is scaled where {@code tick} reads it and no kind is missed.
 */
@Mixin(ThrowableProjectile.class)
public abstract class ThrowableProjectilePlanetGravityMixin {

    @ModifyExpressionValue(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/projectile/ThrowableProjectile;getGravity()F"))
    private float voidcraft$planetGravity(float gravity) {
        return (float) (gravity * PlanetEntityGravity.factor(((Entity) (Object) this).level()));
    }
}
