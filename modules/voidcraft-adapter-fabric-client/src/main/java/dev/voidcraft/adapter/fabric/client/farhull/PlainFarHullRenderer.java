package dev.voidcraft.adapter.fabric.client.farhull;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.model.farhull.FarHullLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;

/**
 * The first, plain far-hull renderer (Issue #999): each level one static vertex buffer of coloured quads, drawn with
 * vanilla's position-colour shader. Faces are shaded by direction as vanilla shades blocks (top brightest, bottom
 * darkest), lit cells at full brightness; no fog, so a hull is seen as far as she is sent. Culling is off: the quads'
 * winding is not relied on. It is meant to be replaced by a better-looking one behind {@link FarHullRenderer}.
 */
public final class PlainFarHullRenderer implements FarHullRenderer {
    /** Brightness by face: -x, +x, -y, +y, -z, +z (vanilla's block shading). */
    private static final float[] SHADE = {0.6f, 0.6f, 0.5f, 1.0f, 0.8f, 0.8f};
    private static final int VERTEX_BYTES = 16;

    /** A level with no faces: nothing to draw. */
    private static final Mesh EMPTY = new Mesh() {
        @Override
        public long bytes() {
            return 0;
        }

        @Override
        public void close() {
        }
    };

    private Frame frame;
    private ShaderInstance shader;

    private record GpuMesh(VertexBuffer buffer, long bytes) implements Mesh {
        @Override
        public void close() {
            buffer.close();
        }
    }

    @Override
    public Mesh upload(FarHullLevel level) {
        RenderSystem.assertOnRenderThread();
        if (level.quadCount() == 0) {
            return EMPTY;
        }
        BufferBuilder builder = Tesselator.getInstance().getBuilder();
        builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        float cell = level.cellSize();
        float[] corner = new float[3];
        int[][] uv = new int[4][2];
        for (int quad = 0; quad < level.quadCount(); quad++) {
            int face = level.face(quad);
            int a = face / 2;
            int u = (a + 1) % 3;
            int v = (a + 2) % 3;
            int colour = level.paletteColour(level.colour(quad));
            boolean lit = (colour & FarHullLevel.LIT) != 0;
            float shade = lit ? 1.0f : SHADE[face];
            int red = Math.min(255, Math.round(((colour >> 16) & 255) * shade));
            int green = Math.min(255, Math.round(((colour >> 8) & 255) * shade));
            int blue = Math.min(255, Math.round((colour & 255) * shade));
            int u0 = level.u0(quad);
            int v0 = level.v0(quad);
            int u1 = u0 + level.w(quad);
            int v1 = v0 + level.h(quad);
            uv[0][0] = u0;
            uv[0][1] = v0;
            uv[1][0] = u1;
            uv[1][1] = v0;
            uv[2][0] = u1;
            uv[2][1] = v1;
            uv[3][0] = u0;
            uv[3][1] = v1;
            for (int[] point : uv) {
                corner[a] = level.plane(quad) * cell;
                corner[u] = point[0] * cell;
                corner[v] = point[1] * cell;
                builder.vertex(corner[0], corner[1], corner[2]).color(red, green, blue, 255).endVertex();
            }
        }
        VertexBuffer buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
        buffer.bind();
        buffer.upload(builder.end());
        VertexBuffer.unbind();
        return new GpuMesh(buffer, (long) level.quadCount() * 4 * VERTEX_BYTES);
    }

    @Override
    public void begin(Frame frame) {
        this.frame = frame;
        this.shader = GameRenderer.getPositionColorShader();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.disableCull();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
    }

    @Override
    public void draw(Mesh mesh, Draw draw) {
        if (shader == null || !(mesh instanceof GpuMesh gpu)) {
            return;
        }
        if (draw.alpha() < 1f) {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
        }
        RenderSystem.setShaderColor(1f, 1f, 1f, draw.alpha());
        gpu.buffer().bind();
        gpu.buffer().drawWithShader(draw.modelView(), frame.projection(), shader);
        if (draw.alpha() < 1f) {
            RenderSystem.disableBlend();
        }
    }

    @Override
    public void end() {
        VertexBuffer.unbind();
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        RenderSystem.enableCull();
        frame = null;
        shader = null;
    }
}
