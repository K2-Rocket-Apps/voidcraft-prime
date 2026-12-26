package dev.voidcraft.adapter.fabric.gravity.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.voidcraft.adapter.fabric.gravity.PlanetEntityGravity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.projectile.FishingHook;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** ADR-0176 D6: a planet surface's gravity for experience orbs and fishing hooks, which fall by 0.03 a tick. */
@Mixin({ExperienceOrb.class, FishingHook.class})
public abstract class DriftingEntityPlanetGravityMixin {

    @ModifyExpressionValue(method = "tick", at = @At(value = "CONSTANT", args = "doubleValue=-0.03"))
    private double voidcraft$planetGravity(double gravity) {
        return gravity * PlanetEntityGravity.factor(((Entity) (Object) this).level());
    }
}
