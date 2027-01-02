package dev.voidcraft.adapter.fabric.client.projectile;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import dev.voidcraft.adapter.fabric.client.render.CoreShaders;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The flak effects' two core shaders: Minecraft's textured, coloured shader without its 0.1 alpha cut, one
 * alpha blended for the haze and one additive for everything that glows. Vanilla's cut would draw every
 * soft sprite as a hard-edged disc. A shader a driver refuses is logged and the vanilla one is used, so a
 * failure costs softness, never the effect.
 */
public final class FlakFxShaders {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/flak-fx");

    private static ShaderInstance blended;
    private static ShaderInstance additive;

    private FlakFxShaders() {
    }

    /** Registers the shaders with Fabric. Called once from the flak client's registration. */
    public static void register() {
        CoreShaders.register(context -> {
            blended = null;
            additive = null;
            load(context, "flak_fx", shader -> blended = shader);
            load(context, "flak_fx_add", shader -> additive = shader);
        });
    }

    private static void load(CoreShaderRegistrationCallback.RegistrationContext context, String name,
            Consumer<ShaderInstance> loaded) {
        try {
            context.register(new ResourceLocation("voidcraft", name), DefaultVertexFormat.POSITION_TEX_COLOR, loaded);
        } catch (Exception | LinkageError failure) {
            LOGGER.error("The flak effects' {} shader did not load; they fall back to vanilla's", name, failure);
        }
    }

    /** @return the alpha-blended soft shader, or vanilla's when it did not load */
    static Supplier<ShaderInstance> blended() {
        ShaderInstance shader = blended;
        return shader != null ? () -> shader : GameRenderer::getPositionTexColorShader;
    }

    /** @return the additive soft shader, or vanilla's when it did not load */
    static Supplier<ShaderInstance> additive() {
        ShaderInstance shader = additive;
        return shader != null ? () -> shader : GameRenderer::getPositionTexColorShader;
    }
}
