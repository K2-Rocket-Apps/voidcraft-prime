package dev.voidcraft.adapter.fabric.client.hud;

import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.hud.ViewPose;
import java.util.Optional;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * The seated Tactical view's {@link ViewPose}: the game's own camera, as the world was just rendered
 * with it.
 *
 * <p>The camera is already in world space — Valkyrien Skies carries a player standing on or seated in a
 * ship through the world and turns the camera with the hull itself — so the believed positions in the
 * Science report, which are world positions, project straight into it, and no ship frame is read
 * here. The one ship-frame question the view asks is how fast the eye is moving, and that goes
 * through {@link VsClientShipTransforms}, the only place a Valkyrien Skies type is named. Off a ship,
 * the eye moves as the player does.
 *
 * <p>The field of view is the player's own setting. The game narrows or widens it slightly for
 * sprinting and some effects; a seated player at a console is doing neither, so the overlay's marks
 * sit where the world renders them.
 */
public final class CameraViewPose {

    private static final double TICKS_PER_SECOND = 20.0;

    private CameraViewPose() {
    }

    /**
     * The view the world was just rendered from, projected onto a viewport.
     *
     * @param minecraft the client
     * @param width the viewport's width in scaled pixels
     * @param height the viewport's height in scaled pixels
     * @return the view, empty when there is no player or camera to take it from
     */
    public static Optional<ViewPose> of(Minecraft minecraft, int width, int height) {
        if (minecraft.player == null || minecraft.level == null || width <= 0 || height <= 0) {
            return Optional.empty();
        }
        Camera camera = minecraft.gameRenderer.getMainCamera();
        if (!camera.isInitialized()) {
            return Optional.empty();
        }
        Vec3 eye = camera.getPosition();
        Vector3f look = camera.getLookVector();
        Vector3f up = camera.getUpVector();
        ViewPose pose;
        try {
            pose = ViewPose.looking(eye.x, eye.y, eye.z, look.x(), look.y(), look.z(), up.x(), up.y(), up.z(),
                    minecraft.options.fov().get(), width, height);
        } catch (IllegalArgumentException degenerateCamera) {
            return Optional.empty();
        }
        Optional<Vector3d> carried = VsClientShipTransforms.shipCarrying(minecraft.player)
                .flatMap(ship -> VsClientShipTransforms.worldVelocityAt(minecraft.level, ship, eye.x, eye.y, eye.z));
        if (carried.isPresent()) {
            Vector3d velocity = carried.get();
            return Optional.of(pose.withObserverVelocity(velocity.x, velocity.y, velocity.z));
        }
        Vec3 own = minecraft.player.getDeltaMovement();
        return Optional.of(pose.withObserverVelocity(
                own.x * TICKS_PER_SECOND, own.y * TICKS_PER_SECOND, own.z * TICKS_PER_SECOND));
    }
}
