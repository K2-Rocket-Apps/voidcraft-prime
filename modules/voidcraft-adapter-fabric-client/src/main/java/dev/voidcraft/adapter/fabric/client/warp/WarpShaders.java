package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The warp's own per-pixel shaders (the bridge demo Movie's, ported to Minecraft 1.20.1's GLSL 150 core shaders): the
 * bubble wall, warp space, the strings, the trails and lights, the pass that blooms them, and the light on her hull and
 * the lens over the picture ({@link WarpLight}). Each is loaded on its
 * own; one that fails to compile, or fails when drawn, is dropped until the next resource reload and its part of the
 * warp is drawn by the CPU look in {@link MovieWarp} instead. {@code -Dvoidcraft.warp.shaders=off} turns them all off.
 */
final class WarpShaders {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/warp-shaders");
    static final boolean ON = !"off".equalsIgnoreCase(System.getProperty("voidcraft.warp.shaders"));

    static volatile ShaderInstance wall;
    static volatile ShaderInstance sky;
    static volatile ShaderInstance net;
    static volatile ShaderInstance line;
    static volatile ShaderInstance dot;
    static volatile ShaderInstance post;
    static volatile ShaderInstance hull;
    static volatile ShaderInstance lens;

    private WarpShaders() {
    }

    /** Registers the shaders with Fabric's core-shader loading. Called once at client start. */
    static void register() {
        if (!ON) {
            return;
        }
        CoreShaderRegistrationCallback.EVENT.register(context -> {
            wall = null;
            sky = null;
            net = null;
            line = null;
            dot = null;
            post = null;
            hull = null;
            lens = null;
            WarpGpu.reloaded();
            load(context, "warp_wall", DefaultVertexFormat.POSITION, s -> wall = s);
            load(context, "warp_sky", DefaultVertexFormat.POSITION, s -> sky = s);
            load(context, "warp_net", DefaultVertexFormat.POSITION_TEX, s -> net = s);
            load(context, "warp_line", DefaultVertexFormat.POSITION_COLOR_TEX, s -> line = s);
            load(context, "warp_dot", DefaultVertexFormat.POSITION_COLOR_TEX, s -> dot = s);
            load(context, "warp_post", DefaultVertexFormat.POSITION, s -> post = s);
            load(context, "warp_hull", DefaultVertexFormat.POSITION, s -> hull = s);
            load(context, "warp_lens", DefaultVertexFormat.POSITION, s -> lens = s);
        });
    }

    private static void load(CoreShaderRegistrationCallback.RegistrationContext context, String name,
            VertexFormat format, Consumer<ShaderInstance> loaded) {
        try {
            context.register(new ResourceLocation("voidcraft", name), format, loaded);
        } catch (Exception | LinkageError failure) {
            LOGGER.error("Warp shader {} unavailable; that part of the warp uses the CPU look", name, failure);
        }
    }

    /** Drops a shader that failed when drawn, until the next reload. */
    static void failed(ShaderInstance shader, Throwable failure) {
        if (shader == null) {
            return;
        }
        LOGGER.error("Warp shader {} failed when drawn; using the CPU look until reload", shader.getName(), failure);
        if (wall == shader) {
            wall = null;
        }
        if (sky == shader) {
            sky = null;
        }
        if (net == shader) {
            net = null;
        }
        if (line == shader) {
            line = null;
        }
        if (dot == shader) {
            dot = null;
        }
        if (post == shader) {
            post = null;
        }
        if (hull == shader) {
            hull = null;
        }
        if (lens == shader) {
            lens = null;
        }
    }
}
