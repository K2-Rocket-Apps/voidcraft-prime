package dev.voidcraft.adapter.fabric.gravity.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.voidcraft.adapter.fabric.gravity.PlanetEntityGravity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.LlamaSpit;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** ADR-0176 D6: a planet surface's gravity for a llama's spit, which falls by 0.06 a tick. */
@Mixin(LlamaSpit.class)
public abstract class LlamaSpitPlanetGravityMixin {

    @ModifyExpressionValue(method = "tick",
            at = @At(value = "CONSTANT", args = "doubleValue=-0.05999999865889549"))
    private double voidcraft$planetGravity(double gravity) {
        return gravity * PlanetEntityGravity.factor(((Entity) (Object) this).level());
    }
}
