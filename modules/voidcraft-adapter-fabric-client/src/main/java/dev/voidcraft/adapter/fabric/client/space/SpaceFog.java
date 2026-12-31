package dev.voidcraft.adapter.fabric.client.space;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.voidcraft.adapter.fabric.client.warp.WarpCamera;
import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import net.minecraft.client.Camera;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.material.FogType;

/**
 * Space has no haze. Minecraft fades the world to its fog's colour at the render distance, to hide where the loaded
 * land ends; in space that colour is black, so a ship farther off than that was drawn whole and painted black, with
 * only her lit windows and the warp's rim light left of her (live finding, 2026-12-29: the Warp camera's farther
 * shots).
 *
 * <p>What a player is meant not to see through stays: blindness, darkness, a fluid, and a boss's or a biome's thick
 * fog.
 */
public final class SpaceFog {

    /** Farther than anything is drawn, metres. */
    private static final float CLEAR = 1.0e9f;

    private SpaceFog() {
    }

    /**
     * Puts the world's fog past everything, in space and wherever the Warp camera is out.
     *
     * @param camera the camera the world is drawn from
     * @param thickFog whether the world asks for thick fog here
     */
    public static void clear(Camera camera, boolean thickFog) {
        var entity = camera.getEntity();
        if (entity == null) {
            return;
        }
        boolean blinded = entity instanceof LivingEntity living
                && (living.hasEffect(MobEffects.BLINDNESS) || living.hasEffect(MobEffects.DARKNESS));
        if (clears(entity.level().dimension().equals(SpaceDimension.LEVEL), WarpCamera.on(), thickFog, blinded,
                camera.getFluidInCamera() != FogType.NONE)) {
            RenderSystem.setShaderFogStart(CLEAR);
            RenderSystem.setShaderFogEnd(CLEAR * 2);
        }
    }

    /** @return whether the fog goes: in space or from the Warp camera, unless something else is why it is there */
    static boolean clears(boolean space, boolean warpCamera, boolean thickFog, boolean blinded, boolean inFluid) {
        return (space || warpCamera) && !thickFog && !blinded && !inFluid;
    }
}
