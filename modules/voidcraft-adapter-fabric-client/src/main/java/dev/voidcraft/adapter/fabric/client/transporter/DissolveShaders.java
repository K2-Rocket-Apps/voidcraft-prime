package dev.voidcraft.adapter.fabric.client.transporter;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The transporter's dissolve core shader, {@code voidcraft:transporter_dissolve} (plan section 14.4), registered with
 * Fabric's core shader callback inside its own guard: a driver that refuses it is logged once and the passenger falls
 * back to the alpha fade, never taking the resource reload down.
 */
public final class DissolveShaders {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/transporter");
    private static volatile ShaderInstance dissolve;

    private DissolveShaders() {
    }

    /** Registers the shader with Fabric; once, from the client entry point. */
    public static void register() {
        CoreShaderRegistrationCallback.EVENT.register(context -> {
            dissolve = null;
            try {
                context.register(new ResourceLocation("voidcraft", "transporter_dissolve"),
                        DefaultVertexFormat.NEW_ENTITY, shader -> dissolve = shader);
            } catch (Exception | LinkageError failure) {
                LOG.error("The transporter's dissolve shader did not load; passengers fade instead", failure);
            }
        });
    }

    /** @return the shader, when it loaded */
    public static Optional<ShaderInstance> shader() {
        return Optional.ofNullable(dissolve);
    }
}
