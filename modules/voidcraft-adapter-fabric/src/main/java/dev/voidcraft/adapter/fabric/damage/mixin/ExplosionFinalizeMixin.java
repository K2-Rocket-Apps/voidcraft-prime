package dev.voidcraft.adapter.fabric.damage.mixin;

import dev.voidcraft.adapter.fabric.damage.VanillaExplosionIngressBridge;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Explosion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Removes active-ship hull cells from Minecraft's direct explosion mutation list before it runs.
 */
@Mixin(Explosion.class)
abstract class ExplosionFinalizeMixin {

    @Inject(method = "finalizeExplosion", at = @At("HEAD"))
    private void voidcraft$interceptShipDamage(boolean spawnParticles, CallbackInfo callback) {
        ExplosionAccessor access = (ExplosionAccessor) this;
        if (access.voidcraft$level() instanceof ServerLevel level) {
            Explosion explosion = (Explosion) (Object) this;
            // Minecraft already decided this interaction is visual/entity-only. Its toBlow list
            // may still be populated, but finalizeExplosion will not mutate it, so we must not
            // reinterpret it as a block-damaging Voidcraft blast.
            if (!explosion.interactsWithBlocks()) {
                return;
            }
            // Issue #314: a match's arena keeps its world blocks whoever set the blast off outside it.
            dev.voidcraft.adapter.fabric.match.MatchBlockGuard.spare(level, explosion.getToBlow());
            VanillaExplosionIngressBridge.intercept(
                    level,
                    explosion.getDirectSourceEntity(),
                    access.voidcraft$x(),
                    access.voidcraft$y(),
                    access.voidcraft$z(),
                    access.voidcraft$radius(),
                    explosion.getToBlow());
        }
    }
}
