package dev.voidcraft.adapter.fabric.client.viewscreen;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.bridge.ViewscreenBlock;
import dev.voidcraft.adapter.fabric.bridge.ViewscreenBlockEntity;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.client.viewscreen.ViewscreenPresentation;
import java.util.Optional;
import java.util.OptionalInt;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.core.Direction;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;

/** Draws one tile's portion of a pooled exterior render target on its outward face. */
public final class ViewscreenBlockEntityRenderer implements BlockEntityRenderer<ViewscreenBlockEntity> {

    private static final float FACE_OFFSET = 0.002f;
    private static final float[] NORMAL_TINT = {1.0f, 1.0f, 1.0f, 1.0f};
    private static final float[] DEGRADED_TINT = {1.0f, 0.72f, 0.45f, 1.0f};
    private static final SurfaceState SURFACE_STATE = new SurfaceState();

    @Override
    public void render(
            ViewscreenBlockEntity screen,
            float partialTick,
            PoseStack poses,
            MultiBufferSource buffers,
            int packedLight,
            int packedOverlay) {
        if (ViewscreenWorldRenderer.isSecondaryPass()) {
            // A secondary world render must never see its own display and recursively request a
            // third camera. The retained texture is deliberately not drawn into the target either.
            return;
        }
        Optional<ViewscreenRenderer.SubmittedPanel> panel = ViewscreenRenderer.submit(screen);
        OptionalInt texture = panel.isPresent()
                ? ViewscreenRenderer.textureFor(panel.orElseThrow().panelId())
                : OptionalInt.empty();
        Direction facing = screen.getBlockState().getValue(ViewscreenBlock.FACING);
        Matrix4f matrix = poses.last().pose();
        if (texture.isPresent()) {
            drawTexture(
                    matrix,
                    facing,
                    panel.orElseThrow().tile(),
                    texture.getAsInt(),
                    screen.signal().ordinal());
        } else {
            drawStatus(matrix, facing, screen);
        }
    }

    private static void drawTexture(
            Matrix4f matrix,
            Direction facing,
            ViewscreenPanelFinder.PanelTile tile,
            int texture,
            int signalOrdinal) {
        float[] tint = signalOrdinal == dev.voidcraft.model.viewscreen.ViewscreenSignalState.DEGRADED.ordinal()
                ? DEGRADED_TINT
                : NORMAL_TINT;
        SURFACE_STATE.capture();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        try {
            RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
            RenderSystem.setShaderTexture(0, texture);
            Tesselator tesselator = Tesselator.getInstance();
            BufferBuilder buffer = tesselator.getBuilder();
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
            try {
                appendTextureFace(buffer, matrix, facing, tile, tint);
            } finally {
                tesselator.end();
            }
        } finally {
            SURFACE_STATE.restore();
        }
    }

    private static void drawStatus(Matrix4f matrix, Direction facing, ViewscreenBlockEntity screen) {
        int color = ViewscreenPresentation.statusArgb(screen.signal());
        if (screen.signal() == dev.voidcraft.model.viewscreen.ViewscreenSignalState.DEGRADED
                && AccessibilityHolder.get().motionReduced()) {
            // A steady amber field is the motion-reduced equivalent of degraded scanlines; the
            // full-screen display supplies the translated text alternative.
            color = 0xFF4B331D;
        }
        SURFACE_STATE.capture();
        RenderSystem.disableCull();
        try {
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            Tesselator tesselator = Tesselator.getInstance();
            BufferBuilder buffer = tesselator.getBuilder();
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            try {
                appendColourFace(buffer, matrix, facing, color);
            } finally {
                tesselator.end();
            }
        } finally {
            SURFACE_STATE.restore();
        }
    }

    private static void appendTextureFace(
            BufferBuilder buffer,
            Matrix4f matrix,
            Direction facing,
            ViewscreenPanelFinder.PanelTile tile,
            float[] tint) {
        float u0 = tile.u0();
        float u1 = tile.u1();
        float v0 = tile.v0();
        float v1 = tile.v1();
        switch (facing) {
            case NORTH -> textured(buffer, matrix, 1, 0, -FACE_OFFSET, u0, v1, tint,
                    0, 0, -FACE_OFFSET, u1, v1,
                    0, 1, -FACE_OFFSET, u1, v0,
                    1, 1, -FACE_OFFSET, u0, v0);
            case SOUTH -> textured(buffer, matrix, 0, 0, 1 + FACE_OFFSET, u0, v1, tint,
                    1, 0, 1 + FACE_OFFSET, u1, v1,
                    1, 1, 1 + FACE_OFFSET, u1, v0,
                    0, 1, 1 + FACE_OFFSET, u0, v0);
            case WEST -> textured(buffer, matrix, -FACE_OFFSET, 0, 0, u0, v1, tint,
                    -FACE_OFFSET, 0, 1, u1, v1,
                    -FACE_OFFSET, 1, 1, u1, v0,
                    -FACE_OFFSET, 1, 0, u0, v0);
            case EAST -> textured(buffer, matrix, 1 + FACE_OFFSET, 0, 1, u0, v1, tint,
                    1 + FACE_OFFSET, 0, 0, u1, v1,
                    1 + FACE_OFFSET, 1, 0, u1, v0,
                    1 + FACE_OFFSET, 1, 1, u0, v0);
            case UP, DOWN -> throw new IllegalArgumentException("viewscreen must be horizontal");
        }
    }

    private static void appendColourFace(BufferBuilder buffer, Matrix4f matrix, Direction facing, int argb) {
        float red = ((argb >> 16) & 0xFF) / 255.0f;
        float green = ((argb >> 8) & 0xFF) / 255.0f;
        float blue = (argb & 0xFF) / 255.0f;
        float alpha = ((argb >>> 24) & 0xFF) / 255.0f;
        switch (facing) {
            case NORTH -> coloured(buffer, matrix, red, green, blue, alpha,
                    1, 0, -FACE_OFFSET, 0, 0, -FACE_OFFSET,
                    0, 1, -FACE_OFFSET, 1, 1, -FACE_OFFSET);
            case SOUTH -> coloured(buffer, matrix, red, green, blue, alpha,
                    0, 0, 1 + FACE_OFFSET, 1, 0, 1 + FACE_OFFSET,
                    1, 1, 1 + FACE_OFFSET, 0, 1, 1 + FACE_OFFSET);
            case WEST -> coloured(buffer, matrix, red, green, blue, alpha,
                    -FACE_OFFSET, 0, 0, -FACE_OFFSET, 0, 1,
                    -FACE_OFFSET, 1, 1, -FACE_OFFSET, 1, 0);
            case EAST -> coloured(buffer, matrix, red, green, blue, alpha,
                    1 + FACE_OFFSET, 0, 1, 1 + FACE_OFFSET, 0, 0,
                    1 + FACE_OFFSET, 1, 0, 1 + FACE_OFFSET, 1, 1);
            case UP, DOWN -> throw new IllegalArgumentException("viewscreen must be horizontal");
        }
    }

    private static void textured(
            BufferBuilder buffer,
            Matrix4f matrix,
            float x0, float y0, float z0, float u0, float v0, float[] tint,
            float x1, float y1, float z1, float u1, float v1,
            float x2, float y2, float z2, float u2, float v2,
            float x3, float y3, float z3, float u3, float v3) {
        vertex(buffer, matrix, x0, y0, z0, u0, v0, tint);
        vertex(buffer, matrix, x1, y1, z1, u1, v1, tint);
        vertex(buffer, matrix, x2, y2, z2, u2, v2, tint);
        vertex(buffer, matrix, x3, y3, z3, u3, v3, tint);
    }

    private static void vertex(
            BufferBuilder buffer, Matrix4f matrix, float x, float y, float z, float u, float v, float[] tint) {
        buffer.vertex(matrix, x, y, z).uv(u, v).color(tint[0], tint[1], tint[2], tint[3]).endVertex();
    }

    private static void coloured(
            BufferBuilder buffer,
            Matrix4f matrix,
            float red, float green, float blue, float alpha,
            float x0, float y0, float z0,
            float x1, float y1, float z1,
            float x2, float y2, float z2,
            float x3, float y3, float z3) {
        colourVertex(buffer, matrix, x0, y0, z0, red, green, blue, alpha);
        colourVertex(buffer, matrix, x1, y1, z1, red, green, blue, alpha);
        colourVertex(buffer, matrix, x2, y2, z2, red, green, blue, alpha);
        colourVertex(buffer, matrix, x3, y3, z3, red, green, blue, alpha);
    }

    private static void colourVertex(
            BufferBuilder buffer,
            Matrix4f matrix,
            float x, float y, float z,
            float red, float green, float blue, float alpha) {
        buffer.vertex(matrix, x, y, z).color(red, green, blue, alpha).endVertex();
    }

    /** Restores the outer block-entity renderer's state rather than assuming default state. */
    private static final class SurfaceState {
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
