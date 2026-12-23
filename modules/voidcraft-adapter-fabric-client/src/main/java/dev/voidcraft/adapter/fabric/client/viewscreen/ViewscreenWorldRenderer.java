package dev.voidcraft.adapter.fabric.client.viewscreen;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.blaze3d.shaders.FogShape;
import dev.voidcraft.adapter.fabric.client.mixin.FogRendererAccessor;
import dev.voidcraft.adapter.fabric.client.mixin.LevelRendererAccessor;
import dev.voidcraft.adapter.fabric.client.mixin.RenderSystemAccessor;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.adapter.fabric.client.render.SecondaryPassVisibility;
import dev.voidcraft.adapter.fabric.client.space.SpaceSkyRenderer;
import dev.voidcraft.adapter.fabric.client.space.SpaceVisualSettings;
import dev.voidcraft.adapter.fabric.client.warp.WarpClient;
import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.client.viewscreen.ExteriorPicture;
import dev.voidcraft.client.viewscreen.ViewscreenPose;
import java.util.Queue;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

/** Performs one guarded secondary world render into a viewscreen target. */
final class ViewscreenWorldRenderer {

    private static final float MINIMUM_FAR_PLANE = 128.0f;
    private static final float[] SAVED_CLEAR_COLOUR = new float[4];
    private static final Matrix4f SECONDARY_PROJECTION = new Matrix4f();
    private static final ViewscreenWorldCamera SECONDARY_CAMERA = new ViewscreenWorldCamera();
    private static final PoseStack SECONDARY_POSES = new PoseStack();
    private static final Matrix4f SAVED_MODEL_VIEW = new Matrix4f();
    private static final Matrix3f SAVED_NORMAL = new Matrix3f();
    private static final Matrix3f SAVED_INVERSE_VIEW_ROTATION = new Matrix3f();
    private static final Matrix3f SECONDARY_INVERSE_VIEW_ROTATION = new Matrix3f();
    private static final Quaternionf SECONDARY_VIEW_ROTATION = new Quaternionf();
    private static final RenderState SAVED_RENDER_STATE = new RenderState();
    private static final SharedState SAVED_SHARED_STATE = new SharedState();
    private static final SecondaryPassVisibility<ChunkRenderDispatcher.RenderChunk> VISIBILITY =
            new SecondaryPassVisibility<>();

    private ViewscreenWorldRenderer() {
    }

    static boolean isSecondaryPass() {
        return RenderPass.secondary();
    }

    /**
     * Whether an exterior pass can run at all under the current graphics setting.
     *
     * <p>"Fabulous" graphics draws translucent terrain, item entities, particles, weather and clouds
     * into five window-sized auxiliary targets and composites them into Minecraft's real framebuffer
     * through a post chain that names that framebuffer directly, not through
     * {@code getMainRenderTarget}. A nested pass cannot be kept off the player's image that way, so
     * under Fabulous the viewscreen shows its status field and says why (ADR-0065 D4) rather than
     * compositing a hull camera over the player's view.
     *
     * <p>An Iris shader pack is the same case: Iris builds the player's frame inside {@code renderLevel},
     * and a nested call starts and ends that frame a second time, which left the whole screen black. At
     * warp both show the sky and the bore instead, which need no level pass (ADR-0171 Amendment 8).
     *
     * @return what a picture is made of under the player's graphics
     */
    static ExteriorPicture picture() {
        ClientLevel level = Minecraft.getInstance().level;
        return ExteriorPicture.of(Minecraft.useShaderTransparency(), SpaceVisualSettings.shaderPackActive(),
                level != null && level.dimension().equals(SpaceDimension.LEVEL) && WarpClient.frame().shown);
    }

    /** @return whether there is a picture to draw at all */
    static boolean supported() {
        return picture() != ExteriorPicture.NONE;
    }

    /**
     * Renders the existing client world without loading chunks or changing the main camera.
     *
     * <p>When this returns true the target is left bound, with its viewport, and its alpha not yet
     * made opaque: the caller may draw the tactical overlay into it and then must call
     * {@link #finish}. When it returns false nothing was touched.
     *
     * @return whether the world was drawn into the target
     */
    static boolean render(RenderTarget target, ViewscreenPose pose, double fovDegrees, float partialTick) {
        Minecraft client = Minecraft.getInstance();
        ExteriorPicture picture = picture();
        if (client.level == null || client.player == null || picture == ExteriorPicture.NONE
                || RenderPass.secondary()) {
            return false;
        }
        // The same far plane as the player's own view. A shorter one clipped the ground well
        // inside the fog the level pass sets up for the full render distance, which left a hard
        // band of bare clear colour between the last terrain and the sky.
        // The picture's own rectangle, which may be the lower-left corner of a larger target (ADR-0083 D4).
        SECONDARY_PROJECTION.setPerspective(
                (float) Math.toRadians(fovDegrees),
                target.viewWidth / (float) target.viewHeight,
                0.05f,
                Math.max(MINIMUM_FAR_PLANE, client.gameRenderer.getDepthFar()));
        Camera mainCamera = client.gameRenderer.getMainCamera();
        SECONDARY_CAMERA.setPose(client.level, client.player, pose, partialTick);
        LevelRendererAccessor levelFields = (LevelRendererAccessor) client.levelRenderer;
        LevelFields visibilityFields = new LevelFields(levelFields);
        // This runs only from WorldRenderEvents.END, where Minecraft's main target is the active
        // outer pass. Keep copies as well as using the projection stack: a failure inside
        // LevelRenderer must leave the next GUI/world frame with its original matrices, FBO, and
        // viewport rather than whichever state the nested pass touched last.
        SAVED_MODEL_VIEW.set(RenderSystem.getModelViewStack().last().pose());
        SAVED_NORMAL.set(RenderSystem.getModelViewStack().last().normal());
        SAVED_INVERSE_VIEW_ROTATION.set(RenderSystem.getInverseViewRotationMatrix());
        SAVED_RENDER_STATE.capture();
        SAVED_SHARED_STATE.capture(levelFields);
        RenderSystem.backupProjectionMatrix();
        // Named sections, so a sampled pass (ViewscreenPassBreakdown) or the F3 pie chart says where it went.
        ProfilerFiller profiler = client.getProfiler();
        profiler.push("visibility");
        VISIBILITY.enter(visibilityFields, pose.eye().x(), pose.eye().y(), pose.eye().z());
        profiler.pop();
        boolean drawn = false;
        try {
            RenderSystem.disableScissor();
            RenderSystem.disablePolygonOffset();
            // glClear respects write masks; an outer transparent pass may have disabled depth writes.
            RenderSystem.depthMask(true);
            RenderSystem.colorMask(true, true, true, true);
            target.clear(Minecraft.ON_OSX);
            // RenderTarget.clear deliberately unbinds its framebuffer. Bind again before the
            // nested LevelRenderer pass or that pass paints Minecraft's main target and leaves
            // this retained viewscreen image at its clear colour.
            target.bindWrite(true);
            // Named after the target is bound: Iris asks at every bind whether it is the player's own picture, which
            // the pass answers with this one, and would draw the sky with the pack's shaders.
            RenderPass.enterSecondary(target);
            RenderSystem.setProjectionMatrix(SECONDARY_PROJECTION, VertexSorting.DISTANCE_TO_ORIGIN);
            // The view rotation goes on the pose stack, as vanilla's GameRenderer puts it there
            // before its own call: renderLevel uses this stack as terrain's model-view matrix, so
            // an identity stack draws the world looking due north whatever the camera faces. The
            // cull frustum is prepared from the same rotation, or the pass culls the world
            // against whatever the player happened to be looking at.
            SECONDARY_POSES.clear();
            SECONDARY_POSES.setIdentity();
            SECONDARY_POSES.mulPose(ViewscreenWorldCamera.viewRotation(
                    SECONDARY_CAMERA.rotation(), SECONDARY_VIEW_ROTATION));
            RenderSystem.setInverseViewRotationMatrix(
                    SECONDARY_INVERSE_VIEW_ROTATION.set(SECONDARY_POSES.last().normal()).invert());
            if (picture == ExteriorPicture.SKY) {
                RenderSystem.clearColor(0.0f, 0.0f, 0.0f, 0.0f);
                RenderSystem.clear(GL11.GL_COLOR_BUFFER_BIT, Minecraft.ON_OSX);
                SpaceSkyRenderer.render(client.level, SECONDARY_POSES, SECONDARY_PROJECTION, partialTick);
                drawn = true;
                return true;
            }
            profiler.push("cull_frustum");
            client.levelRenderer.prepareCullFrustum(
                    SECONDARY_POSES, SECONDARY_CAMERA.getPosition(), SECONDARY_PROJECTION);
            // renderLevel names each of its own stages with popPush, which replaces this section rather
            // than nesting under it; the pop after it closes whichever stage it named last.
            profiler.popPush("level");
            // renderBlockOutline is false: the outline is the player's crosshair target, which has no
            // place in a picture taken by a hull camera.
            client.levelRenderer.renderLevel(
                    SECONDARY_POSES,
                    partialTick,
                    System.nanoTime(),
                    false,
                    SECONDARY_CAMERA,
                    client.gameRenderer,
                    client.gameRenderer.lightTexture(),
                    SECONDARY_PROJECTION);
            profiler.pop();
            // A render-state shard can leave another target bound; the overlay draws into this one.
            target.bindWrite(true);
            drawn = true;
            return true;
        } finally {
            profiler.push("restore");
            RenderPass.exitSecondary();
            VISIBILITY.exit(visibilityFields);
            SAVED_SHARED_STATE.restore(client, levelFields, mainCamera);
            RenderSystem.restoreProjectionMatrix();
            RenderSystem.setInverseViewRotationMatrix(SAVED_INVERSE_VIEW_ROTATION);
            RenderSystem.getModelViewStack().last().pose().set(SAVED_MODEL_VIEW);
            RenderSystem.getModelViewStack().last().normal().set(SAVED_NORMAL);
            RenderSystem.applyModelViewMatrix();
            if (!drawn) {
                // A failed pass restores the outer framebuffer, viewport and GL state at once; a
                // successful one leaves the target bound for the overlay, and finish() restores them.
                SAVED_RENDER_STATE.restore();
            }
            profiler.pop();
        }
    }

    /**
     * Makes the finished picture opaque and puts back the framebuffer, viewport and GL state the outer
     * pass had. Called exactly once after {@link #render} returned true, whatever was drawn in
     * between.
     *
     * @param target the target just drawn
     */
    static void finish(RenderTarget target) {
        try {
            opaque(target);
        } finally {
            SAVED_RENDER_STATE.restore();
        }
    }

    /**
     * Makes every pixel of a finished picture opaque without touching its colour.
     *
     * <p>The level pass clears to the fog colour with zero alpha, so wherever it drew nothing — the
     * strip of sky between the last loaded terrain and the horizon — the picture is transparent.
     * Vanilla's textured shaders discard a texel with zero alpha whatever the blend state, so the
     * panel then showed the screen block's own face through that strip. Clearing alpha alone to one
     * after the pass fixes it at the source for every consumer of the target. The target is bound
     * again first: a level pass can leave the main target bound (entity outlines do).
     */
    private static void opaque(RenderTarget target) {
        target.bindWrite(true);
        GL11.glGetFloatv(GL11.GL_COLOR_CLEAR_VALUE, SAVED_CLEAR_COLOUR);
        RenderSystem.colorMask(false, false, false, true);
        RenderSystem.clearColor(0.0f, 0.0f, 0.0f, 1.0f);
        RenderSystem.clear(GL11.GL_COLOR_BUFFER_BIT, Minecraft.ON_OSX);
        RenderSystem.colorMask(true, true, true, true);
        RenderSystem.clearColor(SAVED_CLEAR_COLOUR[0], SAVED_CLEAR_COLOUR[1], SAVED_CLEAR_COLOUR[2],
                SAVED_CLEAR_COLOUR[3]);
    }

    /**
     * Snapshot only the GL state that {@code LevelRenderer.renderLevel} is allowed to mutate in
     * this nested pass. Restoring the actual bound target is important: another renderer may have
     * entered a target other than Minecraft's main framebuffer before our END event runs.
     */
    private static final class RenderState {
        private final int[] viewport = new int[4];
        private int framebuffer;
        private int readFramebuffer;
        private final int[] scissorBox = new int[4];
        private final float[] clearColour = new float[4];
        private final java.nio.ByteBuffer colourMask = org.lwjgl.BufferUtils.createByteBuffer(4);
        private boolean scissor;
        private boolean polygonOffset;
        private float polygonFactor;
        private float polygonUnits;
        private boolean depthTest;
        private boolean depthMask;
        private double clearDepth;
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
            readFramebuffer = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
            scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
            GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX, scissorBox);
            GL11.glGetFloatv(GL11.GL_COLOR_CLEAR_VALUE, clearColour);
            GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, colourMask);
            polygonOffset = GL11.glIsEnabled(GL11.GL_POLYGON_OFFSET_FILL);
            polygonFactor = GL11.glGetFloat(GL11.GL_POLYGON_OFFSET_FACTOR);
            polygonUnits = GL11.glGetFloat(GL11.GL_POLYGON_OFFSET_UNITS);
            depthTest = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
            depthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
            clearDepth = GL11.glGetDouble(GL11.GL_DEPTH_CLEAR_VALUE);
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
            // By its own method first, so that Iris knows the player's picture is the one being drawn again.
            Minecraft.getInstance().getMainRenderTarget().bindWrite(false);
            GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFramebuffer);
            RenderSystem.viewport(viewport[0], viewport[1], viewport[2], viewport[3]);
            RenderSystem.enableScissor(scissorBox[0], scissorBox[1], scissorBox[2], scissorBox[3]);
            if (!scissor) RenderSystem.disableScissor();
            RenderSystem.polygonOffset(polygonFactor, polygonUnits);
            if (polygonOffset) RenderSystem.enablePolygonOffset();
            else RenderSystem.disablePolygonOffset();
            RenderSystem.clearColor(clearColour[0], clearColour[1], clearColour[2], clearColour[3]);
            RenderSystem.colorMask(colourMask.get(0) != 0, colourMask.get(1) != 0,
                    colourMask.get(2) != 0, colourMask.get(3) != 0);
            if (depthTest) {
                RenderSystem.enableDepthTest();
            } else {
                RenderSystem.disableDepthTest();
            }
            RenderSystem.depthMask(depthMask);
            RenderSystem.clearDepth(clearDepth);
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

    /**
     * Render-thread state a level render writes and nothing restores: the shader light directions
     * (view space, so the hand drawn after the pass was lit from the hull camera's frame), the shader
     * fog colour and range, {@code FogRenderer}'s underwater biome-fog easing (target, previous and
     * change time, which {@code setupColor} resets or restarts for the hull camera), the clear colour,
     * the cull frustum, the chunk compiler's camera (which orders compiles and sorts newly built
     * translucent geometry), and the entity and block-entity dispatchers' cameras (name tags and
     * billboards face whichever camera prepared them last).
     */
    private static final class SharedState {
        private final Vector3f light0 = new Vector3f();
        private final Vector3f light1 = new Vector3f();
        private final float[] fogColour = new float[4];
        private final float[] clearColour = new float[4];
        private float fogStart;
        private float fogEnd;
        private FogShape fogShape;
        private int targetBiomeFog;
        private int previousBiomeFog;
        private long biomeChangedTime;
        private Frustum cullingFrustum;
        private Vec3 compileCamera;

        private void capture(LevelRendererAccessor level) {
            Vector3f[] lights = RenderSystemAccessor.voidcraft$shaderLightDirections();
            light0.set(lights[0]);
            light1.set(lights[1]);
            System.arraycopy(RenderSystem.getShaderFogColor(), 0, fogColour, 0, fogColour.length);
            GL11.glGetFloatv(GL11.GL_COLOR_CLEAR_VALUE, clearColour);
            fogStart = RenderSystem.getShaderFogStart();
            fogEnd = RenderSystem.getShaderFogEnd();
            fogShape = RenderSystem.getShaderFogShape();
            targetBiomeFog = FogRendererAccessor.voidcraft$targetBiomeFog();
            previousBiomeFog = FogRendererAccessor.voidcraft$previousBiomeFog();
            biomeChangedTime = FogRendererAccessor.voidcraft$biomeChangedTime();
            cullingFrustum = level.voidcraft$cullingFrustum();
            ChunkRenderDispatcher compiler = level.voidcraft$chunkRenderDispatcher();
            compileCamera = compiler == null ? null : compiler.getCameraPosition();
        }

        private void restore(Minecraft client, LevelRendererAccessor level, Camera mainCamera) {
            RenderSystem.setShaderLights(new Vector3f(light0), new Vector3f(light1));
            RenderSystem.setShaderFogColor(fogColour[0], fogColour[1], fogColour[2], fogColour[3]);
            RenderSystem.setShaderFogStart(fogStart);
            RenderSystem.setShaderFogEnd(fogEnd);
            if (fogShape != null) {
                RenderSystem.setShaderFogShape(fogShape);
            }
            FogRendererAccessor.voidcraft$setTargetBiomeFog(targetBiomeFog);
            FogRendererAccessor.voidcraft$setPreviousBiomeFog(previousBiomeFog);
            FogRendererAccessor.voidcraft$setBiomeChangedTime(biomeChangedTime);
            RenderSystem.clearColor(clearColour[0], clearColour[1], clearColour[2], clearColour[3]);
            level.voidcraft$setCullingFrustum(cullingFrustum);
            ChunkRenderDispatcher compiler = level.voidcraft$chunkRenderDispatcher();
            if (compiler != null && compileCamera != null) {
                compiler.setCamera(compileCamera);
            }
            if (client.level != null && mainCamera.isInitialized()) {
                client.getEntityRenderDispatcher().prepare(client.level, mainCamera, client.crosshairPickEntity);
                client.getBlockEntityRenderDispatcher().prepare(client.level, mainCamera, client.hitResult);
            }
            cullingFrustum = null;
            compileCamera = null;
        }
    }

    /** The level renderer's visibility fields, through the client mixin accessor. */
    private record LevelFields(LevelRendererAccessor level)
            implements SecondaryPassVisibility.Fields<ChunkRenderDispatcher.RenderChunk> {

        @Override
        public double prevCamX() {
            return level.voidcraft$prevCamX();
        }

        @Override
        public double prevCamY() {
            return level.voidcraft$prevCamY();
        }

        @Override
        public double prevCamZ() {
            return level.voidcraft$prevCamZ();
        }

        @Override
        public void prevCam(double x, double y, double z) {
            level.voidcraft$setPrevCamX(x);
            level.voidcraft$setPrevCamY(y);
            level.voidcraft$setPrevCamZ(z);
        }

        @Override
        public double prevCamRotX() {
            return level.voidcraft$prevCamRotX();
        }

        @Override
        public double prevCamRotY() {
            return level.voidcraft$prevCamRotY();
        }

        @Override
        public void prevCamRot(double x, double y) {
            level.voidcraft$setPrevCamRotX(x);
            level.voidcraft$setPrevCamRotY(y);
        }

        @Override
        public boolean needsFullUpdate() {
            return level.voidcraft$needsFullRenderChunkUpdate();
        }

        @Override
        public void needsFullUpdate(boolean value) {
            level.voidcraft$setNeedsFullRenderChunkUpdate(value);
        }

        @Override
        public long nextFullUpdateMillis() {
            return level.voidcraft$nextFullUpdateMillis().get();
        }

        @Override
        public void nextFullUpdateMillis(long value) {
            level.voidcraft$nextFullUpdateMillis().set(value);
        }

        @Override
        public double transparentOldX() {
            return level.voidcraft$xTransparentOld();
        }

        @Override
        public double transparentOldY() {
            return level.voidcraft$yTransparentOld();
        }

        @Override
        public double transparentOldZ() {
            return level.voidcraft$zTransparentOld();
        }

        @Override
        public void transparentOld(double x, double y, double z) {
            level.voidcraft$setXTransparentOld(x);
            level.voidcraft$setYTransparentOld(y);
            level.voidcraft$setZTransparentOld(z);
        }

        @Override
        public Queue<ChunkRenderDispatcher.RenderChunk> recentlyCompiled() {
            return level.voidcraft$recentlyCompiledChunks();
        }
    }
}
