package dev.voidcraft.adapter.fabric.client.gravity;

import dev.voidcraft.adapter.fabric.client.bridge.HelmFlightView;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import java.util.Optional;

/** Render-thread scope for the local F5 avatar. Inventory previews and secondary cameras never enter it. */
public final class CrewGravityAvatar {

    private static CrewGravityClient.AvatarPose current;
    private static Entity currentEntity;

    private CrewGravityAvatar() {
    }

    /** @return the pose only inside this avatar's world draw, or null for every other renderer invocation */
    public static CrewGravityClient.AvatarPose current(Entity entity) {
        return entity == currentEntity ? current : null;
    }

    /** The same selected pose for world-space equipment effects drawn outside the model's bounded stack. */
    public static Optional<CrewGravityClient.AvatarPose> pose(Entity entity, float partialTick) {
        if (!CrewGravityClient.holds(entity)) {
            return Optional.empty();
        }
        return !RenderPass.secondary() && !HelmFlightView.chasing()
                && Minecraft.getInstance().gameRenderer.getMainCamera().isDetached()
                ? CrewGravityClient.avatar(entity, partialTick) : Optional.empty();
    }

    /** Runs the ordinary dispatcher with a bounded model-only scope; restores it even if rendering throws. */
    public static void draw(Entity entity, float partialTick, Runnable draw) {
        CrewGravityClient.AvatarPose before = current;
        Entity beforeEntity = currentEntity;
        currentEntity = entity;
        current = pose(entity, partialTick).orElse(null);
        try {
            draw.run();
        } finally {
            current = before;
            currentEntity = beforeEntity;
        }
    }
}
