package dev.voidcraft.adapter.vs.mixin;

import dev.voidcraft.adapter.vs.VsHeldCrew;
import dev.voidcraft.adapter.vs.VsShotPath;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** ADR-0079 Amendment 8: what a player in artificial gravity shoots or throws has the ship's velocity too. */
@Mixin(value = Projectile.class, priority = 1100)
abstract class ProjectileHeldCrewMixin extends Entity implements VsShotPath.Shot {

    @Unique
    private final VsShotPath voidcraft$path = new VsShotPath();

    private ProjectileHeldCrewMixin(EntityType<?> type, Level level) {
        super(type, level);
    }

    @Shadow
    private boolean hasBeenShot;

    @Shadow
    public abstract Entity getOwner();

    @Inject(method = "tick", at = @At("HEAD"))
    private void voidcraft$launchFromTheShip(CallbackInfo callback) {
        if (firstTick && !hasBeenShot && !level().isClientSide()) {
            VsHeldCrew.launched(getOwner(), this);
        }
    }

    @Override
    public VsShotPath voidcraft$path() {
        return voidcraft$path;
    }
}
