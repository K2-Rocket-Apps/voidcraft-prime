package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Physical hologram's core shader, {@code voidcraft:transporter_hologram_physical} (plan section 6.4, ADR-0152
 * Amendment 20), registered inside its own guard: a driver that refuses it is logged once and the hologram keeps the
 * vanilla per-cell path, never taking the resource reload down.
 */
public final class PhysicalShaders {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/transporter");
    private static volatile ShaderInstance physical;
    /** Counts resource reloads, so the meshes built from the old models and atlas are dropped (plan section 6.10). */
    private static volatile int generation;

    private PhysicalShaders() {
    }

    /** Registers the shader with Fabric; once, from the client entry point. */
    public static void register() {
        CoreShaderRegistrationCallback.EVENT.register(context -> {
            physical = null;
            generation++;
            try {
                context.register(new ResourceLocation("voidcraft", "transporter_hologram_physical"),
                        DefaultVertexFormat.NEW_ENTITY, shader -> physical = shader);
            } catch (Exception | LinkageError failure) {
                LOG.error("The Physical hologram's shader did not load; it keeps the per-cell path", failure);
            }
        });
    }

    /** @return how many resource reloads have registered the shader */
    static int generation() {
        return generation;
    }

    /** @return the shader, when it loaded */
    public static Optional<ShaderInstance> shader() {
        return Optional.ofNullable(physical);
    }
}
