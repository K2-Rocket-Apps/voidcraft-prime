package dev.voidcraft.adapter.fabric.gravity.mixin;

import dev.voidcraft.model.planet.PlanetGravity;
import dev.voidcraft.model.space.DimensionKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * ADR-0176 D6: a planet surface's gravity for living entities, applied the same way on the server and on the
 * player's own client (both run {@code travel} for the entity they control), so movement prediction agrees.
 *
 * <ul>
 *   <li>Gravity: {@code travel}'s 0.08 (and slow falling's 0.01) times the profile's factor.</li>
 *   <li>Jumps: the jump speed scaled so the apex meets the profile's cap (Luna 3 blocks, Mars 2).</li>
 *   <li>Falls: the fall distance times the factor, the damage an impact at that speed would do on Earth.</li>
 * </ul>
 *
 * <p>Off a planet surface every factor is 1 and nothing changes; {@code voidcraft:space} keeps its own
 * weightlessness (ADR-0107).
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityPlanetGravityMixin {

    private DimensionKey voidcraft$dimension() {
        ResourceLocation id = ((LivingEntity) (Object) this).level().dimension().location();
        return new DimensionKey(id.getNamespace(), id.getPath());
    }

    @ModifyVariable(method = "travel", at = @At("STORE"), ordinal = 0)
    private double voidcraft$planetGravity(double gravity) {
        return gravity * PlanetGravity.factor(voidcraft$dimension());
    }

    @Inject(method = "getJumpPower", at = @At("RETURN"), cancellable = true)
    private void voidcraft$planetJump(CallbackInfoReturnable<Float> callback) {
        double scale = PlanetGravity.jumpScale(voidcraft$dimension());
        if (scale != 1.0) {
            callback.setReturnValue((float) (callback.getReturnValueF() * scale));
        }
    }

    @ModifyVariable(method = "calculateFallDamage", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private float voidcraft$planetFall(float fallDistance) {
        return (float) (fallDistance * PlanetGravity.factor(voidcraft$dimension()));
    }
}
