package dev.voidcraft.adapter.fabric.client.gamepad;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import java.util.EnumMap;
import java.util.Map;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The shaders of the controller's own interface. Should one fail to load or to draw, {@link PadArt} draws plain plates
 * in its place until the next resource reload: a player must never lose the cursor.
 */
final class PadShaders {

    /** One piece of the interface each. */
    enum Part {
        /** The command wheels. */
        WHEEL("pad_wheel"),
        /** Round the control under the cursor. */
        FRAME("pad_frame"),
        /** The pointer. */
        CURSOR("pad_cursor"),
        /** The glass behind pages, hints and keys. */
        PANEL("pad_panel"),
        /** The live picture of the controller. */
        BODY("pad_body"),
        /** One stick's dead zone and answer. */
        STICK("pad_stick");

        final String file;

        Part(String file) {
            this.file = file;
        }
    }

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/controller");
    private static final Map<Part, ShaderInstance> LOADED = new EnumMap<>(Part.class);

    private PadShaders() {
    }

    static void register() {
        CoreShaderRegistrationCallback.EVENT.register(context -> {
            LOADED.clear();
            for (Part part : Part.values()) {
                try {
                    context.register(new ResourceLocation("voidcraft", part.file), DefaultVertexFormat.POSITION_TEX,
                            shader -> LOADED.put(part, shader));
                } catch (Exception | LinkageError failure) {
                    LOGGER.error("Controller shader {} unavailable; drawing plain plates", part.file, failure);
                }
            }
        });
    }

    static ShaderInstance get(Part part) {
        return LOADED.get(part);
    }

    /** Drops one after a failure while drawing, until the next resource reload. */
    static void failed(Part part, Throwable failure) {
        LOADED.remove(part);
        LOGGER.error("Controller shader {} failed at draw time; drawing plain plates until reload", part.file, failure);
    }
}
