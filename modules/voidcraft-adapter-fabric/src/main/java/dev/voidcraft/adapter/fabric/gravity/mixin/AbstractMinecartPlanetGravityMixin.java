package dev.voidcraft.adapter.fabric.gravity.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.voidcraft.adapter.fabric.gravity.PlanetEntityGravity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** ADR-0176 D6: a planet surface's gravity for minecarts, in the open and in water. */
@Mixin(AbstractMinecart.class)
public abstract class AbstractMinecartPlanetGravityMixin {

    @ModifyExpressionValue(method = "tick", at = {
            @At(value = "CONSTANT", args = "doubleValue=-0.04"),
            @At(value = "CONSTANT", args = "doubleValue=-0.005")})
    private double voidcraft$planetGravity(double gravity) {
        return gravity * PlanetEntityGravity.factor(((Entity) (Object) this).level());
    }
}
