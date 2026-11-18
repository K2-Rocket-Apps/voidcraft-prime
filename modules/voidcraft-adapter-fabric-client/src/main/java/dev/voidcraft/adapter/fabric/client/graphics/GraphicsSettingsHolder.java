package dev.voidcraft.adapter.fabric.client.graphics;

import dev.voidcraft.adapter.fabric.client.space.SpaceVisualSettings;
import dev.voidcraft.client.graphics.EffectiveGraphicsProfile;
import dev.voidcraft.client.graphics.GraphicsProfile;
import dev.voidcraft.client.graphics.GraphicsResourceReloads;
import dev.voidcraft.client.graphics.GraphicsSettings;
import dev.voidcraft.client.graphics.GraphicsSettingsService;
import java.io.IOException;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Fabric adapter for the client-local graphics settings service. */
public final class GraphicsSettingsHolder {
    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/graphics");
    private static GraphicsSettingsService service;
    private static final GraphicsResourceReloads VIEW_RELOADS = new GraphicsResourceReloads();
    private static final GraphicsResourceReloads HOLO_RELOADS = new GraphicsResourceReloads();
    private static volatile EffectiveGraphicsProfile effective = EffectiveGraphicsProfile.resolve(
            GraphicsSettings.defaults().profile(), true, true, false);
    private static GraphicsProfile resolvedProfile;
    private static boolean resolvedShader;
    private static int maxTextureSize = 1280;
    private static boolean textureLimitMeasured;

    private GraphicsSettingsHolder() { }

    public static void load() {
        service = new GraphicsSettingsService(FabricLoader.getInstance().getConfigDir().resolve(
                "voidcraft-graphics.json"), failure -> LOGGER.warn("could not save graphics settings", failure));
        // Remain conservative until Iris is initialized and the first client tick samples it.
        resolvedProfile = null;
        textureLimitMeasured = false;
        maxTextureSize = 1280;
        effective = EffectiveGraphicsProfile.resolve(service.get().profile(),
                SpaceVisualSettings.motesPropertyEnabled(), SpaceVisualSettings.sunlightPropertyEnabled(), true);
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(
                client -> refresh());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            try {
                service.close();
            } catch (IOException failure) {
                LOGGER.warn("could not finish saving graphics settings", failure);
            }
        });
    }

    public static GraphicsSettings get() { return service == null ? GraphicsSettings.defaults() : service.get(); }

    public static boolean saveFailed() { return service != null && service.lastFailure().isPresent(); }

    public static boolean isSaving() { return service != null && service.isSaving(); }

    public static EffectiveGraphicsProfile effective() { return effective; }

    public static GraphicsResourceReloads viewReloads() { return VIEW_RELOADS; }

    public static GraphicsResourceReloads hologramReloads() { return HOLO_RELOADS; }

    public static void set(GraphicsSettings updated) {
        if (!net.minecraft.client.Minecraft.getInstance().isSameThread()) {
            throw new IllegalStateException("graphics settings must be changed on the client thread");
        }
        GraphicsProfile previous = get().profile();
        GraphicsProfile next = updated.profile();
        if (previous.viewscreenWidth() != next.viewscreenWidth()
                || previous.viewscreenHeight() != next.viewscreenHeight()
                || previous.targets().coveragePercent() != next.targets().coveragePercent()) {
            VIEW_RELOADS.changed();
        }
        if (previous.targets().hologramPixelsPerMetre() != next.targets().hologramPixelsPerMetre()) {
            HOLO_RELOADS.changed();
        }
        service.set(updated);
        refresh();
    }

    private static void refresh() {
        if (!textureLimitMeasured) {
            int reported = Math.min(org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL11.GL_MAX_TEXTURE_SIZE),
                    org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL30.GL_MAX_RENDERBUFFER_SIZE));
            LOGGER.info("viewscreen GPU texture/framebuffer dimension limit: {} pixels", reported);
            if (reported >= 512) {
                maxTextureSize = reported;
            }
            textureLimitMeasured = true;
        }
        GraphicsProfile profile = get().profile();
        boolean shader = SpaceVisualSettings.shaderPackActive();
        if (profile != resolvedProfile || shader != resolvedShader) {
            effective = EffectiveGraphicsProfile.resolve(profile, SpaceVisualSettings.motesPropertyEnabled(),
                    SpaceVisualSettings.sunlightPropertyEnabled(), shader, maxTextureSize);
            resolvedProfile = profile;
            resolvedShader = shader;
        }
    }
}
