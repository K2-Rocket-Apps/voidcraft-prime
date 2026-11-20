package dev.voidcraft.adapter.fabric.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityPicking;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Only the held player's getters during GameRenderer.pick use the camera ray. VS's own originalCrosshairTarget
 * calculation reads the same getters, so its ship-local placement hit stays paired with the displayed world hit.
 * Apply after VS's mounted/dragged eye injections so their early returns are covered too.
 */
@Mixin(value = Entity.class, priority = 900)
public abstract class EntityGravityPickingMixin {

    @ModifyReturnValue(method = "getEyePosition(F)Lnet/minecraft/world/phys/Vec3;", at = @At("RETURN"))
    private Vec3 voidcraft$pickEye(Vec3 original) {
        return CrewGravityPicking.eye(this, original);
    }

    @ModifyReturnValue(method = "getViewVector", at = @At("RETURN"))
    private Vec3 voidcraft$pickLook(Vec3 original) {
        return CrewGravityPicking.look(this, original);
    }

    @ModifyReturnValue(method = "getBoundingBox", at = @At("RETURN"))
    private AABB voidcraft$pickBounds(AABB original) {
        return CrewGravityPicking.bounds(this, original);
    }
}
