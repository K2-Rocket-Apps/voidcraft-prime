package dev.voidcraft.adapter.fabric.client.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * The two shader light directions {@code Lighting.setupLevel} writes in view space.
 *
 * <p>A level render sets them for its own camera, and nothing puts them back afterwards: the nested
 * viewscreen pass left them in the hull camera's view space, and the first-person hand, drawn after
 * it with those lights, flickered dark whenever a distant panel refreshed. {@code RenderSystem} has a
 * setter and no getter, so the pass reads them here to restore them exactly.
 */
@Mixin(RenderSystem.class)
public interface RenderSystemAccessor {

    @Accessor("shaderLightDirections")
    static Vector3f[] voidcraft$shaderLightDirections() {
        throw new AssertionError("replaced by the mixin accessor");
    }
}
