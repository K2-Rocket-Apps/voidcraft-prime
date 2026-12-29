package dev.voidcraft.adapter.fabric.client.farhull;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.space.SpaceSunlightPass;
import dev.voidcraft.model.farhull.FarHullLevel;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.joml.Vector3f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Draws far hulls lit: a side to the sun and a side in shade as the ships near by have, plating that shows as she comes
 * closer, a glint along the metal, windows and engines that hold their own light, and in air the haze of the distance.
 * While its shader is not loaded {@link PlainFarHullRenderer} draws instead: a level uploaded then is uploaded plain
 * only, and a mesh of the form that no longer fits once the shader comes or goes says it is {@link Mesh#stale}, for
 * {@link FarHullPass} to upload again inside its budget. Nothing is uploaded while drawing.
 */
public final class LitFarHullRenderer implements FarHullRenderer {
    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/far-hull");
    private static final int VERTEX_BYTES = DefaultVertexFormat.POSITION_COLOR_NORMAL.getVertexSize();

    /** In no warp: nothing of her cut off, and no light of it on her. */
    private static final Passing WHOLE = new Passing(new org.joml.Vector4f(0, 0, 0, -1), new Vector3f(),
            new Vector3f());

    private static ShaderInstance loaded;

    private final PlainFarHullRenderer plain = new PlainFarHullRenderer();
    private ShaderInstance shader;
    private Frame frame;
    private boolean plainBegun;

    /** The vertices for the shader. */
    private record Gpu(VertexBuffer buffer, long bytes) implements Mesh {
        @Override
        public void close() {
            buffer.close();
        }
    }

    /** One level, for the shader or plain, whichever was loaded when it went up; every byte of either is counted. */
    static final class LitMesh implements Mesh {
        private final int quads;
        private final Mesh lit;
        private final Mesh plain;

        LitMesh(int quads, Mesh lit, Mesh plain) {
            this.quads = quads;
            this.lit = lit;
            this.plain = plain;
        }

        @Override
        public long bytes() {
            return (lit == null ? 0 : lit.bytes()) + (plain == null ? 0 : plain.bytes());
        }

        @Override
        public boolean stale() {
            return staleFor(loaded != null);
        }

        /** @return whether, with the shader loaded or not, this is not the form it would be uploaded in */
        boolean staleFor(boolean shaderLoaded) {
            return quads > 0 && (shaderLoaded ? lit == null : plain == null);
        }

        @Override
        public void close() {
            if (lit != null) {
                lit.close();
            }
            if (plain != null) {
                plain.close();
            }
        }
    }

    /**
     * The {@code Share} uniform of far_hull.fsh: from where to where the sunlight pass hands over to the shader,
     * whether it shares at all, and whether the shader lights everything alone.
     */
    static float[] share(Lighting lighting) {
        boolean never = lighting == Lighting.NONE;
        return new float[] {never ? 1.0e9f : SpaceSunlightPass.FAR_START, never ? 2.0e9f : SpaceSunlightPass.FAR_END,
            lighting == Lighting.SHARED ? 1f : 0f, lighting == Lighting.OWN ? 1f : 0f};
    }

    /** Registers the shader. Called once at client start. */
    static void register() {
        CoreShaderRegistrationCallback.EVENT.register(context -> {
            loaded = null;
            try {
                context.register(new ResourceLocation("voidcraft", "far_hull"),
                        DefaultVertexFormat.POSITION_COLOR_NORMAL, made -> loaded = made);
            } catch (Exception | LinkageError failure) {
                LOG.error("The far hulls' shader did not load; they are drawn plainly", failure);
            }
        });
    }

    @Override
    public Mesh upload(FarHullLevel level) {
        RenderSystem.assertOnRenderThread();
        if (level.quadCount() == 0) {
            return new LitMesh(0, null, null);
        }
        if (loaded == null) {
            return new LitMesh(level.quadCount(), null, plain.upload(level));
        }
        BufferBuilder builder = Tesselator.getInstance().getBuilder();
        builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR_NORMAL);
        float cell = level.cellSize();
        float[] at = new float[3];
        float[] out = new float[3];
        for (int quad = 0; quad < level.quadCount(); quad++) {
            int axis = level.axis(quad);
            int u = (axis + 1) % 3;
            int v = (axis + 2) % 3;
            out[axis] = level.positive(quad) ? 1f : -1f;
            out[u] = 0f;
            out[v] = 0f;
            int colour = level.paletteColour(level.colour(quad));
            int lamp = (colour & FarHullLevel.LIT) != 0 ? 255 : 0;
            at[axis] = level.plane(quad) * cell;
            for (int corner = 0; corner < 4; corner++) {
                at[u] = (level.u0(quad) + (corner == 1 || corner == 2 ? level.w(quad) : 0)) * cell;
                at[v] = (level.v0(quad) + (corner >= 2 ? level.h(quad) : 0)) * cell;
                builder.vertex(at[0], at[1], at[2]).color(colour >> 16 & 255, colour >> 8 & 255, colour & 255, lamp)
                        .normal(out[0], out[1], out[2]).endVertex();
            }
        }
        VertexBuffer buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
        buffer.bind();
        buffer.upload(builder.end());
        VertexBuffer.unbind();
        return new LitMesh(level.quadCount(),
                new Gpu(buffer, (long) level.quadCount() * 4 * VERTEX_BYTES), null);
    }

    @Override
    public void begin(Frame frame) {
        this.frame = frame;
        shader = loaded;
        plainBegun = false;
        if (shader == null) {
            plainBegun = true;
            plain.begin(frame);
            return;
        }
        Sun sun = frame.sun();
        vector("Sun", sun.direction());
        vector("SunColor", sun.colour());
        vector("Haze", frame.skyColour());
        shader.safeGetUniform("Light").set(sun.visible(), sun.day(), frame.space() ? 1f : 0f);
        float[] share = share(frame.lighting());
        shader.safeGetUniform("Share").set(share[0], share[1], share[2], share[3]);
        RenderSystem.disableCull();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
    }

    private void vector(String name, Vector3f value) {
        shader.safeGetUniform(name).set(value.x, value.y, value.z);
    }

    @Override
    public void draw(Mesh mesh, Draw draw) {
        LitMesh made = (LitMesh) mesh;
        if (shader != null && made.lit instanceof Gpu gpu) {
            Passing passing = draw.passing() == null ? WHOLE : draw.passing();
            shader.safeGetUniform("Cut").set(passing.cut().x, passing.cut().y, passing.cut().z, passing.cut().w);
            vector("Lamp", passing.lamp());
            vector("LampColor", passing.light());
            gpu.buffer().bind();
            gpu.buffer().drawWithShader(draw.modelView(), frame.projection(), shader);
            return;
        }
        // Uploaded while the shader was not loaded: plain until the pass uploads it again. One uploaded lit with
        // the shader gone since has no plain form yet, and is not drawn until then.
        if (made.plain != null) {
            if (!plainBegun) {
                plainBegun = true;
                plain.begin(frame);
            }
            plain.draw(made.plain, draw);
        }
    }

    @Override
    public void end() {
        if (plainBegun) {
            plain.end();
            plainBegun = false;
        }
        VertexBuffer.unbind();
        // Drawing with a shader that declares a blend turns blending on.
        RenderSystem.disableBlend();
        RenderSystem.enableCull();
        shader = null;
        frame = null;
    }
}
