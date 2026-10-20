package dev.voidcraft.adapter.fabric.client.mixin;

import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** The camera's own setters, for putting a seated pilot's chase pose back after the ship mount (ADR-0129 Am. 2). */
@Mixin(Camera.class)
public interface CameraAccessor {

    @Invoker("setPosition")
    void voidcraft$setPosition(double x, double y, double z);

    @Invoker("setRotation")
    void voidcraft$setRotation(float yRot, float xRot);

    @Accessor("detached")
    void voidcraft$setDetached(boolean detached);
}
