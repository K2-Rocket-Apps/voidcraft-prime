package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.render.CoreShaders;
import dev.voidcraft.client.schematic.hologram.HologramVertices;
import java.util.Optional;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The hologram's three core shaders (ADR-0084), registered with Fabric's core shader callback and
 * reloaded with every other shader:
 *
 * <ul>
 *   <li>{@code voidcraft:hologram_hull} — the hull's greedy-meshed skin, lit, rimmed, ruled and cut;</li>
 *   <li>{@code voidcraft:hologram_edge} — its feature edges, stretched to a fixed pixel width;</li>
 *   <li>{@code voidcraft:hologram_overlay} — every overlay, placed on the CPU with the same camera and
 *       added as light.</li>
 * </ul>
 *
 * <p><b>A shader that fails does not take the game with it.</b> Minecraft loads core shaders inside
 * one reload, and a program a driver refuses there throws out of the whole reload. Each of these is
 * therefore registered inside its own guard: one that fails to load is logged and left absent, and the
 * hologram falls back to the vanilla position-colour shader — a flat-lit, depth-tested hull with no
 * edges — rather than the game failing to start. The GLSL is version 150, as Minecraft's own.
 */
final class HologramShaders {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/client");

    private static ShaderInstance hull;
    private static ShaderInstance edge;
    private static ShaderInstance overlay;

    private HologramShaders() {
    }

    /** Registers the shaders with Fabric. Called once from the client entry point. */
    static void register() {
        if (DefaultVertexFormat.POSITION_COLOR_NORMAL.getVertexSize() != HologramVertices.STRIDE) {
            throw new IllegalStateException("the position-colour-normal vertex is "
                    + DefaultVertexFormat.POSITION_COLOR_NORMAL.getVertexSize() + " bytes, not "
                    + HologramVertices.STRIDE + ": the hologram's vertex writer no longer matches it");
        }
        CoreShaders.register(context -> {
            // The instances the last reload made are closed by this one; nothing may draw with them.
            hull = null;
            edge = null;
            overlay = null;
            load(context, "hologram_hull", DefaultVertexFormat.POSITION_COLOR_NORMAL, shader -> hull = shader);
            load(context, "hologram_edge", DefaultVertexFormat.POSITION_COLOR_NORMAL, shader -> edge = shader);
            load(context, "hologram_overlay", DefaultVertexFormat.POSITION_COLOR, shader -> overlay = shader);
        });
    }

    private static void load(CoreShaderRegistrationCallback.RegistrationContext context, String name,
            VertexFormat format, Consumer<ShaderInstance> loaded) {
        try {
            context.register(new ResourceLocation("voidcraft", name), format, loaded);
        } catch (Exception | LinkageError failure) {
            LOGGER.error("The systems display's {} shader did not load; the hologram falls back to vanilla shading",
                    name, failure);
        }
    }

    /** @return the hull's shader, when it loaded */
    static Optional<ShaderInstance> hull() {
        return Optional.ofNullable(hull);
    }

    /** @return the feature edges' shader, when it loaded */
    static Optional<ShaderInstance> edge() {
        return Optional.ofNullable(edge);
    }

    /** @return the overlays' shader, when it loaded */
    static Optional<ShaderInstance> overlay() {
        return Optional.ofNullable(overlay);
    }
}
