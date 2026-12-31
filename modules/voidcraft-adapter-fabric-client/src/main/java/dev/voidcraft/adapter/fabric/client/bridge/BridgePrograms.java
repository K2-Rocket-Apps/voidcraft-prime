package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import dev.voidcraft.client.tactical.holo.HoloCam;
import java.util.Locale;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.LoggerFactory;

/** Optional screen-space passes. CPU vertices already encode visibility, cuts, light and damage. */
enum BridgePrograms {
    GLASS, FIELD, OPTICS, TABLE, VOXELS, HULL, EDGES, RISE, WIRES, SCAN, PARTS_BACK, PARTS, LOCK, SHIELD,
    POLAR, SIGNAL, PROJECTION;

    private ShaderInstance shader;

    static void register() {
        CoreShaderRegistrationCallback.EVENT.register(context -> {
            for (BridgePrograms pass : values()) {
                pass.shader = null;
                String name = "bridge_" + pass.name().toLowerCase(Locale.ROOT);
                try {
                    context.register(new ResourceLocation("voidcraft", name), DefaultVertexFormat.POSITION_COLOR,
                            program -> pass.shader = program);
                } catch (Exception | LinkageError failure) {
                    LoggerFactory.getLogger("voidcraft/client").warn("Using vanilla shading for {}", name, failure);
                }
            }
        });
    }

    ShaderInstance shader() {
        return shader;
    }

    static void axes(ShaderInstance program, HoloCam eye) {
        var left = eye.left();
        var up = eye.up();
        program.safeGetUniform("ViewLeft").set((float) left.x(), (float) left.y(), (float) left.z());
        program.safeGetUniform("ViewUp").set((float) up.x(), (float) up.y(), (float) up.z());
    }

    void bind(TacticalHoloFrame frame) {
        ShaderInstance program = shader;
        // Lock intensity is already encoded in the vertices of each beam and ring.
        if (this == LOCK && program != null) {
            RenderSystem.setShader(() -> program);
            return;
        }
        if (program == null || program.getUniform("Desk") == null || program.getUniform("Style") == null) {
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            return;
        }
        var box = frame.layout.hero();
        float seconds = frame.config.motionReduced() ? 0 : (frame.displayMs % 1000000L) / 1000f;
        program.safeGetUniform("Desk").set(box.x() + box.w() / 2f,
                frame.layout.height() - box.y() - box.h() / 2f, (float) box.h(), seconds);
        float motion = frame.config.motionReduced() || frame.config.flashReduced() ? 0f : 1f;
        program.safeGetUniform("Style").set((float) frame.pen.px, motion, 1.15f, 0.54f);
        RenderSystem.setShader(() -> program);
    }
}
