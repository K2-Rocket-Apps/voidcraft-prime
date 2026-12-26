package dev.voidcraft.adapter.vs.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.voidcraft.adapter.vs.VsShotPath;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Arrows and tridents: a ship under way does not step her walls over them ({@link VsShotPath}). */
@Mixin(AbstractArrow.class)
abstract class AbstractArrowShotPathMixin {

    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;"
            + "clip(Lnet/minecraft/world/level/ClipContext;)Lnet/minecraft/world/phys/BlockHitResult;"))
    private BlockHitResult voidcraft$meetHerWalls(Level level, ClipContext way, Operation<BlockHitResult> clip) {
        return VsShotPath.clip(level, way, (Entity) (Object) this, () -> clip.call(level, way));
    }
}
