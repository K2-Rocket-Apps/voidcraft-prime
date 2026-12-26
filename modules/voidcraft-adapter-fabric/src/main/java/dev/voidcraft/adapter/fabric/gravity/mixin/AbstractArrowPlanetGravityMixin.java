package dev.voidcraft.adapter.fabric.gravity.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.voidcraft.adapter.fabric.gravity.PlanetEntityGravity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** ADR-0176 D6: a planet surface's gravity for arrows and tridents, which fall by 0.05 a tick. */
@Mixin(AbstractArrow.class)
public abstract class AbstractArrowPlanetGravityMixin {

    @ModifyExpressionValue(method = "tick",
            at = @At(value = "CONSTANT", args = "doubleValue=0.05000000074505806"))
    private double voidcraft$planetGravity(double gravity) {
        return gravity * PlanetEntityGravity.factor(((Entity) (Object) this).level());
    }
}
