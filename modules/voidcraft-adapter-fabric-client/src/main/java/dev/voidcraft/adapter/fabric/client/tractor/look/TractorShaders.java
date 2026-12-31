package dev.voidcraft.adapter.fabric.client.tractor.look;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.EnumMap;
import java.util.Map;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The tractor's shaders. When any of them cannot be had, the plain ribbons are drawn instead: never no beam at all. */
public final class TractorShaders {

    /** One shader each. The last two are the shield's and the engines' as well. */
    enum Part {
        BEAM("tractor_beam"),
        MOTE("tractor_mote"),
        METAL("tractor_metal", DefaultVertexFormat.POSITION_TEX_COLOR_NORMAL),
        LAMP("tractor_lamp", DefaultVertexFormat.POSITION_TEX_COLOR_NORMAL),
        FIELD("tractor_field"),
        SPARK("tractor_glow", DefaultVertexFormat.POSITION_TEX_COLOR),
        SHINE("tractor_shine"),
        BLUR("shield_blur"),
        GLOW("shield_glow");

        final String file;
        final VertexFormat corners;

        Part(String file) {
            this(file, DefaultVertexFormat.POSITION);
        }

        Part(String file, VertexFormat corners) {
            this.file = file;
            this.corners = corners;
        }
    }

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/tractor-look");
    private static final Map<Part, ShaderInstance> LOADED = new EnumMap<>(Part.class);

    private TractorShaders() {
    }

    public static void register() {
        CoreShaderRegistrationCallback.EVENT.register(context -> {
            LOADED.clear();
            EmitterPainter.forget();
            for (Part part : Part.values()) {
                try {
                    context.register(new ResourceLocation("voidcraft", part.file), part.corners,
                            shader -> LOADED.put(part, shader));
                } catch (Exception | LinkageError failure) {
                    LOGGER.error("Tractor shader {} unavailable; drawing plain beams", part.file, failure);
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

    /** Drops them after a failure while drawing, until the next resource reload. */
    public static void failed(Throwable failure) {
        LOADED.clear();
        LOGGER.error("The tractor beam failed at draw time; drawing plain beams until reload", failure);
    }
}
