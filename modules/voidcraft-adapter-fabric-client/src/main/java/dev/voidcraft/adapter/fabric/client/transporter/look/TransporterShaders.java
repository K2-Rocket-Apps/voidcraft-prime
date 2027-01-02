package dev.voidcraft.adapter.fabric.client.transporter.look;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import dev.voidcraft.adapter.fabric.client.render.CoreShaders;
import java.util.EnumMap;
import java.util.Map;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The transporter beam's shaders (#1114). Without any one of them the plain beam is drawn: never no beam at all. */
final class TransporterShaders {

    /** One shader each. The last two are the shield's, the engines' and the tractor's as well. */
    enum Part {
        COLUMN("transporter_column"),
        MOTE("transporter_mote"),
        SHINE("transporter_shine"),
        VEIL("transporter_veil"),
        BLUR("shield_blur"),
        GLOW("shield_glow");

        final String file;

        Part(String file) {
            this.file = file;
        }
    }

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/transporter");
    private static final Map<Part, ShaderInstance> LOADED = new EnumMap<>(Part.class);

    private TransporterShaders() {
    }

    static void register() {
        CoreShaders.register(context -> {
            LOADED.clear();
            for (Part part : Part.values()) {
                try {
                    context.register(new ResourceLocation("voidcraft", part.file), DefaultVertexFormat.POSITION,
                            shader -> LOADED.put(part, shader));
                } catch (Exception | LinkageError failure) {
                    LOGGER.error("Transporter shader {} unavailable; drawing the plain beam", part.file, failure);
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
        LOGGER.error("The transporter beam failed at draw time; drawing the plain beam until reload", failure);
    }
}
