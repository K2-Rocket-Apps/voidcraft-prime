package dev.voidcraft.adapter.fabric.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityClient;
import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityPicking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Runs both Minecraft's displayed pick and VS's cached placement pick from the held render camera. */
@Mixin(GameRenderer.class)
public abstract class GameRendererGravityPickingMixin {

    @Shadow
    @Final
    private Minecraft minecraft;

    @WrapMethod(method = "pick")
    private void voidcraft$pickFromTheHeldCamera(float partialTick, Operation<Void> original) {
        Entity entity = minecraft.getCameraEntity();
        if (!minecraft.options.getCameraType().isFirstPerson()) {
            original.call(partialTick);
            return;
        }
        var camera = CrewGravityClient.heldCamera(entity, partialTick);
        if (camera.isEmpty()) {
            original.call(partialTick);
            return;
        }
        var pose = camera.get();
        // The entity's box is based on its current world position, not its interpolated eye getter.
        var tickEye = entity.position().add(0, entity.getEyeHeight(), 0);
        try (var ignored = CrewGravityPicking.enter(entity, pose.eye(), pose.rotation(), tickEye)) {
            original.call(partialTick);
        }
    }
}
