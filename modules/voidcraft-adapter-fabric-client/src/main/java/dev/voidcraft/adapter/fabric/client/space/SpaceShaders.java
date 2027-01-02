package dev.voidcraft.adapter.fabric.client.space;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import dev.voidcraft.adapter.fabric.client.render.CoreShaders;
import java.util.Optional;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The space sky's three core shaders (ADR-0126 D4), registered with Fabric's core shader callback and
 * reloaded with every other shader:
 *
 * <ul>
 *   <li>{@code voidcraft:space_body}: a planet or moon as an oriented cube with its surface, clouds,
 *       atmosphere and ring;</li>
 *   <li>{@code voidcraft:space_star}: a star as a cube of light with its corona and glare;</li>
 *   <li>{@code voidcraft:space_sunlight}: the full-screen pass that lights blocks from the star (ADR-0126 D6).</li>
 * </ul>
 *
 * <p>ADR-0060 D5's rule holds: a program a driver refuses is logged, left absent, and the sky falls back
 * to the plain discs every body had before, so a shader failure can never cost the player their sky. GLSL
 * version 150, as Minecraft's own; no extension, no geometry shader.
 */
public final class SpaceShaders {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/space-sky");

    private static ShaderInstance body;
    private static ShaderInstance star;
    private static ShaderInstance sunlight;

    private SpaceShaders() {
    }

    /** Registers the shaders with Fabric. Called once from the client entry point. */
    public static void register() {
        CoreShaders.register(context -> {
            // The instances the last reload made are closed by this one; nothing may draw with them.
            body = null;
            star = null;
            sunlight = null;
            // A reload may have changed a resource pack's body maps: paint and read them again.
            SpaceTextures.release();
            load(context, "space_body", shader -> body = shader);
            load(context, "space_star", shader -> star = shader);
            load(context, "space_sunlight", shader -> sunlight = shader);
        });
    }

    private static void load(CoreShaderRegistrationCallback.RegistrationContext context, String name,
            Consumer<ShaderInstance> loaded) {
        try {
            context.register(new ResourceLocation("voidcraft", name), DefaultVertexFormat.POSITION, loaded);
        } catch (Exception | LinkageError failure) {
            LOGGER.error("The space sky's {} shader did not load; its bodies fall back to plain discs", name, failure);
        }
    }

    /** @return the planet shader, when it loaded */
    static Optional<ShaderInstance> body() {
        return Optional.ofNullable(body);
    }

    /** @return the sunlight pass's shader, when it loaded */
    static Optional<ShaderInstance> sunlight() {
        return Optional.ofNullable(sunlight);
    }

    /** @return the star shader, when it loaded */
    static Optional<ShaderInstance> star() {
        return Optional.ofNullable(star);
    }
}
