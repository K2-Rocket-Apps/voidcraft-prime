package dev.voidcraft.adapter.vs.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.voidcraft.adapter.vs.client.camera.FarPlane;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Keeps the view's end where the frustum still works when a loaded ship is at warp ({@link FarPlane}). Applied after
 * Valkyrien Skies' own change to the same method, which has the default priority, so that it has the last word.
 */
@Mixin(value = GameRenderer.class, priority = 1100)
public abstract class GameRendererFarPlaneMixin {

    @ModifyReturnValue(method = "getDepthFar", at = @At("RETURN"))
    private float voidcraft$endTheViewSomewhere(float far) {
        return FarPlane.within(far);
    }
}
