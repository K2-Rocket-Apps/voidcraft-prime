package dev.voidcraft.adapter.vs.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.voidcraft.adapter.vs.VsShotPath;
import java.util.function.Predicate;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Everything thrown or cast: a ship under way does not step her walls over it ({@link VsShotPath}). */
@Mixin(ProjectileUtil.class)
abstract class ProjectileUtilShotPathMixin {

    @WrapOperation(method = "getHitResult", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;"
            + "clip(Lnet/minecraft/world/level/ClipContext;)Lnet/minecraft/world/phys/BlockHitResult;"))
    private static BlockHitResult voidcraft$meetHerWalls(Level level, ClipContext way, Operation<BlockHitResult> clip,
            Vec3 from, Entity shot, Predicate<Entity> hits, Vec3 step, Level same) {
        return VsShotPath.clip(level, way, shot, () -> clip.call(level, way));
    }
}
