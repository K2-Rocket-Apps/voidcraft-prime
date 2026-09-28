package dev.voidcraft.adapter.fabric.client.mixin;

import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityClient;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ADR-0079: a held player's first-person camera stands on the deck. Its eye is on the ship's up
 * from their feet, and its angles are their look in the ship's frame; its world orientation is the
 * ship's rotation composed with that look. This is the composition Valkyrien Skies itself uses for
 * a player mounted on a ship, applied to a player standing in a field.
 */
@Mixin(Camera.class)
public abstract class CameraGravityMixin {

    @Shadow
    private float xRot;
    @Shadow
    private float yRot;
    @Shadow
    @Final
    private Quaternionf rotation;
    @Shadow
    @Final
    private Vector3f forwards;
    @Shadow
    @Final
    private Vector3f up;
    @Shadow
    @Final
    private Vector3f left;

    @Shadow
    protected abstract void setPosition(double x, double y, double z);

    @Inject(method = "setup", at = @At("TAIL"))
    private void voidcraft$standOnTheDeck(BlockGetter level, Entity entity, boolean detached, boolean mirrored,
            float partialTick, CallbackInfo callback) {
        CrewGravityClient.camera(entity, partialTick, detached).ifPresent(pose -> {
            setPosition(pose.eye().x(), pose.eye().y(), pose.eye().z());
            xRot = pose.localPitch();
            yRot = pose.localYaw();
            Quaterniond world = pose.rotation();
            rotation.set((float) world.x(), (float) world.y(), (float) world.z(), (float) world.w());
            forwards.set(0.0f, 0.0f, 1.0f);
            rotation.transform(forwards);
            up.set(0.0f, 1.0f, 0.0f);
            rotation.transform(up);
            left.set(1.0f, 0.0f, 0.0f);
            rotation.transform(left);
        });
    }
}
