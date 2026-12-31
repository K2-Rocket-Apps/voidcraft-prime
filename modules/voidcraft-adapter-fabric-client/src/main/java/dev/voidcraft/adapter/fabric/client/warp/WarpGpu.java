package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.shaders.BlendMode;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL32;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Draws the warp with its shaders ({@link WarpShaders}): fixed meshes the shaders shape (a unit ball for the bubble
 * wall and warp space, the Movie's mesh of spokes and rings for the strings), camera-facing strips and soft lights for
 * the trails and flashes, and the Movie's glow pass, which blooms the warp's light into a soft halo.
 *
 * <p>Every method answers whether it drew: false means its shader is not loaded (or just failed) and the caller draws
 * the CPU look instead. Everything is additive light, blended {@code ONE, ONE_MINUS_SRC_COLOR} as the Movie blends it,
 * depth-tested against the world and writing no depth. Render thread only.
 */
final class WarpGpu {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/warp-gpu");
    /** {@code -Dvoidcraft.warp.bloom=off} turns the glow pass off. */
    private static final boolean BLOOM_ON = !"off".equalsIgnoreCase(System.getProperty("voidcraft.warp.bloom"));
    /** How far the bubble mesh is cut round and down: the Movie's 72 by 44. */
    private static final int BALL_AROUND = 72;
    private static final int BALL_DOWN = 44;

    /**
     * The blend every warp shader's JSON declares, vanilla's own. A shader changes the blend as it is bound only when
     * its mode differs from the last one bound, so with this one applied first, binding a warp shader leaves alone the
     * blend this class then sets. Declaring none switched blending off for the draw: black strings, a brown viewscreen.
     */
    private static final BlendMode DECLARED = new BlendMode(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA,
            GL14.GL_FUNC_ADD);
    private static final BlendMode OPAQUE = new BlendMode();

    private static VertexBuffer ball;
    private static VertexBuffer netMesh;
    private static VertexBuffer square;
    private static VertexBuffer cubes;
    private static VertexBuffer polar;
    private static VertexBuffer comet;
    private static VertexBuffer tube;
    /** The Movie's blocks. */
    private static final int CUBES = 360;
    private static boolean netFast;
    private static boolean bloomBroken;
    private static RenderTarget layer;
    private static RenderTarget quarterA;
    private static RenderTarget quarterB;
    private static RenderTarget sixteenthA;
    private static RenderTarget sixteenthB;
    private static boolean layered;

    private WarpGpu() {
    }

    /** The shaders were reloaded: the meshes are rebuilt when next drawn. */
    static void reloaded() {
        RenderSystem.recordRenderCall(() -> {
            if (ball != null) {
                ball.close();
                ball = null;
            }
            if (netMesh != null) {
                netMesh.close();
                netMesh = null;
            }
            if (square != null) {
                square.close();
                square = null;
            }
            if (cubes != null) {
                cubes.close();
                cubes = null;
            }
            bloomBroken = false;
        });
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The bubble wall and warp space

    /**
     * One bubble wall.
     *
     * @param pose the camera's pose (camera-relative world)
     * @param centre its middle, camera-relative
     * @param axes its three half-axes, across, up and along her bow (the reveal sweeps down the third)
     * @param seconds the clock
     * @param alpha how much of it there is
     * @param inside how bright its inside glows, for her own crew
     * @param reveal how far it has swept over her from the bow
     * @param col its colour
     * @return whether it was drawn
     */
    static boolean wall(Matrix4f pose, double[] centre, double[][] axes, double seconds, double alpha, double inside,
            double reveal, float[] col) {
        ShaderInstance shader = WarpShaders.wall;
        if (shader == null) {
            return false;
        }
        if (alpha <= 0.002) {
            return true;
        }
        try {
            shader.safeGetUniform("Center").set((float) centre[0], (float) centre[1], (float) centre[2]);
            shader.safeGetUniform("AxisX").set((float) axes[0][0], (float) axes[0][1], (float) axes[0][2]);
            shader.safeGetUniform("AxisY").set((float) axes[1][0], (float) axes[1][1], (float) axes[1][2]);
            shader.safeGetUniform("AxisZ").set((float) axes[2][0], (float) axes[2][1], (float) axes[2][2]);
            shader.safeGetUniform("Time").set((float) (seconds % 1000));
            shader.safeGetUniform("Alpha").set((float) alpha);
            shader.safeGetUniform("Inside").set((float) inside);
            shader.safeGetUniform("Reveal").set((float) reveal);
            shader.safeGetUniform("Col").set(col[0], col[1], col[2]);
            additive();
            VertexBuffer mesh = ball();
            mesh.bind();
            mesh.drawWithShader(new Matrix4f(RenderSystem.getModelViewMatrix()).mul(pose),
                    RenderSystem.getProjectionMatrix(),
                    shader);
            VertexBuffer.unbind();
            return true;
        } catch (RuntimeException | LinkageError failure) {
            VertexBuffer.unbind();
            WarpShaders.failed(shader, failure);
            return false;
        } finally {
            unclamp();
        }
    }

    /**
     * Warp space all round the camera, over the stars, as the Movie's sky shader draws it.
     *
     * @param pose the sky pass's pose (camera rotation only)
     * @param right her right, world
     * @param up her up, world
     * @param ahead her bow, world
     * @param seconds the clock
     * @param alpha how much of the sky it is
     * @return whether it was drawn
     */
    static boolean sky(Matrix4f pose, double[] right, double[] up, double[] ahead, double seconds, double alpha) {
        ShaderInstance shader = WarpShaders.sky;
        if (shader == null) {
            return false;
        }
        if (alpha <= 0.002) {
            return true;
        }
        try {
            shader.safeGetUniform("Right").set((float) right[0], (float) right[1], (float) right[2]);
            shader.safeGetUniform("Up").set((float) up[0], (float) up[1], (float) up[2]);
            shader.safeGetUniform("Ahead").set((float) ahead[0], (float) ahead[1], (float) ahead[2]);
            shader.safeGetUniform("Time").set((float) (seconds % 1000));
            shader.safeGetUniform("Alpha").set((float) Math.min(1, alpha));
            declareBlend();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableCull();
            RenderSystem.depthMask(false);
            VertexBuffer mesh = ball();
            mesh.bind();
            mesh.drawWithShader(new Matrix4f(RenderSystem.getModelViewMatrix()).mul(pose).scale(90),
                    RenderSystem.getProjectionMatrix(), shader);
            VertexBuffer.unbind();
            return true;
        } catch (RuntimeException | LinkageError failure) {
            VertexBuffer.unbind();
            WarpShaders.failed(shader, failure);
            return false;
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Transwarp

    /**
     * The transwarp tunnel all round the camera, over the stars.
     *
     * @param pose the sky pass's pose
     * @param right her right, world
     * @param up her up, world
     * @param ahead her bow, world
     * @param eye where the camera is in the tunnel, in its radii
     * @param seconds the clock
     * @param end how bright the light at its end is
     * @param alpha how much of the sky it is
     * @return whether it was drawn
     */
    static boolean tunnel(Matrix4f pose, double[] right, double[] up, double[] ahead, double[] eye, double seconds,
            double end, double alpha) {
        ShaderInstance shader = WarpShaders.tunnel;
        if (shader == null) {
            return false;
        }
        try {
            vector(shader, "Right", right);
            vector(shader, "Up", up);
            vector(shader, "Ahead", ahead);
            vector(shader, "Eye", eye);
            shader.safeGetUniform("Winding").set((float) Math.sin(seconds * 0.37),
                    (float) (Math.cos(seconds * 0.29) * 0.7));
            shader.safeGetUniform("Time").set((float) (seconds % 1000));
            shader.safeGetUniform("End").set((float) end);
            shader.safeGetUniform("Alpha").set((float) Math.min(1, alpha));
            declareBlend();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableCull();
            RenderSystem.depthMask(false);
            draw(ball(), new Matrix4f(pose).scale(90), shader);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            VertexBuffer.unbind();
            WarpShaders.failed(shader, failure);
            return false;
        }
    }

    /**
     * One hole in space: what is behind its gap is hidden, the light of its seams is added.
     *
     * @param pose the pose
     * @param at its middle, camera-relative
     * @param bx across it, unit
     * @param by up it, unit
     * @param bz the way she goes through it, unit
     * @param size metres in one of its radii
     * @param side 1 when the tunnel goes away from it along {@code bz}, -1 when it comes to it
     * @param seconds the clock
     * @param hole how it is now
     * @return whether it was drawn
     */
    static boolean hole(Matrix4f pose, double[] at, double[] bx, double[] by, double[] bz, double size, double side,
            double seconds, dev.voidcraft.client.warp.TranswarpMotion.Hole hole) {
        ShaderInstance shader = WarpShaders.hole;
        if (shader == null) {
            return false;
        }
        try {
            frame(shader, at, bx, by, bz, size);
            shader.safeGetUniform("Side").set((float) side);
            shader.safeGetUniform("Time").set((float) (seconds % 1000));
            shader.safeGetUniform("Open").set((float) hole.open());
            shader.safeGetUniform("Seams").set((float) hole.seams());
            shader.safeGetUniform("Square").set((float) hole.square());
            additive();
            RenderSystem.blendFunc(GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
            draw(square(), pose, shader);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            VertexBuffer.unbind();
            WarpShaders.failed(shader, failure);
            return false;
        } finally {
            unclamp();
        }
    }

    /**
     * One run of space's blocks. They are solid: they hide each other and whatever is behind them.
     *
     * @param pose the pose
     * @param at the hole's middle, camera-relative
     * @param bx across it, unit
     * @param by up it, unit
     * @param bz the way they go, unit
     * @param size metres in one of its radii
     * @param run what they do and when
     * @param open how far the hole is open
     * @return whether they were drawn
     */
    static boolean blocks(Matrix4f pose, double[] at, double[] bx, double[] by, double[] bz, double size,
            dev.voidcraft.client.warp.TranswarpMotion.Run run, double open) {
        ShaderInstance shader = WarpShaders.blocks;
        if (shader == null) {
            return false;
        }
        try {
            frame(shader, at, bx, by, bz, size);
            shader.safeGetUniform("Mode").set((float) run.what().ordinal());
            shader.safeGetUniform("Clock").set((float) run.clock());
            shader.safeGetUniform("Open").set((float) open);
            shader.safeGetUniform("Life").set((float) run.life());
            shader.safeGetUniform("Few").set((float) (run.few() * (fast() ? 0.5 : 1)));
            additive();
            RenderSystem.disableBlend();
            RenderSystem.depthMask(true);
            draw(cubes(), pose, shader);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            VertexBuffer.unbind();
            WarpShaders.failed(shader, failure);
            return false;
        } finally {
            unclamp();
            RenderSystem.depthMask(false);
            RenderSystem.enableBlend();
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Riptide

    /** The Movie's water: how it is tinted. */
    private static final float[] WATER = {0.20f, 0.62f, 1f};

    /**
     * One water with its splash. It hides what is behind it as clear water does; the splash is drawn over the sheet.
     *
     * @param pose the pose
     * @param at its middle, camera-relative
     * @param bx across it, unit
     * @param by up it, unit
     * @param bz the way she goes through it, unit
     * @param size metres in one of its units
     * @param water how it is now
     * @param neck how long the neck of water behind her is, in its units
     * @return whether it was drawn
     */
    static boolean water(Matrix4f pose, double[] at, double[] bx, double[] by, double[] bz, double size,
            dev.voidcraft.client.warp.RiptideMotion.Water water, double neck) {
        double mode = water.out() ? 1 : 0;
        return (water.sheet() <= 0.01
                        || liquid(WarpShaders.water, pose, at, bx, by, bz, size, mode, water, water.sheet(), 1))
                && (water.crown() <= 0.01
                        || liquid(WarpShaders.splash, pose, at, bx, by, bz, size, 0, water, water.crown(), 1))
                && (water.neck() <= 0.01 || neck <= 0
                        || liquid(WarpShaders.splash, pose, at, bx, by, bz, size, 1, water, water.neck(), neck));
    }

    private static boolean liquid(ShaderInstance shader, Matrix4f pose, double[] at, double[] bx, double[] by,
            double[] bz, double size, double mode, dev.voidcraft.client.warp.RiptideMotion.Water water, double strength,
            double neck) {
        if (shader == null) {
            return false;
        }
        try {
            frame(shader, at, bx, by, bz, size);
            shader.safeGetUniform("Mode").set((float) mode);
            shader.safeGetUniform("Clock").set((float) water.clock());
            shader.safeGetUniform("Neck").set((float) neck);
            shader.safeGetUniform("Strength").set((float) strength);
            shader.safeGetUniform("Tint").set(WATER[0], WATER[1], WATER[2]);
            additive();
            RenderSystem.blendFunc(GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
            polar = polar == null ? grid(56, 64) : polar;
            draw(polar, pose, shader);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            VertexBuffer.unbind();
            WarpShaders.failed(shader, failure);
            return false;
        } finally {
            unclamp();
        }
    }

    /**
     * The light wrapped round her hull and streaming off astern.
     *
     * @param pose the pose
     * @param h her hull as she is drawn
     * @param at her middle, camera-relative
     * @param slices her outline, bow to stern: sixteen of {x, y, half width, half height}, metres
     * @param stretch how long she is drawn
     * @param seconds the clock
     * @param tail how long the tail is, metres
     * @param alpha how much of it there is
     * @param reveal how far back from her bow it has come
     * @return whether it was drawn
     */
    static boolean skin(Matrix4f pose, WarpHull h, double[] at, float[] slices, double stretch, double seconds,
            double tail, double alpha, double reveal) {
        ShaderInstance shader = WarpShaders.skin;
        if (shader == null) {
            return false;
        }
        if (alpha <= 0.002) {
            return true;
        }
        try {
            double la = h.length();
            frame(shader, at, h.right(), h.up(), new double[] {h.bow()[0] * stretch, h.bow()[1] * stretch,
                h.bow()[2] * stretch}, 1);
            for (int m = 0; m < 4; m++) {
                shader.safeGetUniform("Slices" + (char) ('A' + m))
                        .set(new Matrix4f().set(java.util.Arrays.copyOfRange(slices, m * 16, m * 16 + 16)));
            }
            shader.safeGetUniform("Hull").set((float) la, (float) (la * 0.13 + 1.5), (float) h.size()[2]);
            shader.safeGetUniform("Time").set((float) (seconds % 1000));
            shader.safeGetUniform("Tail").set((float) tail);
            shader.safeGetUniform("Alpha").set((float) alpha);
            shader.safeGetUniform("Reveal").set((float) reveal);
            shader.safeGetUniform("Unit").set((float) (48 / la));
            additive();
            comet = comet == null ? grid(64, 44) : comet;
            draw(comet, pose, shader);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            VertexBuffer.unbind();
            WarpShaders.failed(shader, failure);
            return false;
        } finally {
            unclamp();
        }
    }

    /**
     * The trail her light grows into (mode 0), or the stream that carries her (mode 1).
     *
     * @param astern where it ends behind her, her lengths, negative
     * @param ahead where it ends ahead of her, her lengths
     * @param wide its radius at her, her lengths
     * @param inside whether her crew are looking from inside it
     * @return whether it was drawn
     */
    static boolean stream(Matrix4f pose, double[] at, WarpHull h, int mode, double seconds, double astern, double ahead,
            double wide, double alpha, boolean inside) {
        ShaderInstance shader = WarpShaders.stream;
        if (shader == null) {
            return false;
        }
        if (alpha <= 0.002) {
            return true;
        }
        try {
            frame(shader, at, h.right(), h.up(), h.bow(), h.length());
            shader.safeGetUniform("Mode").set((float) mode);
            shader.safeGetUniform("Time").set((float) (seconds % 1000));
            shader.safeGetUniform("Ends").set((float) astern, (float) ahead);
            shader.safeGetUniform("Wide").set((float) wide);
            shader.safeGetUniform("Alpha").set((float) alpha);
            shader.safeGetUniform("Inside").set(inside ? 1f : 0f);
            shader.safeGetUniform("Unit").set((float) (48 / h.length()));
            additive();
            tube = tube == null ? grid(64, 18) : tube;
            draw(tube, pose, shader);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            VertexBuffer.unbind();
            WarpShaders.failed(shader, failure);
            return false;
        } finally {
            unclamp();
        }
    }

    /** A sheet {@code along} by {@code round}: x from 0 to 1, y once round in radians. */
    private static VertexBuffer grid(int along, int round) {
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
        int[][] corners = {{0, 0}, {1, 0}, {1, 1}, {0, 1}};
        for (int i = 0; i < along; i++) {
            for (int j = 0; j < round; j++) {
                for (int[] c : corners) {
                    buffer.vertex((i + c[0]) / (double) along, (j + c[1]) * Math.PI * 2 / round, 0).endVertex();
                }
            }
        }
        return upload(buffer);
    }

    private static void frame(ShaderInstance shader, double[] at, double[] bx, double[] by, double[] bz, double size) {
        vector(shader, "At", at);
        vector(shader, "Bx", bx);
        vector(shader, "By", by);
        vector(shader, "Bz", bz);
        shader.safeGetUniform("Size").set((float) size);
    }

    static void vector(ShaderInstance shader, String name, double[] v) {
        shader.safeGetUniform(name).set((float) v[0], (float) v[1], (float) v[2]);
    }

    static void draw(VertexBuffer mesh, Matrix4f pose, ShaderInstance shader) {
        mesh.bind();
        mesh.drawWithShader(new Matrix4f(RenderSystem.getModelViewMatrix()).mul(pose),
                RenderSystem.getProjectionMatrix(), shader);
        VertexBuffer.unbind();
    }

    private static VertexBuffer square() {
        if (square == null) {
            BufferBuilder buffer = Tesselator.getInstance().getBuilder();
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
            buffer.vertex(-1, -1, 0).endVertex();
            buffer.vertex(1, -1, 0).endVertex();
            buffer.vertex(1, 1, 0).endVertex();
            buffer.vertex(-1, 1, 0).endVertex();
            square = upload(buffer);
        }
        return square;
    }

    /**
     * The Movie's 360 unit cubes. Each carries four chances of its own, two in UV0 and two in the colour, and how far
     * down the list it is in the colour's blue, so that a shader can draw only the first of them.
     */
    private static VertexBuffer cubes() {
        if (cubes == null) {
            int[][] corners = {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}};
            BufferBuilder buffer = Tesselator.getInstance().getBuilder();
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR_NORMAL);
            for (int i = 0; i < CUBES; i++) {
                for (int axis = 0; axis < 3; axis++) {
                    for (int side = -1; side <= 1; side += 2) {
                        for (int[] c : corners) {
                            float[] p = new float[3];
                            float[] n = new float[3];
                            n[axis] = side;
                            p[axis] = side * 0.5f;
                            p[(axis + 1) % 3] = c[0] * 0.5f;
                            p[(axis + 2) % 3] = c[1] * 0.5f;
                            buffer.vertex(p[0], p[1], p[2]).uv(chance(i, 1), chance(i, 2))
                                    .color(chance(i, 3), chance(i, 4), i / (float) CUBES, 1f).normal(n[0], n[1], n[2])
                                    .endVertex();
                        }
                    }
                }
            }
            cubes = upload(buffer);
        }
        return cubes;
    }

    private static float chance(int cube, int which) {
        double x = Math.sin(cube * 127.3 + which * 41.7) * 43758.5453;
        return (float) (x - Math.floor(x));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Strings

    /** The Movie's string modes. */
    static final int BOW = 0;
    static final int NET = 1;
    static final int WAKE = 2;

    /**
     * One set of the Movie's strings, built in the shader.
     *
     * @param pose the pose
     * @param at its middle, camera-relative
     * @param bx its right, unit
     * @param by its up, unit
     * @param bz its forward (her bow), unit
     * @param scale metres in one of its units
     * @param q its clock
     * @param mode {@link #BOW}, {@link #NET} or {@link #WAKE}
     * @param tension the bow's tension
     * @param push the net's push
     * @param glow how bright, 1 the Movie's
     * @param width how wide the strings are drawn, 1 the Movie's
     * @param ca its colour ahead
     * @param cb its colour behind
     * @return whether it was drawn
     */
    static boolean strings(Matrix4f pose, double[] at, double[] bx, double[] by, double[] bz, double scale, double q,
            int mode, double tension, double push, double glow, double width, float[] ca, float[] cb) {
        ShaderInstance shader = WarpShaders.net;
        if (shader == null) {
            return false;
        }
        if (glow <= 0.002) {
            return true;
        }
        try {
            shader.safeGetUniform("At").set((float) at[0], (float) at[1], (float) at[2]);
            shader.safeGetUniform("Bx").set((float) bx[0], (float) bx[1], (float) bx[2]);
            shader.safeGetUniform("By").set((float) by[0], (float) by[1], (float) by[2]);
            shader.safeGetUniform("Bz").set((float) bz[0], (float) bz[1], (float) bz[2]);
            shader.safeGetUniform("Sc").set((float) scale);
            shader.safeGetUniform("Q").set((float) q);
            shader.safeGetUniform("Md").set((float) mode);
            shader.safeGetUniform("Ten").set((float) tension);
            shader.safeGetUniform("Push").set((float) push);
            shader.safeGetUniform("Ga").set((float) glow);
            shader.safeGetUniform("Width").set((float) width);
            shader.safeGetUniform("Ca").set(ca[0], ca[1], ca[2]);
            shader.safeGetUniform("Cb").set(cb[0], cb[1], cb[2]);
            additive();
            VertexBuffer mesh = netMesh();
            mesh.bind();
            mesh.drawWithShader(new Matrix4f(RenderSystem.getModelViewMatrix()).mul(pose),
                    RenderSystem.getProjectionMatrix(),
                    shader);
            VertexBuffer.unbind();
            return true;
        } catch (RuntimeException | LinkageError failure) {
            VertexBuffer.unbind();
            WarpShaders.failed(shader, failure);
            return false;
        } finally {
            unclamp();
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Trails and lights

    /**
     * How wide strings are drawn round a ship. They are as wide on the picture however far off she is, which round one
     * that is only a few pixels long would leave nothing but strings: past a dozen of her lengths they thin with her.
     *
     * @param at the ship, camera-relative
     * @param la one of her lengths, metres
     * @return 1 the Movie's, less far off
     */
    static double thin(double[] at, double la) {
        double far = Math.sqrt(at[0] * at[0] + at[1] * at[1] + at[2] * at[2]);
        return Math.max(0.25, Math.min(1, 12 * la / Math.max(1e-3, far)));
    }

    /**
     * Brings what is past the end of the view in to it, along the line of sight and smaller by as much, where it looks
     * the same and is not cut off: a trail runs seventy of her lengths, and a big ship's leaves the view.
     *
     * @param v values with a point, camera-relative, at {@code at}
     * @param at where in them the point begins
     * @param reach how far the view goes, metres
     * @return by how much it was brought in, 1 when it was not
     */
    static double within(double[] v, int at, double reach) {
        double far = Math.sqrt(v[at] * v[at] + v[at + 1] * v[at + 1] + v[at + 2] * v[at + 2]);
        if (!(reach > 0) || far <= reach) {
            return 1;
        }
        double k = reach / far;
        for (int a = 0; a < 3; a++) {
            v[at + a] *= k;
        }
        return k;
    }

    /** Strips of light and soft lights gathered for one frame, then drawn together. */
    static final class Lights {
        private final List<double[]> strips = new ArrayList<>();
        private final List<double[]> dots = new ArrayList<>();

        /**
         * A strip of light from a to b, facing the camera.
         *
         * @param a its start, camera-relative
         * @param b its end
         * @param width its half-width, metres
         * @param rgb its colour
         * @param alphaA its brightness at a
         * @param alphaB its brightness at b
         */
        void strip(double[] a, double[] b, double width, float[] rgb, double alphaA, double alphaB) {
            if (alphaA <= 0.002 && alphaB <= 0.002 || width <= 0) {
                return;
            }
            strips.add(new double[] {a[0], a[1], a[2], b[0], b[1], b[2], width, rgb[0], rgb[1], rgb[2], alphaA,
                alphaB});
        }

        /**
         * A soft light.
         *
         * @param p where, camera-relative
         * @param size its radius, metres
         * @param rgb its colour
         * @param alpha its brightness
         */
        void dot(double[] p, double size, float[] rgb, double alpha) {
            dot(p, size, rgb, alpha, 1);
        }

        /** As above, its middle {@code core} times as hot, 0 to 1. */
        void dot(double[] p, double size, float[] rgb, double alpha, double core) {
            if (alpha <= 0.002 || size <= 0) {
                return;
            }
            dots.add(new double[] {p[0], p[1], p[2], size, rgb[0], rgb[1], rgb[2], alpha, core});
        }

        boolean empty() {
            return strips.isEmpty() && dots.isEmpty();
        }

        /**
         * Draws them.
         *
         * @return whether they were drawn (false: the shaders are not loaded, and nothing was)
         */
        boolean draw(Matrix4f pose) {
            ShaderInstance lineShader = WarpShaders.line;
            ShaderInstance dotShader = WarpShaders.dot;
            if (lineShader == null || dotShader == null) {
                return false;
            }
            if (empty()) {
                return true;
            }
            Tesselator tesselator = Tesselator.getInstance();
            BufferBuilder buffer = tesselator.getBuilder();
            double reach = 0.9 * RenderSystem.getProjectionMatrix().perspectiveFar();
            additive();
            try {
                if (!strips.isEmpty()) {
                    RenderSystem.setShader(() -> lineShader);
                    buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR_TEX);
                    for (double[] s : strips) {
                        strip(buffer, pose, s, reach);
                    }
                    BufferUploader.drawWithShader(buffer.end());
                }
                if (!dots.isEmpty()) {
                    RenderSystem.setShader(() -> dotShader);
                    buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR_TEX);
                    for (double[] d : dots) {
                        d[3] *= within(d, 0, reach);
                        dot(buffer, pose, d);
                    }
                    BufferUploader.drawWithShader(buffer.end());
                }
                return true;
            } catch (RuntimeException | LinkageError failure) {
                if (buffer.building()) {
                    buffer.end();
                }
                WarpShaders.failed(lineShader, failure);
                WarpShaders.failed(dotShader, failure);
                return false;
            } finally {
                unclamp();
                strips.clear();
                dots.clear();
            }
        }

        private static void strip(BufferBuilder buffer, Matrix4f pose, double[] s, double reach) {
            double wideA = within(s, 0, reach);
            double wideB = within(s, 3, reach);
            double ax = s[0];
            double ay = s[1];
            double az = s[2];
            double dx = s[3] - ax;
            double dy = s[4] - ay;
            double dz = s[5] - az;
            double mx = ax + dx / 2;
            double my = ay + dy / 2;
            double mz = az + dz / 2;
            double wx = dy * mz - dz * my;
            double wy = dz * mx - dx * mz;
            double wz = dx * my - dy * mx;
            double l = Math.sqrt(wx * wx + wy * wy + wz * wz);
            if (l < 1e-9) {
                return;
            }
            // The Movie's strip: four tenths as wide where it starts, and half as bright again as its colour.
            double w = s[6] / l;
            double nx = wx * w * 0.4 * wideA;
            double ny = wy * w * 0.4 * wideA;
            double nz = wz * w * 0.4 * wideA;
            wx *= w * wideB;
            wy *= w * wideB;
            wz *= w * wideB;
            int r0 = light(s[7] * s[10] * 1.5);
            int g0 = light(s[8] * s[10] * 1.5);
            int b0 = light(s[9] * s[10] * 1.5);
            int r1 = light(s[7] * s[11] * 1.5);
            int g1 = light(s[8] * s[11] * 1.5);
            int b1 = light(s[9] * s[11] * 1.5);
            buffer.vertex(pose, (float) (ax - nx), (float) (ay - ny), (float) (az - nz)).color(r0, g0, b0, 255)
                    .uv(-1, 0).endVertex();
            buffer.vertex(pose, (float) (ax + nx), (float) (ay + ny), (float) (az + nz)).color(r0, g0, b0, 255).uv(1, 0)
                    .endVertex();
            buffer.vertex(pose, (float) (s[3] + wx), (float) (s[4] + wy), (float) (s[5] + wz)).color(r1, g1, b1, 255)
                    .uv(1, 1).endVertex();
            buffer.vertex(pose, (float) (s[3] - wx), (float) (s[4] - wy), (float) (s[5] - wz)).color(r1, g1, b1, 255)
                    .uv(-1, 1).endVertex();
        }

        private static void dot(BufferBuilder buffer, Matrix4f pose, double[] d) {
            double x = d[0];
            double y = d[1];
            double z = d[2];
            double l = Math.sqrt(x * x + y * y + z * z);
            if (l < 1e-6) {
                return;
            }
            double fx = x / l;
            double fy = y / l;
            double fz = z / l;
            // Two axes across the line of sight.
            double rx = fz;
            double ry = 0;
            double rz = -fx;
            double rl = Math.sqrt(rx * rx + rz * rz);
            if (rl < 1e-6) {
                rx = 1;
                rz = 0;
                rl = 1;
            }
            rx /= rl;
            rz /= rl;
            double ux = ry * fz - rz * fy;
            double uy = rz * fx - rx * fz;
            double uz = rx * fy - ry * fx;
            double s = d[3];
            int r = light(d[4] * d[7]);
            int g = light(d[5] * d[7]);
            int b = light(d[6] * d[7]);
            int core = (int) Math.round(128 * d[8]);
            buffer.vertex(pose, (float) (x + (-rx - ux) * s), (float) (y + (-ry - uy) * s),
                    (float) (z + (-rz - uz) * s)).color(r, g, b, core).uv(-1, -1)
                    .endVertex();
            buffer.vertex(pose, (float) (x + (rx - ux) * s), (float) (y + (ry - uy) * s), (float) (z + (rz - uz) * s))
                    .color(r, g, b, core).uv(1, -1)
                    .endVertex();
            buffer.vertex(pose, (float) (x + (rx + ux) * s), (float) (y + (ry + uy) * s), (float) (z + (rz + uz) * s))
                    .color(r, g, b, core).uv(1, 1)
                    .endVertex();
            buffer.vertex(pose, (float) (x + (-rx + ux) * s), (float) (y + (-ry + uy) * s),
                    (float) (z + (-rz + uz) * s)).color(r, g, b, core).uv(-1, 1)
                    .endVertex();
        }

        /** Light up to 2, halved into a byte (the shaders double it back). */
        private static int light(double v) {
            return (int) Math.round(Math.max(0, Math.min(2, v)) * 127.5);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // The glow pass

    /**
     * Starts drawing the warp's light into its own layer, so the glow pass blooms only the warp and not the world. Off
     * in a nested viewscreen pass, under a shader pack, on failure, and when {@code -Dvoidcraft.warp.bloom=off}: then
     * everything is drawn straight onto the picture.
     *
     * @return whether the layer is being drawn into (and {@link #endLayer} must follow)
     */
    static boolean beginLayer() {
        layered = false;
        if (!BLOOM_ON || fast() || bloomBroken || WarpShaders.post == null || RenderPass.secondary()
                || dev.voidcraft.adapter.fabric.client.space.SpaceVisualSettings.shaderPackActive()) {
            return false;
        }
        try {
            RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
            int w = main.width;
            int h = main.height;
            layer = sized(layer, w, h, true);
            quarterA = sized(quarterA, Math.max(1, w / 4), Math.max(1, h / 4), false);
            quarterB = sized(quarterB, Math.max(1, w / 4), Math.max(1, h / 4), false);
            sixteenthA = sized(sixteenthA, Math.max(1, w / 16), Math.max(1, h / 16), false);
            sixteenthB = sized(sixteenthB, Math.max(1, w / 16), Math.max(1, h / 16), false);
            layer.setClearColor(0, 0, 0, 0);
            layer.clear(Minecraft.ON_OSX);
            layer.copyDepthFrom(main);
            layer.bindWrite(true);
            layered = true;
            return true;
        } catch (RuntimeException | LinkageError failure) {
            broken(failure);
            return false;
        }
    }

    /**
     * Puts the layer onto the picture: as it is, then bloomed at a quarter and a sixteenth of the picture's size (the
     * Movie's glow: the bright parts kept, blurred twice, added back).
     *
     * @param flash the warp flash, 0 to 1, which brightens the wide bloom as the Movie's does
     */
    static void endLayer(double flash) {
        if (!layered) {
            return;
        }
        layered = false;
        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        ShaderInstance shader = WarpShaders.post;
        try {
            if (shader == null) {
                throw new IllegalStateException("warp_post unloaded mid-frame");
            }
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            declareBlend();
            RenderSystem.disableBlend();
            pass(shader, layer, quarterA, 0, 1f / layer.width, 1f / layer.height, 0.42f);
            pass(shader, quarterA, quarterB, 1, 1f / quarterA.width, 0, 1);
            pass(shader, quarterB, quarterA, 1, 0, 1f / quarterB.height, 1);
            pass(shader, quarterA, sixteenthA, 1, 2f / quarterA.width, 0, 1);
            pass(shader, sixteenthA, sixteenthB, 1, 1f / sixteenthA.width, 0, 1);
            pass(shader, sixteenthB, sixteenthA, 1, 0, 1f / sixteenthB.height, 1);
            RenderSystem.enableBlend();
            RenderSystem.blendFunc(GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_COLOR);
            pass(shader, layer, main, 2, 0, 0, 1);
            pass(shader, quarterA, main, 2, 0, 0, 0.55f);
            pass(shader, sixteenthA, main, 2, 0, 0, (float) (0.6 + 0.4 * flash));
        } catch (RuntimeException | LinkageError failure) {
            broken(failure);
        } finally {
            main.bindWrite(true);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
        }
    }

    /**
     * The Movie's glow over the whole of the player's picture, for her crew: the bright things outside, on a viewscreen
     * or through a window, spill over their frames.
     *
     * @param amount how much of it, 0 to 1
     * @param flash the warp flash, 0 to 1
     */
    static void glowPicture(double amount, double flash) {
        ShaderInstance shader = WarpShaders.post;
        if (amount <= 0.01 || !BLOOM_ON || fast() || bloomBroken || shader == null || layered) {
            return;
        }
        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        int w = main.width;
        int h = main.height;
        try {
            quarterA = sized(quarterA, Math.max(1, w / 4), Math.max(1, h / 4), false);
            quarterB = sized(quarterB, Math.max(1, w / 4), Math.max(1, h / 4), false);
            sixteenthA = sized(sixteenthA, Math.max(1, w / 16), Math.max(1, h / 16), false);
            sixteenthB = sized(sixteenthB, Math.max(1, w / 16), Math.max(1, h / 16), false);
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            declareBlend();
            RenderSystem.disableBlend();
            pass(shader, main, quarterA, 0, 1f / w, 1f / h, 0.42f);
            pass(shader, quarterA, quarterB, 1, 1f / quarterA.width, 0, 1);
            pass(shader, quarterB, quarterA, 1, 0, 1f / quarterB.height, 1);
            pass(shader, quarterA, sixteenthA, 1, 2f / quarterA.width, 0, 1);
            pass(shader, sixteenthA, sixteenthB, 1, 1f / sixteenthA.width, 0, 1);
            pass(shader, sixteenthB, sixteenthA, 1, 0, 1f / sixteenthB.height, 1);
            RenderSystem.enableBlend();
            RenderSystem.blendFunc(GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_COLOR);
            pass(shader, quarterA, main, 2, 0, 0, (float) (0.55 * amount));
            pass(shader, sixteenthA, main, 2, 0, 0, (float) ((0.6 + 0.4 * flash) * amount));
        } catch (RuntimeException | LinkageError failure) {
            broken(failure);
        } finally {
            main.bindWrite(true);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
        }
    }

    private static void pass(ShaderInstance shader, RenderTarget from, RenderTarget to, int mode, float tx, float ty,
            float gain) {
        to.bindWrite(true);
        shader.setSampler("DiffuseSampler", from.getColorTextureId());
        shader.safeGetUniform("Mode").set((float) mode);
        shader.safeGetUniform("Texel").set(tx, ty);
        shader.safeGetUniform("Gain").set(gain);
        RenderSystem.setShader(() -> shader);
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION);
        buffer.vertex(-1, -1, 0).endVertex();
        buffer.vertex(3, -1, 0).endVertex();
        buffer.vertex(-1, 3, 0).endVertex();
        BufferUploader.drawWithShader(buffer.end());
    }

    private static RenderTarget sized(RenderTarget target, int w, int h, boolean depth) {
        if (target == null) {
            RenderTarget made = new TextureTarget(w, h, depth, Minecraft.ON_OSX);
            made.setFilterMode(GL11.GL_LINEAR);
            return made;
        }
        if (target.width != w || target.height != h) {
            target.resize(w, h, Minecraft.ON_OSX);
            target.setFilterMode(GL11.GL_LINEAR);
        }
        return target;
    }

    private static void broken(Throwable failure) {
        bloomBroken = true;
        layered = false;
        LOGGER.error("Warp glow pass failed; drawing the warp without it until reload", failure);
        Minecraft.getInstance().getMainRenderTarget().bindWrite(true);
    }

    // ---------------------------------------------------------------------------------------------------------------

    /**
     * Makes {@link #DECLARED} the last blend applied, whatever was: a mode is only remembered when it changes between
     * opaque and not, so it goes through opaque first.
     */
    static void declareBlend() {
        OPAQUE.apply();
        DECLARED.apply();
    }

    static void additive() {
        declareBlend();
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_COLOR);
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        // Her trail runs seventy of her lengths, far past where the game stops drawing: what is beyond it is drawn at
        // its edge instead of being cut off.
        GL11.glEnable(GL32.GL_DEPTH_CLAMP);
    }

    /** Ends what {@link #additive} began. */
    static void unclamp() {
        GL11.glDisable(GL32.GL_DEPTH_CLAMP);
    }

    /** The Movie's ball: a unit sphere, 72 round by 44 down, in quads. */
    static VertexBuffer ball() {
        if (ball == null) {
            BufferBuilder buffer = Tesselator.getInstance().getBuilder();
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
            for (int i = 0; i < BALL_AROUND; i++) {
                for (int j = 0; j < BALL_DOWN; j++) {
                    ballPoint(buffer, i, j);
                    ballPoint(buffer, i + 1, j);
                    ballPoint(buffer, i + 1, j + 1);
                    ballPoint(buffer, i, j + 1);
                }
            }
            ball = upload(buffer);
        }
        return ball;
    }

    private static void ballPoint(BufferBuilder buffer, int i, int j) {
        double a = i * Math.PI * 2 / BALL_AROUND;
        double b = j * Math.PI / BALL_DOWN;
        buffer.vertex(Math.sin(b) * Math.cos(a), Math.cos(b), Math.sin(b) * Math.sin(a)).endVertex();
    }

    /**
     * The Movie's string mesh: 18 spokes of 44 pieces and 14 rings of 54, each piece a strip of two triangles. Position
     * is (s along the string, angle round, side of the strip), UV0.x 0 for a spoke and 1 for a ring. Fast graphics has
     * about half the strings, in fewer pieces.
     */
    private static VertexBuffer netMesh() {
        boolean fast = fast();
        if (netMesh != null && netFast != fast) {
            netMesh.close();
            netMesh = null;
        }
        if (netMesh == null) {
            netFast = fast;
            int spokes = fast ? 10 : 18;
            int along = fast ? 24 : 44;
            int rings = fast ? 7 : 14;
            int around = fast ? 36 : 54;
            BufferBuilder buffer = Tesselator.getInstance().getBuilder();
            buffer.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_TEX);
            for (int i = 0; i < spokes; i++) {
                double an = i / (double) spokes * Math.PI * 2;
                for (int j = 0; j < along; j++) {
                    piece(buffer, 0, j / (double) along, an, (j + 1) / (double) along, an);
                }
            }
            for (int i = 1; i <= rings; i++) {
                double s = i / (rings + 1.0);
                for (int j = 0; j < around; j++) {
                    piece(buffer, 1, s, j / (double) around * Math.PI * 2, s, (j + 1) / (double) around * Math.PI * 2);
                }
            }
            netMesh = upload(buffer);
        }
        return netMesh;
    }

    private static boolean fast() {
        return Minecraft.getInstance().options.graphicsMode().get() == net.minecraft.client.GraphicsStatus.FAST;
    }

    private static void piece(BufferBuilder buffer, int ring, double s0, double a0, double s1, double a1) {
        int[][] corners = {{0, -1}, {1, -1}, {1, 1}, {0, -1}, {1, 1}, {0, 1}};
        for (int[] c : corners) {
            double s = c[0] == 0 ? s0 : s1;
            double a = c[0] == 0 ? a0 : a1;
            buffer.vertex(s, a, c[1]).uv(ring, 0).endVertex();
        }
    }

    private static VertexBuffer upload(BufferBuilder buffer) {
        VertexBuffer mesh = new VertexBuffer(VertexBuffer.Usage.STATIC);
        mesh.bind();
        mesh.upload(buffer.end());
        VertexBuffer.unbind();
        return mesh;
    }
}
