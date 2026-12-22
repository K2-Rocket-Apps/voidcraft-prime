package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Boreshot's core shaders (ADR-0171 Amendment 8), loaded with every other shader and again on every resource reload:
 * {@code warp_sky} draws the bore, {@code warp_smooth} softens its edges as it is laid over the stars, and
 * {@code warp_room} lights her rooms from it. One that a driver refuses is logged and left out: without the sky's the
 * bore is drawn plain, without either of the others it only loses what that one does.
 */
final class WarpShaders {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/warp-client");

    private static ShaderInstance sky;
    private static ShaderInstance smooth;
    private static ShaderInstance room;

    private WarpShaders() {
    }

    /** Registers the shaders with Fabric. Called once at client start. */
    static void register() {
        CoreShaderRegistrationCallback.EVENT.register(context -> {
            // The last reload's shaders are closed by this one, and buffers are made again when next needed.
            sky = null;
            smooth = null;
            room = null;
            WarpSkyPass.release();
            WarpRoomPass.release();
            load(context, "warp_sky", shader -> sky = shader);
            load(context, "warp_smooth", shader -> smooth = shader);
            load(context, "warp_room", shader -> room = shader);
        });
    }

    private static void load(CoreShaderRegistrationCallback.RegistrationContext context, String name,
            Consumer<ShaderInstance> loaded) {
        try {
            context.register(new ResourceLocation("voidcraft", name), DefaultVertexFormat.POSITION, loaded);
        } catch (Exception | LinkageError failure) {
            LOGGER.error("The warp's {} shader did not load; the warp is drawn without it", name, failure);
        }
    }

    /** @return the bore's shader, null when it did not load */
    static ShaderInstance sky() {
        return sky;
    }

    /** @return the smoothing shader, null when it did not load */
    static ShaderInstance smooth() {
        return smooth;
    }

    /** @return the room light's shader, null when it did not load */
    static ShaderInstance room() {
        return room;
    }
}
