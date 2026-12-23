package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.adapter.fabric.client.space.SpaceVisualSettings;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.warp.BorePlain;
import dev.voidcraft.client.warp.BoreUniforms;
import dev.voidcraft.client.warp.BoreView;
import dev.voidcraft.client.warp.WarpConductor;
import dev.voidcraft.client.warp.WarpSkyLook;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.level.Level;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/**
 * Draws the bore over the space sky, before any block (Boreshot, ADR-0171 Amendment 8): one screen-filling square with
 * {@code warp_sky} in the ship's own axes, so it is right through every window, on her hull, in third person and on a
 * viewscreen. The player's own picture is drawn into a buffer of its own and laid over the stars with its edges
 * softened; a viewscreen and Fast graphics draw the cheaper version straight in. Under a shader pack, or without the
 * shader, {@link BorePlain} is drawn with one of the game's own shaders instead.
 *
 * <p>Everything here is made once and used again; {@link #tick} frees the one buffer when it is not. The caller puts
 * back the blend, the depth mask, the culling and the shader colour.
 */
final class WarpSkyPass {

    /** {@code -Dvoidcraft.warp.sky=plain} draws the version without the shader, to look at it without a shader pack. */
    private static final boolean PLAIN = "plain".equalsIgnoreCase(System.getProperty("voidcraft.warp.sky"));

    private static final BoreView VIEW = new BoreView();
    private static final BorePlain WALLS = new BorePlain();
    private static final Matrix4f CLIP = new Matrix4f();
    private static final Matrix4f HER = new Matrix4f();
    private static final Matrix4f TURN = new Matrix4f();
    private static final float[] COLUMNS = new float[16];
    private static final int[] PORT = new int[4];
    private static final ToShader UNIFORMS = new ToShader();
    /** How long the buffer is kept after it was last drawn into, ticks. */
    static final int KEPT_TICKS = 40;
    static RenderTarget picture;
    /** Ticks since the buffer was drawn into. */
    static int idle;

    private WarpSkyPass() {
    }

    /**
     * @param frame what the conductor says; shown
     * @param ship the ship it is about
     * @param pose the sky pass's pose
     * @param projection the picture's projection
     * @param fancy whether the player's graphics are better than Fast
     */
    static void draw(WarpConductor.Frame frame, long ship, Matrix4f pose, Matrix4f projection, boolean fancy) {
        boolean secondary = RenderPass.secondary();
        // A viewscreen's picture is the mod's own, and no pack's.
        WarpSkyLook look = WarpSkyLook.of(frame.shown, WarpShaders.sky() != null && !PLAIN,
                !secondary && SpaceVisualSettings.shaderPackActive(), secondary, fancy);
        if (look.kind() == WarpSkyLook.Kind.NONE) {
            return;
        }
        pointAlong(frame, ship);
        if (look.kind() == WarpSkyLook.Kind.PLAIN) {
            plain(frame, pose);
            return;
        }
        CLIP.set(projection).mul(RenderSystem.getModelViewMatrix()).mul(pose).get(COLUMNS);
        if (!VIEW.look(COLUMNS, Math.max(1, RenderPass.viewportHeightPixels()))) {
            return;
        }
        UNIFORMS.shader = WarpShaders.sky();
        BoreUniforms.write(frame, VIEW, look, UNIFORMS);
        UNIFORMS.shader = null;
        RenderSystem.disableDepthTest();
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        if (look.smooth() && WarpShaders.smooth() != null) {
            smoothed();
        } else {
            RenderSystem.setShader(WarpShaders::sky);
            square();
        }
        RenderSystem.enableDepthTest();
    }

    /** Her own axes when her hull is here; her course on the level when only the record is. */
    private static void pointAlong(WarpConductor.Frame frame, long ship) {
        Level level = Minecraft.getInstance().level;
        Matrix4dc hull = level == null ? null : VsClientShipTransforms.renderShipToWorld(level, ship).orElse(null);
        if (hull == null || !VIEW.along(hull.m20(), hull.m21(), hull.m22(), hull.m10(), hull.m11(), hull.m12())) {
            VIEW.along(frame.headingX, 0, frame.headingZ, 0, 1, 0);
        }
    }

    /** The bore into a buffer of its own, then over the stars with its edges softened. */
    private static void smoothed() {
        int[] port = PORT;
        int drawn = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, port);
        int texture = RenderSystem.getShaderTexture(0);
        if (picture == null || picture.width != port[2] || picture.height != port[3]) {
            release();
            picture = new TextureTarget(port[2], port[3], false, Minecraft.ON_OSX);
            picture.setFilterMode(GL11.GL_LINEAR);
            picture.setClearColor(0, 0, 0, 0);
        }
        idle = 0;
        picture.clear(Minecraft.ON_OSX);
        picture.bindWrite(true);
        RenderSystem.setShader(WarpShaders::sky);
        square();
        GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawn);
        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
        RenderSystem.viewport(port[0], port[1], port[2], port[3]);
        RenderSystem.setShaderTexture(0, picture.getColorTextureId());
        WarpShaders.smooth().safeGetUniform("uTexel").set(1f / port[2], 1f / port[3]);
        RenderSystem.setShader(WarpShaders::smooth);
        square();
        RenderSystem.setShaderTexture(0, texture);
    }

    /** A square over the whole picture, in clip space. */
    static void square() {
        Tesselator tesselator = Tesselator.getInstance();
        BufferBuilder buffer = tesselator.getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
        buffer.vertex(-1.0f, -1.0f, 0.0f).endVertex();
        buffer.vertex(1.0f, -1.0f, 0.0f).endVertex();
        buffer.vertex(1.0f, 1.0f, 0.0f).endVertex();
        buffer.vertex(-1.0f, 1.0f, 0.0f).endVertex();
        tesselator.end();
    }

    private static void plain(WarpConductor.Frame frame, Matrix4f pose) {
        // Right, up and ahead of the ship as the columns of the matrix her walls are placed by.
        HER.set(pose).mul(TURN.set(VIEW.axis(0, 0), VIEW.axis(0, 1), VIEW.axis(0, 2), 0,
                VIEW.axis(1, 0), VIEW.axis(1, 1), VIEW.axis(1, 2), 0,
                VIEW.axis(2, 0), VIEW.axis(2, 1), VIEW.axis(2, 2), 0, 0, 0, 0, 1));
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        // A pack gets these colours as sky, and paints its own over them, or as lightning, and keeps them.
        RenderSystem.setShader(BorePlain.paint(SpaceVisualSettings.shaderPackActive()) == BorePlain.Paint.LIGHTNING
                ? GameRenderer::getRendertypeLightningShader : GameRenderer::getPositionColorShader);
        Tesselator tesselator = Tesselator.getInstance();
        BufferBuilder buffer = tesselator.getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        try {
            WALLS.build(frame, TO_BUFFER);
        } finally {
            tesselator.end();
        }
    }

    private static final BorePlain.Sink TO_BUFFER = (corners, colours) -> {
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        for (int i = 0; i < 4; i++) {
            float x = corners[i * 3];
            float y = corners[i * 3 + 1];
            float z = corners[i * 3 + 2];
            buffer.vertex(HER.m00() * x + HER.m10() * y + HER.m20() * z + HER.m30(),
                    HER.m01() * x + HER.m11() * y + HER.m21() * z + HER.m31(),
                    HER.m02() * x + HER.m12() * y + HER.m22() * z + HER.m32())
                    .color(colours[i * 4], colours[i * 4 + 1], colours[i * 4 + 2], colours[i * 4 + 3]).endVertex();
        }
    };

    /** One client tick, between two frames: a buffer nobody draws into any more goes, the warp over or her far away. */
    static void tick() {
        if (picture != null && ++idle >= KEPT_TICKS) {
            release();
        }
    }

    /**
     * Frees the buffer: a resource reload, a disconnect, another window size, or nobody drawing into it. The game then
     * has the window bound to draw into, so in the middle of a frame only {@link #smoothed} may, which binds the
     * picture again.
     */
    static void release() {
        if (picture != null) {
            picture.destroyBuffers();
            picture = null;
        }
    }

    /** Sets a loaded shader's uniforms by name; one the driver dropped as unused is passed over. */
    private static final class ToShader implements BoreUniforms.Sink {

        private ShaderInstance shader;

        @Override
        public void whole(String name, int value) {
            shader.safeGetUniform(name).set(value);
        }

        @Override
        public void number(String name, float value) {
            shader.safeGetUniform(name).set(value);
        }

        @Override
        public void numbers(String name, float[] values) {
            shader.safeGetUniform(name).set(values);
        }

        @Override
        public void matrix(String name, float[] columns) {
            shader.safeGetUniform(name).set(columns);
        }
    }
}
