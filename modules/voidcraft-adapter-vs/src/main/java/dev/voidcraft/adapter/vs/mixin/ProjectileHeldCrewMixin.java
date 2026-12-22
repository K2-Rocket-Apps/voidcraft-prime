package dev.voidcraft.adapter.vs.mixin;

import dev.voidcraft.adapter.vs.VsHeldCrew;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** ADR-0079 Amendment 6: what a player in artificial gravity shoots or throws has the ship's velocity too. */
@Mixin(value = Projectile.class, priority = 1100)
abstract class ProjectileHeldCrewMixin extends Entity {

    private ProjectileHeldCrewMixin(EntityType<?> type, Level level) {
        super(type, level);
    }

    @Shadow
    public abstract Entity getOwner();

    @Inject(method = "tick", at = @At("HEAD"))
    private void voidcraft$launchFromTheShip(CallbackInfo callback) {
        if (firstTick && !level().isClientSide()) {
            VsHeldCrew.launched(getOwner(), this);
        }
    }
}
