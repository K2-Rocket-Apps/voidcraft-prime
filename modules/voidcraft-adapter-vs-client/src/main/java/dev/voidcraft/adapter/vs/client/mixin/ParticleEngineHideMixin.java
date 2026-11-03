package dev.voidcraft.adapter.vs.client.mixin;

import dev.voidcraft.adapter.vs.client.defense.VsShipHide;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0148 D11: a block broken or being struck on a camouflaged or cloaked ship throws no particles a player outside
 * her could see: the break and crack particles would draw her outline where she stands. Nor does anything else on or
 * in her: the sprint dust and potion swirls of her crew, the smoke of her blocks.
 */
@Mixin(ParticleEngine.class)
public abstract class ParticleEngineHideMixin {

    @Inject(method = "destroy", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noBreakParticlesOffStealthedShip(BlockPos pos, BlockState state, CallbackInfo callback) {
        if (VsShipHide.hidesBlock(Minecraft.getInstance().level, pos)) {
            callback.cancel();
        }
    }

    @Inject(method = "crack", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noCrackParticlesOffStealthedShip(BlockPos pos, Direction side, CallbackInfo callback) {
        if (VsShipHide.hidesBlock(Minecraft.getInstance().level, pos)) {
            callback.cancel();
        }
    }

    @Inject(method = "add(Lnet/minecraft/client/particle/Particle;)V", at = @At("HEAD"), cancellable = true)
    private void voidcraft$noParticleOnStealthedShip(Particle particle, CallbackInfo callback) {
        if (particle == null) {
            return;
        }
        var centre = particle.getBoundingBox().getCenter();
        if (VsShipHide.hidesPoint(Minecraft.getInstance().level, centre.x, centre.y, centre.z)) {
            callback.cancel();
        }
    }
}
