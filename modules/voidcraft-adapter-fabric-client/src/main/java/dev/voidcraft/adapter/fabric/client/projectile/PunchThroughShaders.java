package dev.voidcraft.adapter.fabric.client.projectile;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import java.util.EnumMap;
import java.util.Map;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The shaders of {@link PunchThroughRenderer}. Should one fail to load or to draw, a round through a shield shows only
 * the hull's own sparks until the next resource reload. Each declares in its JSON the very blend it is drawn with.
 */
final class PunchThroughShaders {

    /** One shader each; the last two are the shield's as well. */
    enum Part {
        /** The jet, and the burst at the hull. */
        FIRE("torpedo_punch"),
        /** What of the burst stands in the light's way. */
        SOOT("torpedo_soot"),
        /** The hull lit, swept and left glowing. */
        EMBER("torpedo_ember"),
        /** The glow of what is thrown off. */
        CHUNK("torpedo_chunk"),
        /** The metal of it. */
        PLATE("torpedo_plate"),
        /** One pass of the glow's blur. */
        BLUR("shield_blur"),
        /** The light and its glow, laid over the picture. */
        GLOW("shield_glow");

        final String file;

        Part(String file) {
            this.file = file;
        }
    }

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/punch-through");
    private static final Map<Part, ShaderInstance> LOADED = new EnumMap<>(Part.class);

    private PunchThroughShaders() { }

    static void register() {
        CoreShaderRegistrationCallback.EVENT.register(context -> {
            LOADED.clear();
            for (Part part : Part.values()) {
                try {
                    context.register(new ResourceLocation("voidcraft", part.file), DefaultVertexFormat.POSITION,
                            shader -> LOADED.put(part, shader));
                } catch (Exception | LinkageError failure) {
                    LOGGER.error("Shader {} unavailable; a round through a shield shows only sparks", part.file,
                            failure);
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

    /** Drops them after a failure while drawing, until the next resource reload. */
    static void failed(Throwable failure) {
        LOADED.clear();
        LOGGER.error("A round through a shield failed at draw time; only sparks until reload", failure);
    }
}
