package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.render.CoreShaders;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The warp's own per-pixel shaders (the bridge demo Movie's, ported to Minecraft 1.20.1's GLSL 150 core shaders): the
 * bubble wall, warp space, the strings, the trails and lights, the pass that blooms them, and the light on her hull and
 * the lens over the picture ({@link WarpLight}); and transwarp's tunnel, holes and blocks
 * ({@link TranswarpSky}). Each is loaded on its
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
    static volatile ShaderInstance tunnel;
    static volatile ShaderInstance hole;
    static volatile ShaderInstance blocks;
    static volatile ShaderInstance cut;
    static volatile ShaderInstance water;
    static volatile ShaderInstance splash;
    static volatile ShaderInstance skin;
    static volatile ShaderInstance stream;
    static volatile ShaderInstance model;
    static volatile ShaderInstance lay;
    static volatile ShaderInstance storm;
    static volatile ShaderInstance buckled;
    static volatile ShaderInstance rapids;
    static volatile ShaderInstance struck;
    static volatile ShaderInstance breach;
    static volatile ShaderInstance soak;
    static volatile ShaderInstance bored;

    private WarpShaders() {
    }

    /** Registers the shaders with Fabric's core-shader loading. Called once at client start. */
    static void register() {
        if (!ON) {
            return;
        }
        CoreShaders.register(context -> {
            wall = null;
            sky = null;
            net = null;
            line = null;
            dot = null;
            post = null;
            hull = null;
            lens = null;
            tunnel = null;
            hole = null;
            blocks = null;
            cut = null;
            water = null;
            splash = null;
            skin = null;
            stream = null;
            model = null;
            lay = null;
            storm = null;
            buckled = null;
            rapids = null;
            struck = null;
            breach = null;
            soak = null;
            bored = null;
            WarpGpu.reloaded();
            load(context, "warp_storm", DefaultVertexFormat.POSITION, s -> storm = s);
            load(context, "warp_tunnel_buckled", DefaultVertexFormat.POSITION, s -> buckled = s);
            load(context, "warp_rapids", DefaultVertexFormat.POSITION, s -> rapids = s);
            load(context, "warp_wall_struck", DefaultVertexFormat.POSITION, s -> struck = s);
            load(context, "warp_breach", DefaultVertexFormat.POSITION, s -> breach = s);
            load(context, "warp_soak", DefaultVertexFormat.POSITION, s -> soak = s);
            load(context, "warp_tunnel_bored", DefaultVertexFormat.POSITION, s -> bored = s);
            load(context, "warp_model", DefaultVertexFormat.POSITION_TEX_COLOR_NORMAL, s -> model = s);
            load(context, "warp_lay", DefaultVertexFormat.POSITION, s -> lay = s);
            load(context, "warp_water", DefaultVertexFormat.POSITION, s -> water = s);
            load(context, "warp_splash", DefaultVertexFormat.POSITION, s -> splash = s);
            load(context, "warp_skin", DefaultVertexFormat.POSITION, s -> skin = s);
            load(context, "warp_stream", DefaultVertexFormat.POSITION, s -> stream = s);
            load(context, "warp_wall", DefaultVertexFormat.POSITION, s -> wall = s);
            load(context, "warp_sky", DefaultVertexFormat.POSITION, s -> sky = s);
            load(context, "warp_net", DefaultVertexFormat.POSITION_TEX, s -> net = s);
            load(context, "warp_line", DefaultVertexFormat.POSITION_COLOR_TEX, s -> line = s);
            load(context, "warp_dot", DefaultVertexFormat.POSITION_COLOR_TEX, s -> dot = s);
            load(context, "warp_post", DefaultVertexFormat.POSITION, s -> post = s);
            load(context, "warp_hull", DefaultVertexFormat.POSITION, s -> hull = s);
            load(context, "warp_lens", DefaultVertexFormat.POSITION, s -> lens = s);
            load(context, "warp_tunnel", DefaultVertexFormat.POSITION, s -> tunnel = s);
            load(context, "warp_hole", DefaultVertexFormat.POSITION, s -> hole = s);
            load(context, "warp_blocks", DefaultVertexFormat.POSITION_TEX_COLOR_NORMAL, s -> blocks = s);
            load(context, "warp_cut", DefaultVertexFormat.POSITION, s -> cut = s);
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
        if (tunnel == shader) {
            tunnel = null;
        }
        if (hole == shader) {
            hole = null;
        }
        if (blocks == shader) {
            blocks = null;
        }
        if (cut == shader) {
            cut = null;
        }
        if (water == shader) {
            water = null;
        }
        if (splash == shader) {
            splash = null;
        }
        if (skin == shader) {
            skin = null;
        }
        if (stream == shader) {
            stream = null;
        }
        if (model == shader) {
            model = null;
        }
        if (lay == shader) {
            lay = null;
        }
        if (storm == shader) {
            storm = null;
        }
        if (buckled == shader) {
            buckled = null;
        }
        if (rapids == shader) {
            rapids = null;
        }
        if (struck == shader) {
            struck = null;
        }
        if (breach == shader) {
            breach = null;
        }
        if (soak == shader) {
            soak = null;
        }
        if (bored == shader) {
            bored = null;
        }
    }
}
