package dev.voidcraft.adapter.fabric.client.shield;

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
 * The shaders of the Plasma shield, {@link PlasmaShield}. Standard Minecraft 1.20.1 GLSL 150 core shaders; no shader
 * mod is needed. Should one fail to load or to draw, the Legacy shield is drawn until the next resource reload.
 *
 * <p>Each declares in its JSON the very blend it is drawn with: a core shader that declares none switches blending off
 * for its draw, and one that declares another may put that back, depending on what was drawn before it.
 */
public final class ShieldPlasmaShaders {

    /** One shader each; the lens is the plasma's own program, drawn solid, and the last two share one as well. */
    enum Part {
        /** The skin's light. */
        PLASMA("shield_plasma"),
        /** What is behind the skin, bent. */
        LENS("shield_lens"),
        /** The light a hit throws on the hull and the ground. */
        LIGHT("shield_light"),
        /** The arcs that leap off the skin. */
        FLARE("shield_flare"),
        /** The glare of a hit and what it flings off. */
        SPARK("shield_spark"),
        /** The plates of a shield that falls or returns. */
        SHARD("shield_shard"),
        /** One pass of the glow's blur. */
        BLUR("shield_blur"),
        /** The light and its glow, laid over the picture. */
        GLOW("shield_glow");

        final String file;

        Part(String file) {
            this.file = file;
        }

        VertexFormat format() {
            return this == SHARD ? DefaultVertexFormat.POSITION_TEX_COLOR_NORMAL : DefaultVertexFormat.POSITION;
        }
    }

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/shield-plasma");
    private static final Map<Part, ShaderInstance> LOADED = new EnumMap<>(Part.class);

    private ShieldPlasmaShaders() { }

    public static void register() {
        CoreShaderRegistrationCallback.EVENT.register(context -> {
            LOADED.clear();
            for (Part part : Part.values()) {
                try {
                    context.register(new ResourceLocation("voidcraft", part.file), part.format(),
                            shader -> LOADED.put(part, shader));
                } catch (Exception | LinkageError failure) {
                    LOGGER.error("Shield shader {} unavailable; reverting to legacy shield rendering", part.file,
                            failure);
                }
            }
        });
    }

    public static boolean loaded() {
        return LOADED.size() == Part.values().length;
    }

    static ShaderInstance get(Part part) {
        return LOADED.get(part);
    }

    /** Drops Plasma after a failure while drawing, until the next resource reload. */
    static void failed(Throwable failure) {
        LOADED.clear();
        LOGGER.error("Plasma shield failed at draw time; using Legacy until reload", failure);
    }
}
