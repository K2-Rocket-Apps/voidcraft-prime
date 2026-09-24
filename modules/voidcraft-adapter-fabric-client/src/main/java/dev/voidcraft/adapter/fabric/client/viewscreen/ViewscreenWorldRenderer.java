package dev.voidcraft.adapter.fabric.client.viewscreen;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.voidcraft.client.viewscreen.ViewscreenPose;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

/** Performs one guarded secondary world render into a viewscreen target. */
final class ViewscreenWorldRenderer {

    private static final Matrix4f SECONDARY_PROJECTION = new Matrix4f();
    private static final ViewscreenWorldCamera SECONDARY_CAMERA = new ViewscreenWorldCamera();
    private static final PoseStack SECONDARY_POSES = new PoseStack();
    private static final Matrix4f SAVED_MODEL_VIEW = new Matrix4f();
    private static final Matrix3f SAVED_NORMAL = new Matrix3f();
    private static final RenderState SAVED_RENDER_STATE = new RenderState();
    private static boolean secondaryPass;

    private ViewscreenWorldRenderer() {
    }

    static boolean isSecondaryPass() {
        return secondaryPass;
    }

    /** Renders the existing client world without loading chunks or changing the main camera. */
    static void render(RenderTarget target, ViewscreenPose pose, float partialTick) {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null || client.player == null) {
            return;
        }
        SECONDARY_PROJECTION.setPerspective(
                (float) Math.toRadians(70.0),
                target.width / (float) target.height,
                0.05f,
                128.0f);
        SECONDARY_CAMERA.setPose(client.level, client.player, pose, partialTick);
        // This runs only from WorldRenderEvents.END, where Minecraft's main target is the active
        // outer pass. Keep copies as well as using the projection stack: a failure inside
        // LevelRenderer must leave the next GUI/world frame with its original matrices, FBO, and
        // viewport rather than whichever state the nested pass touched last.
        SAVED_MODEL_VIEW.set(RenderSystem.getModelViewStack().last().pose());
        SAVED_NORMAL.set(RenderSystem.getModelViewStack().last().normal());
        SAVED_RENDER_STATE.capture();
        RenderSystem.backupProjectionMatrix();
        secondaryPass = true;
        try {
            target.clear(Minecraft.ON_OSX);
            // RenderTarget.clear deliberately unbinds its framebuffer. Bind again before the
            // nested LevelRenderer pass or that pass paints Minecraft's main target and leaves
            // this retained viewscreen image at its clear colour.
            target.bindWrite(true);
            RenderSystem.setProjectionMatrix(SECONDARY_PROJECTION, VertexSorting.DISTANCE_TO_ORIGIN);
            SECONDARY_POSES.clear();
            SECONDARY_POSES.setIdentity();
            client.levelRenderer.renderLevel(
                    SECONDARY_POSES,
                    partialTick,
                    System.nanoTime(),
                    true,
                    SECONDARY_CAMERA,
                    client.gameRenderer,
                    client.gameRenderer.lightTexture(),
                    SECONDARY_PROJECTION);
        } finally {
            secondaryPass = false;
            RenderSystem.restoreProjectionMatrix();
            RenderSystem.getModelViewStack().last().pose().set(SAVED_MODEL_VIEW);
            RenderSystem.getModelViewStack().last().normal().set(SAVED_NORMAL);
            RenderSystem.applyModelViewMatrix();
            SAVED_RENDER_STATE.restore();
        }
    }

    /**
     * Snapshot only the GL state that {@code LevelRenderer.renderLevel} is allowed to mutate in
     * this nested pass. Restoring the actual bound target is important: another renderer may have
     * entered a target other than Minecraft's main framebuffer before our END event runs.
     */
    private static final class RenderState {
        private final int[] viewport = new int[4];
        private int framebuffer;
        private boolean depthTest;
        private boolean depthMask;
        private int depthFunction;
        private boolean blend;
        private int blendSourceRgb;
        private int blendDestinationRgb;
        private int blendSourceAlpha;
        private int blendDestinationAlpha;
        private int blendEquation;
        private boolean cull;
        private ShaderInstance shader;
        private int shaderTextureZero;

        private void capture() {
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
            framebuffer = GlStateManager.getBoundFramebuffer();
            depthTest = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
            depthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
            depthFunction = GlStateManager._getInteger(GL11.GL_DEPTH_FUNC);
            blend = GL11.glIsEnabled(GL11.GL_BLEND);
            blendSourceRgb = GlStateManager._getInteger(GL14.GL_BLEND_SRC_RGB);
            blendDestinationRgb = GlStateManager._getInteger(GL14.GL_BLEND_DST_RGB);
            blendSourceAlpha = GlStateManager._getInteger(GL14.GL_BLEND_SRC_ALPHA);
            blendDestinationAlpha = GlStateManager._getInteger(GL14.GL_BLEND_DST_ALPHA);
            blendEquation = GlStateManager._getInteger(GL20.GL_BLEND_EQUATION_RGB);
            cull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
            shader = RenderSystem.getShader();
            shaderTextureZero = RenderSystem.getShaderTexture(0);
        }

        private void restore() {
            GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            RenderSystem.viewport(viewport[0], viewport[1], viewport[2], viewport[3]);
            if (depthTest) {
                RenderSystem.enableDepthTest();
            } else {
                RenderSystem.disableDepthTest();
            }
            RenderSystem.depthMask(depthMask);
            RenderSystem.depthFunc(depthFunction);
            if (blend) {
                RenderSystem.enableBlend();
            } else {
                RenderSystem.disableBlend();
            }
            RenderSystem.blendFuncSeparate(
                    blendSourceRgb, blendDestinationRgb, blendSourceAlpha, blendDestinationAlpha);
            RenderSystem.blendEquation(blendEquation);
            if (cull) {
                RenderSystem.enableCull();
            } else {
                RenderSystem.disableCull();
            }
            if (shader != null) {
                RenderSystem.setShader(() -> shader);
            }
            RenderSystem.setShaderTexture(0, shaderTextureZero);
        }
    }
}
