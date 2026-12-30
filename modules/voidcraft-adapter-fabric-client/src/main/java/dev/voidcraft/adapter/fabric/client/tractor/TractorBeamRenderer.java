package dev.voidcraft.adapter.fabric.client.tractor;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.render.LightLayer;
import dev.voidcraft.adapter.fabric.tractor.TractorRegistrations;
import dev.voidcraft.adapter.fabric.client.tractor.look.EmitterTold;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorBeats;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorLive;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorLook;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorShaders;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.adapter.vs.client.tractor.TractorBeamGeometry;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.tractor.TractorBeamEffects;
import dev.voidcraft.model.tractor.TractorBeamStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Vector3d;

/**
 * Draws every tractor beam a client can currently see (ADR-0073 D4), with the thruster exhaust's
 * technique: geometry resolved before any buffer begins, additive blending because a beam is emitted
 * light, and depth writes disabled so it blends over both hulls it touches without ordering artefacts.
 *
 * <p>This class decides nothing about a beam. Which beams exist and how faded they are is
 * {@link TractorBeamEffects}'s, from the server's packets; the geometry and every colour are
 * {@link TractorBeamGeometry}'s and {@link TractorBeamStyle}'s. A beam whose source or target hull
 * this client cannot place this frame is skipped for the frame, as {@code ThrusterPlumeRenderer}
 * skips an exhaust.
 *
 * <p><b>What bounds the work.</b> The store draws at most {@link TractorBeamStyle#MAX_BEAMS_DRAWN}
 * beams and the geometry builds at most {@link TractorBeamStyle#QUADS_PER_BEAM} a beam, so a frame is
 * at most {@link TractorBeamStyle#MAX_QUADS_PER_FRAME} quads however many ships are towing.
 */
public final class TractorBeamRenderer {

    private TractorBeamRenderer() {
    }

    /** Registers the world-render hook. Called once at client start. */
    public static void registerAll() {
        TractorShaders.register();
        TractorLive.registerAll();
        // The Graviton model of every emitter, moved by what the server says of it (cold when it said nothing).
        BlockEntityRendererRegistry.register(TractorRegistrations.EMITTER_BLOCK_ENTITY,
                context -> TractorLook.renderer(EmitterTold.watch()));
        // The movie and the console's live picture cut on what the server says has happened.
        TractorBeats.registerAll();
        WorldRenderEvents.START.register(context -> TractorLook.begin(context.world(),
                TractorBeamClientState.seconds(clampUnit(context.tickDelta())), beams(context)));
        // The first thing after the pass over block entities, whatever the player looks at.
        WorldRenderEvents.BEFORE_BLOCK_OUTLINE.register((context, looked) -> {
            if (TractorShaders.loaded() && context.world() != null && context.matrixStack() != null) {
                TractorLook.emitters(context, TractorBeamClientState.seconds(clampUnit(context.tickDelta())),
                        AccessibilityHolder.get().flashReduced());
            }
            return true;
        });
        LightLayer.drawsLast(TractorBeamRenderer::film);
        WorldRenderEvents.AFTER_TRANSLUCENT.register(TractorBeamRenderer::render);
    }

    /** The beam as the approved film has it, with the shields' and the engines' light, after all else in the world. */
    private static void film(WorldRenderContext context) {
        if (!TractorShaders.loaded() || context.world() == null || context.matrixStack() == null
                || context.camera() == null) {
            return;
        }
        double partialTick = clampUnit(context.tickDelta());
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        try {
            TractorLook.draw(context, TractorBeamClientState.seconds(partialTick), accessibility.motionReduced(),
                    accessibility.flashReduced());
        } catch (RuntimeException | LinkageError failure) {
            TractorShaders.failed(failure);
        }
    }

    private static List<TractorBeamEffects.Beam> beams(WorldRenderContext context) {
        return TractorBeamClientState.effects().beams(TractorBeamClientState.tick(),
                TractorBeamClientState.partialTick(clampUnit(context.tickDelta())));
    }

    /** The plain ribbons, for when the film's shaders cannot be had. */
    private static void render(WorldRenderContext context) {
        if (TractorShaders.loaded() || context.world() == null || context.matrixStack() == null
                || context.camera() == null) {
            return;
        }
        double partialTick = clampUnit(context.tickDelta());
        List<TractorBeamEffects.Beam> beams = beams(context);
        if (beams.isEmpty()) {
            return;
        }
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        TractorBeamGeometry.Look look = new TractorBeamGeometry.Look(
                accessibility.motionReduced(), accessibility.flashReduced(), accessibility.colorSafePalette());
        double seconds = TractorBeamClientState.seconds(partialTick);
        Vec3 camera = context.camera().getPosition();
        Vector3d viewpoint = new Vector3d(camera.x, camera.y, camera.z);
        List<TractorBeamGeometry.Quad> quads = new ArrayList<>(TractorBeamStyle.MAX_QUADS_PER_FRAME);
        for (TractorBeamEffects.Beam beam : beams) {
            if (dev.voidcraft.adapter.vs.client.defense.VsShipHide.hides(beam.sourceId())) {
                // ADR-0148: a beam from a ship hidden from this player is not drawn.
                continue;
            }
            Optional<Matrix4dc> source = VsClientShipTransforms.renderShipToWorld(context.world(), beam.sourceId());
            Optional<Matrix4dc> target =
                    VsClientShipTransforms.renderShipToWorld(context.world(), beam.sample().targetId());
            if (source.isEmpty() || target.isEmpty()) {
                continue;
            }
            quads.addAll(TractorBeamGeometry.build(
                    source.get(), target.get(), beam.sample(), beam.intensity(), seconds, look, viewpoint));
        }
        if (quads.isEmpty()) {
            return;
        }

        PoseStack poses = context.matrixStack();
        poses.pushPose();
        try {
            RenderSystem.enableBlend();
            RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
            RenderSystem.disableCull();
            RenderSystem.depthMask(false);
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            // position_color multiplies by the shader colour, which nothing in this pass owns.
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            Matrix4f pose = poses.last().pose();
            Tesselator tesselator = Tesselator.getInstance();
            BufferBuilder buffer = tesselator.getBuilder();
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            try {
                for (TractorBeamGeometry.Quad quad : quads) {
                    vertex(buffer, pose, quad.a(), quad.argbA());
                    vertex(buffer, pose, quad.b(), quad.argbB());
                    vertex(buffer, pose, quad.c(), quad.argbC());
                    vertex(buffer, pose, quad.d(), quad.argbD());
                }
            } finally {
                tesselator.end();
            }
        } finally {
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            poses.popPose();
        }
    }

    private static void vertex(BufferBuilder buffer, Matrix4f pose, Vector3d point, int argb) {
        buffer.vertex(pose, (float) point.x, (float) point.y, (float) point.z)
                .color((argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF, (argb >>> 24) & 0xFF)
                .endVertex();
    }

    private static double clampUnit(float value) {
        if (!Float.isFinite(value)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, value));
    }
}
