package dev.voidcraft.adapter.fabric.gravity.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.voidcraft.adapter.fabric.gravity.PlanetEntityGravity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.projectile.ShulkerBullet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * ADR-0176 D6: a planet surface pulls dropped items, falling blocks, lit TNT and spent shulker bullets by its own
 * gravity. Each takes 0.04 blocks a tick off its vertical speed in {@code tick}; a planet scales that number, on the
 * server and on the client that predicts the same fall.
 */
@Mixin({ItemEntity.class, FallingBlockEntity.class, PrimedTnt.class, ShulkerBullet.class})
public abstract class FallingEntityPlanetGravityMixin {

    @ModifyExpressionValue(method = "tick", at = @At(value = "CONSTANT", args = "doubleValue=-0.04"))
    private double voidcraft$planetGravity(double gravity) {
        return gravity * PlanetEntityGravity.factor(((Entity) (Object) this).level());
    }
}
