package dev.voidcraft.adapter.fabric.client.propulsion;

import com.google.common.collect.ImmutableMap;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.EnumMap;
import java.util.Map;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The shaders of {@link EngineFireRenderer}. Standard Minecraft 1.20.1 GLSL 150 core shaders; no shader mod is needed.
 * Should one fail to load or to draw, {@link ThrusterPlumeRenderer} draws its plain jets until the next resource
 * reload.
 *
 * <p>Each declares in its JSON the very blend it is drawn with, as the shield's do and for the same reason.
 */
final class EngineShaders {

    /** One shader each; the heat is the fire's own program, drawn solid. The last two are the shield's as well. */
    enum Part {
        /** The jet itself. */
        FIRE("engine_fire"),
        /** What is behind the hot gas, wavering. */
        HEAT("engine_heat"),
        /** The light the jets throw on hulls and ground. */
        LIGHT("engine_light"),
        /** The wake left behind. */
        TRAIL("engine_trail"),
        /** One pass of the glow's blur. */
        BLUR("shield_blur"),
        /** The light and its glow, laid over the picture. */
        GLOW("shield_glow");

        final String file;

        Part(String file) {
            this.file = file;
        }
    }

    /**
     * A corner of a streak: where it is; which side it is on and its age in seconds; its colour and, in the alpha, its
     * strength; the metres along it and the sort of engine.
     */
    static final VertexFormat STREAK = new VertexFormat(ImmutableMap.of(
            "Position", DefaultVertexFormat.ELEMENT_POSITION, "UV0", DefaultVertexFormat.ELEMENT_UV0,
            "Color", DefaultVertexFormat.ELEMENT_COLOR, "Run", DefaultVertexFormat.ELEMENT_UV0));

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/engine-fire");
    private static final Map<Part, ShaderInstance> LOADED = new EnumMap<>(Part.class);

    private EngineShaders() { }

    static void register() {
        CoreShaderRegistrationCallback.EVENT.register(context -> {
            LOADED.clear();
            for (Part part : Part.values()) {
                try {
                    context.register(new ResourceLocation("voidcraft", part.file),
                            part == Part.TRAIL ? STREAK : DefaultVertexFormat.POSITION,
                            shader -> LOADED.put(part, shader));
                } catch (Exception | LinkageError failure) {
                    LOGGER.error("Engine shader {} unavailable; drawing plain jets", part.file, failure);
                }
            }
        });
    }

    static boolean loaded() {
        return LOADED.size() == Part.values().length;
    }

    static ShaderInstance get(Part part) {
        return LOADED.get(part);
    }

    /** Drops the fires after a failure while drawing, until the next resource reload. */
    static void failed(Throwable failure) {
        LOADED.clear();
        LOGGER.error("Engine fire failed at draw time; drawing plain jets until reload", failure);
    }
}
