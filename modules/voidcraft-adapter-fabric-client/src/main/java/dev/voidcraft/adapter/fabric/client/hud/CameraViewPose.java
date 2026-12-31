package dev.voidcraft.adapter.fabric.client.hud;

import dev.voidcraft.adapter.fabric.client.render.PlayerViewFov;
import dev.voidcraft.adapter.fabric.client.ship.ClientShipEngine;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.client.hud.ViewPose;
import java.util.Optional;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.material.FogType;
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
 * through {@link ClientShipEngine}, so this names no type of the engine's. Off a ship,
 * the eye moves as the player does.
 *
 * <p>The field of view is the one the world was rendered with this frame, read as
 * {@code GameRenderer.getFov} returned it ({@link PlayerViewFov}): the player's own setting, the eased
 * field-of-view modifier, the underwater narrowing and the Tactical view's zoom, all included. So the
 * marks sit where the world is drawn even while the modifier eases, and at every magnification.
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
                    renderedFovDegrees(minecraft, camera), width, height);
        } catch (IllegalArgumentException degenerateCamera) {
            return Optional.empty();
        }
        Optional<Vector3d> carried = ClientShips.engine().shipCarrying(minecraft.player)
                .flatMap(ship -> ClientShips.engine().worldVelocityAt(minecraft.level, ship, eye.x, eye.y, eye.z));
        if (carried.isPresent()) {
            Vector3d velocity = carried.get();
            return Optional.of(pose.withObserverVelocity(velocity.x, velocity.y, velocity.z));
        }
        // Off a ship, the eye moves as the player did over the last tick. Position, not the stored motion:
        // a player standing still carries a small downward motion from gravity that never moves them.
        var player = minecraft.player;
        return Optional.of(pose.withObserverVelocity((player.getX() - player.xo) * TICKS_PER_SECOND,
                (player.getY() - player.yo) * TICKS_PER_SECOND, (player.getZ() - player.zo) * TICKS_PER_SECOND));
    }

    /**
     * The vertical field of view the world was just rendered with, as {@code GameRenderer.getFov} decides
     * it (the panorama and death-spin cases aside, which never happen at a console).
     *
     * @param minecraft the client
     * @param camera the main camera
     * @return degrees
     */
    static double renderedFovDegrees(Minecraft minecraft, Camera camera) {
        // The number the world was actually projected with this frame, zoom included, read as
        // GameRenderer.getFov returned it (PlayerViewFov). The reconstruction below is only the fallback
        // for a frame before the first world render.
        double rendered = PlayerViewFov.lastWorldFovDegrees();
        if (rendered > 0.0 && rendered < 180.0) {
            return rendered;
        }
        double fov = minecraft.options.fov().get();
        if (minecraft.getCameraEntity() instanceof AbstractClientPlayer player) {
            fov *= Mth.clamp(player.getFieldOfViewModifier(), MINIMUM_MODIFIER, MAXIMUM_MODIFIER);
        }
        FogType fluid = camera.getFluidInCamera();
        if (fluid == FogType.WATER || fluid == FogType.LAVA) {
            fov *= Mth.lerp(minecraft.options.fovEffectScale().get(), 1.0, IMMERSED_NARROWING);
        }
        return Mth.clamp(fov, 1.0, 179.0);
    }

    /** The game's own clamp on the eased modifier ({@code GameRenderer.tickFov}). */
    private static final float MINIMUM_MODIFIER = 0.1F;
    private static final float MAXIMUM_MODIFIER = 1.5F;

    /** How much the view narrows under water or in lava at full field-of-view effects. */
    private static final double IMMERSED_NARROWING = 6.0 / 7.0;
}
