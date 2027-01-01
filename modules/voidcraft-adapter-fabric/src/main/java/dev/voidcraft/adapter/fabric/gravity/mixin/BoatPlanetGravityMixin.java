package dev.voidcraft.adapter.fabric.gravity.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.voidcraft.adapter.fabric.gravity.PlanetEntityGravity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.Boat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * ADR-0176 D6: a planet surface's gravity for boats. Water holds a boat up by as much as gravity pulls it down, so
 * its lift is scaled with it: a boat floats exactly as deep as on Earth.
 */
@Mixin(Boat.class)
public abstract class BoatPlanetGravityMixin {

    @ModifyExpressionValue(method = "floatBoat", at = {
            @At(value = "CONSTANT", args = "doubleValue=-0.03999999910593033"),
            @At(value = "CONSTANT", args = "doubleValue=0.06153846016296973")})
    private double voidcraft$planetGravity(double gravity) {
        return gravity * PlanetEntityGravity.factor(((Entity) (Object) this).level());
    }
}
