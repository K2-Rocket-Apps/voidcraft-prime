package dev.voidcraft.adapter.fabric.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.voidcraft.client.presentation.FarPlane;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Keeps the far plane where the game can still tell what is in view (ADR-0171 Amendment 8). Valkyrien Skies returns the
 * distance of the furthest ship the client holds; this runs after it, by its later priority, and names nothing of it.
 */
@Mixin(value = GameRenderer.class, priority = 1100)
public abstract class GameRendererFarPlaneMixin {

    @ModifyReturnValue(method = "getDepthFar", at = @At("RETURN"))
    private float voidcraft$farPlane(float wanted) {
        return FarPlane.believed(wanted);
    }
}
