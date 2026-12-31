package dev.voidcraft.adapter.fabric.client.farhull;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.client.farhull.FarHullOwnership;
import dev.voidcraft.client.farhull.FarHullStore;
import dev.voidcraft.model.farhull.FarHullLevel;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The ships of a break-in this client is shown from the corridor (ADR-0187), for the picture of it to draw while the
 * engine does not hold them: her hull is only a far hull's outer shape, sent at no place, and is drawn wherever the
 * picture puts her. The server sends them to the crews of the chaser, the host and his mates from the locked tear (from
 * a CLOSING told, for the crew it is told to) until 200 ticks after the tear; they are kept apart from the ordinary far
 * hulls ({@link FarHullClient#breachStore}), so the far pass never draws them, near or far. Render thread only.
 */
public final class BreachHulls {
    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/far-hull");
    /** The least a stretch is, as {@code WarpRenderMatrix} has it. */
    private static final double LEAST_STRETCH = 0.05;
    private static boolean failed;

    private BreachHulls() {
    }

    /**
     * @param id her engine id
     * @return her breadth, height and length, metres, from her finest level's grid as {@link FarHullWarp.Hull#size};
     *     empty while nothing of her has come
     */
    public static Optional<double[]> size(long id) {
        return FarHullClient.breachStore().hull(id).map(BreachHulls::finest).map(BreachHulls::sizeOf);
    }

    /**
     * @param id her engine id
     * @return whether the engine holds her with enough of her chunks to draw her, as a far hull's handover decides it
     *     ({@link FarHullOwnership#NEAR_COVERAGE}); then the stand-in is no longer needed
     */
    public static boolean engineHas(long id) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            return false;
        }
        boolean loaded = ClientShips.engine().nearHullLoaded(level, id);
        return engineHas(loaded, loaded ? ClientShips.engine().nearHullCoverage(level, id) : 0);
    }

    static boolean engineHas(boolean loaded, double coverage) {
        return loaded && coverage >= FarHullOwnership.NEAR_COVERAGE;
    }

    /**
     * {@link #draw(WorldRenderContext, long, double[], double[][], double, double, FarHullWarpLook.Passing)} as the
     * break-in's picture asks for her: not stretched, nothing of her cut, lit by one lamp.
     *
     * @param lamp where the light on her is, camera-relative
     * @param light that light, red, green, blue
     */
    public static boolean draw(WorldRenderContext context, long id, double[] centre, double[][] axes, double roll,
            double[] lamp, float[] light) {
        if (axes == null || axes.length != 3 || lamp == null || lamp.length != 3 || light == null
                || light.length != 3) {
            return false;
        }
        return draw(context, id, centre, axes, 1, roll, new FarHullWarpLook.Passing(null, axes[2], true, lamp, light));
    }

    /**
     * Draws her now, in the view's own depth range, at the best level held whose mesh is up or can go up inside the far
     * hulls' frame budget, and leaves GL state as it found it.
     *
     * @param context the frame
     * @param id her engine id
     * @param centre her middle, world
     * @param axes her right, up and bow, world, unit
     * @param stretch how much she is stretched along her bow about her middle, as {@code WarpRenderMatrix} does it
     * @param roll how far she is rolled about her bow, radians
     * @param passing what the warp does to her: its {@code through} may be null; null for nothing
     * @return whether anything was drawn: false, never an exception, when far hulls failed, under a shader pack,
     *     with nothing of her held, or off the render thread. The far-hull distance setting does not matter.
     */
    public static boolean draw(WorldRenderContext context, long id, double[] centre, double[][] axes, double stretch,
            double roll, FarHullWarpLook.Passing passing) {
        if (failed || context == null || context.camera() == null || context.matrixStack() == null
                || context.projectionMatrix() == null || !placeable(centre, axes, stretch, roll)
                || !RenderSystem.isOnRenderThread() || !FarHullPass.usable()) {
            return false;
        }
        FarHullStore.Hull hull = FarHullClient.breachStore().hull(id).orElse(null);
        if (hull == null || !hull.motion().fresh(FarHullClient.now())) {
            return false;
        }
        FarHullLevel finest = finest(hull);
        if (finest == null) {
            return false;
        }
        FarHullLevel drawn = null;
        FarHullRenderer.Mesh mesh = null;
        for (int level = 0; level < 3 && mesh == null; level++) {
            drawn = hull.drawable(level);
            mesh = drawn == null ? null : FarHullPass.breachMesh(drawn);
        }
        if (mesh == null) {
            return false;
        }
        try {
            render(context, hull, mesh, drawn, finest, centre, axes, stretch, roll, passing);
            return true;
        } catch (RuntimeException failure) {
            failed = true;
            LOG.error("a break-in's ship could not be drawn from her far hull; it is not tried again", failure);
            return false;
        }
    }

    private static void render(WorldRenderContext context, FarHullStore.Hull hull, FarHullRenderer.Mesh mesh,
            FarHullLevel drawn, FarHullLevel finest, double[] centre, double[][] axes, double stretch, double roll,
            FarHullWarpLook.Passing passing) {
        Vec3 eye = context.camera().getPosition();
        Matrix4f view = context.matrixStack().last().pose();
        // T(-eye) then her placement, in doubles so a ship 5,600 km out keeps her precision, then the view's.
        Matrix4d local = new Matrix4d().translation(-eye.x, -eye.y, -eye.z)
                .mul(placement(centre, axes, stretch, roll, drawn, finest, new Matrix4d()));
        Matrix4f modelView = new Matrix4f(view).mul(new Matrix4f(local));
        double dx = centre[0] - eye.x;
        double dy = centre[1] - eye.y;
        double dz = centre[2] - eye.z;
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double radius = hull.radius() * Math.max(1, Math.max(LEAST_STRETCH, stretch));
        FarHullRenderer renderer = FarHullPass.renderer();
        Gl saved = Gl.save();
        try {
            // As the far pass hands it over: depth test and writes on, culling on, blending off.
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            renderer.begin(new FarHullRenderer.Frame(context.projectionMatrix(), true, new Vector3f(),
                    new FarHullRenderer.Sun(new Vector3f(), new Vector3f(1f), 0f, 1f), RenderPass.secondary(),
                    FarHullRenderer.Lighting.OWN));
            try {
                renderer.draw(mesh, new FarHullRenderer.Draw(hull.id(), drawn.level(), distance, radius, modelView,
                        1f, FarHullPass.passing(passing, view)));
            } finally {
                renderer.end();
            }
        } finally {
            saved.restore();
        }
    }

    /**
     * Where a mesh of one of her levels goes in the world: {@code T(centre) B Rz(roll) Sz(stretch) T(o - m)}, with
     * {@code B} her axes as columns, {@code o} the drawn level's origin and {@code m} the middle of her finest level's
     * grid, so every level lands where her finest would and her middle is at {@code centre}.
     *
     * @param centre her middle, world
     * @param axes her right, up and bow, unit
     * @param stretch along her bow, at least 0.05
     * @param roll about her bow, radians
     * @param drawn the level drawn: its vertices are metres from its origin
     * @param finest her finest level held
     * @param dest where to put it
     * @return {@code dest}
     */
    static Matrix4d placement(double[] centre, double[][] axes, double stretch, double roll, FarHullLevel drawn,
            FarHullLevel finest, Matrix4d dest) {
        double cell = finest.cellSize();
        double mx = finest.origin().x() + finest.sizeX() * cell / 2;
        double my = finest.origin().y() + finest.sizeY() * cell / 2;
        double mz = finest.origin().z() + finest.sizeZ() * cell / 2;
        Matrix4d basis = new Matrix4d(axes[0][0], axes[0][1], axes[0][2], 0, axes[1][0], axes[1][1], axes[1][2], 0,
                axes[2][0], axes[2][1], axes[2][2], 0, 0, 0, 0, 1);
        return dest.translation(centre[0], centre[1], centre[2]).mul(basis).rotateZ(roll)
                .scale(1, 1, Math.max(LEAST_STRETCH, stretch))
                .translate(drawn.origin().x() - mx, drawn.origin().y() - my, drawn.origin().z() - mz);
    }

    /** @return whether these can place her: three finite numbers, three axes of three, a finite stretch and roll */
    static boolean placeable(double[] centre, double[][] axes, double stretch, double roll) {
        if (!finite(centre) || axes == null || axes.length != 3 || !Double.isFinite(stretch)
                || !Double.isFinite(roll)) {
            return false;
        }
        for (double[] axis : axes) {
            if (!finite(axis)) {
                return false;
            }
        }
        return true;
    }

    private static boolean finite(double[] v) {
        return v != null && v.length == 3 && Double.isFinite(v[0]) && Double.isFinite(v[1]) && Double.isFinite(v[2]);
    }

    /** @return her finest level held, or null */
    private static FarHullLevel finest(FarHullStore.Hull hull) {
        for (int level = 0; level < 3; level++) {
            if (hull.drawable(level) != null) {
                return hull.drawable(level);
            }
        }
        return null;
    }

    private static double[] sizeOf(FarHullLevel box) {
        double cell = box.cellSize();
        return new double[] {box.sizeX() * cell, box.sizeY() * cell, box.sizeZ() * cell};
    }

    /** The GL state the renderer changes, read on entry and put back on exit. */
    private record Gl(boolean depthTest, boolean depthMask, int depthFunc, boolean cull, boolean blend, int srcRgb,
            int dstRgb, int srcAlpha, int dstAlpha, int equation) {

        static Gl save() {
            return new Gl(GL11.glIsEnabled(GL11.GL_DEPTH_TEST), GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK),
                    GL11.glGetInteger(GL11.GL_DEPTH_FUNC), GL11.glIsEnabled(GL11.GL_CULL_FACE),
                    GL11.glIsEnabled(GL11.GL_BLEND), GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB),
                    GL11.glGetInteger(GL14.GL_BLEND_DST_RGB), GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA),
                    GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA), GL11.glGetInteger(GL20.GL_BLEND_EQUATION_RGB));
        }

        void restore() {
            if (depthTest) {
                RenderSystem.enableDepthTest();
            } else {
                RenderSystem.disableDepthTest();
            }
            RenderSystem.depthMask(depthMask);
            RenderSystem.depthFunc(depthFunc);
            if (cull) {
                RenderSystem.enableCull();
            } else {
                RenderSystem.disableCull();
            }
            RenderSystem.blendFuncSeparate(srcRgb, dstRgb, srcAlpha, dstAlpha);
            RenderSystem.blendEquation(equation);
            if (blend) {
                RenderSystem.enableBlend();
            } else {
                RenderSystem.disableBlend();
            }
        }
    }
}
