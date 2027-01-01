package dev.voidcraft.adapter.fabric.client.projectile;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexBuffer;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.render.EvenNoise;
import dev.voidcraft.adapter.fabric.client.render.LightLayer;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL32;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Draws {@link PunchThroughs}: the soot over the world, then into the {@link LightLayer} the hull lit, swept and left
 * glowing by the burst, the jet and the burst themselves, and what they throw off. It all rides the struck ship, and is
 * hidden with her. When a shader cannot be had nothing is drawn: the hull's own sparks still are.
 *
 * <p>Nothing is copied or drawn on a frame without one. Render thread only.
 */
public final class PunchThroughRenderer {

    /** One shader each; the last two are the shield's as well. */
    enum Part {
        FIRE("torpedo_punch"),
        SOOT("torpedo_soot"),
        EMBER("torpedo_ember"),
        CHUNK("torpedo_chunk"),
        BLUR("shield_blur"),
        GLOW("shield_glow");

        final String file;

        Part(String file) {
            this.file = file;
        }
    }

    /** The farthest one is drawn, metres. */
    private static final double FARTHEST = 1_600.0;
    /** The most fires marched through in one view: past these the nearest are drawn. */
    private static final int MOST_DRAWN = 4;
    /** What a burst throws off: 40 pieces of plating and the sparks. */
    static final int CHUNKS = 140;
    private static final int[][] SQUARE = {{-1, -1}, {1, -1}, {1, 1}, {-1, -1}, {1, 1}, {-1, 1}};

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/punch-through");
    private static final Map<Part, ShaderInstance> LOADED = new EnumMap<>(Part.class);
    private static final PunchThroughs LIVE = new PunchThroughs();

    private static VertexBuffer cube;
    private static VertexBuffer chunks;

    private PunchThroughRenderer() {
    }

    /** Registers the shaders and the world-render hook. Called once at client start. */
    public static void registerAll() {
        CoreShaderRegistrationCallback.EVENT.register(context -> {
            LOADED.clear();
            for (Part part : Part.values()) {
                try {
                    context.register(new ResourceLocation("voidcraft", part.file), DefaultVertexFormat.POSITION,
                            shader -> LOADED.put(part, shader));
                } catch (Exception | LinkageError failure) {
                    LOGGER.error("Shader {} unavailable; a round through a shield shows only sparks", part.file,
                            failure);
                }
            }
        });
        LightLayer.drawsLast(PunchThroughRenderer::render);
    }

    /** @return those shown now, for whoever hears of a new one */
    public static PunchThroughs live() {
        return LIVE;
    }

    /** @return the clock they are shown by, seconds: that of the rounds themselves */
    public static double seconds(float tickDelta) {
        return (ProjectileClientState.tick() + ProjectileClientState.partialTick(tickDelta)) / 20.0;
    }

    /** One of them, placed from the camera. */
    private record Drawn(PunchThroughs.Punch punch, Vector3d strike, Vector3d hull) {
    }

    private static void render(WorldRenderContext context) {
        if (context.world() == null || context.matrixStack() == null || context.camera() == null) {
            return;
        }
        double now = seconds(context.tickDelta());
        List<PunchThroughs.Punch> live = LIVE.live(now);
        if (live.isEmpty() || LOADED.size() != Part.values().length) {
            return;
        }
        Vec3 camera = context.camera().getPosition();
        List<Drawn> drawn = new ArrayList<>();
        for (PunchThroughs.Punch punch : live) {
            if (ClientShips.engine().hides(punch.ship())) {
                continue;
            }
            ClientShips.engine().renderShipToWorld(context.world(), punch.ship()).ifPresent(place -> {
                Vector3d strike = place.transformPosition(punch.strike()).sub(camera.x, camera.y, camera.z);
                Vector3d hull = place.transformPosition(punch.hull()).sub(camera.x, camera.y, camera.z);
                if (Math.min(strike.length(), hull.length()) < FARTHEST) {
                    drawn.add(new Drawn(punch, strike, hull));
                }
            });
        }
        if (drawn.isEmpty()) {
            return;
        }
        drawn.sort(Comparator.comparingDouble(one -> one.hull().lengthSquared()));
        draw(context, drawn.subList(0, Math.min(MOST_DRAWN, drawn.size())), now);
    }

    private static void draw(WorldRenderContext context, List<Drawn> drawn, double now) {
        LightLayer layer = LightLayer.now();
        boolean taken = false;
        boolean lighting = false;
        try {
            taken = layer.take();
            if (!taken) {
                return;
            }
            Pass pass = new Pass(layer,
                    new Matrix4f(RenderSystem.getModelViewMatrix()).mul(context.matrixStack().last().pose()),
                    RenderSystem.getProjectionMatrix(), context.camera().getLookVector(), now);
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            // The far side of each box is drawn, so that it is still there with the camera inside it.
            RenderSystem.enableCull();
            GL11.glCullFace(GL11.GL_FRONT);
            GL11.glEnable(GL32.GL_DEPTH_CLAMP);
            LightLayer.blend(GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
            for (Drawn one : drawn) {
                if (one.punch().burns(now)) {
                    burst(pass, pass.shader(Part.SOOT, one), one, 1.0f);
                }
            }
            lighting = true;
            layer.light(LOADED.get(Part.BLUR), LOADED.get(Part.GLOW), PunchThroughRenderer::failed);
            LightLayer.blend(GlStateManager.DestFactor.ONE);
            for (Drawn one : drawn) {
                if (one.punch().bursts(now)) {
                    ball(pass, pass.shader(Part.EMBER, one), one.hull(), one.punch().reach() * 4.0);
                }
                ShaderInstance fire = pass.shader(Part.FIRE, one);
                if (one.punch().jet(now)) {
                    jet(pass, fire, one);
                }
                if (one.punch().burns(now)) {
                    burst(pass, fire, one, 0.0f);
                }
            }
            GL11.glCullFace(GL11.GL_BACK);
            RenderSystem.disableCull();
            // What flies about is left out for who has asked for less motion.
            boolean still = AccessibilityHolder.get().motionReduced();
            for (Drawn one : drawn) {
                if (!still && one.punch().bursts(now)) {
                    if (chunks == null) {
                        chunks = LightLayer.triangles(squares());
                    }
                    pass.mesh(chunks, pass.shader(Part.CHUNK, one));
                }
            }
        } catch (RuntimeException | LinkageError | IOException failure) {
            if (lighting) {
                layer.drop();
            }
            failed(failure);
        } finally {
            VertexBuffer.unbind();
            LightLayer.done();
            GL11.glCullFace(GL11.GL_BACK);
            GL11.glDisable(GL32.GL_DEPTH_CLAMP);
            if (taken) {
                layer.world();
            }
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
        }
    }

    /** One view's draw. */
    private record Pass(LightLayer layer, Matrix4f view, Matrix4f projection, Vector3f look, double now) {

        ShaderInstance shader(Part part, Drawn one) throws IOException {
            ShaderInstance shader = LOADED.get(part);
            shader.setSampler("Depth", layer.depth());
            shader.setSampler("Noise", EvenNoise.id());
            shader.setSampler("Scene", layer.scene());
            shader.safeGetUniform("Screen").set((float) layer.width(), (float) layer.height());
            shader.safeGetUniform("Look").set(look.x(), look.y(), look.z());
            shader.safeGetUniform("Day").set(LightLayer.day());
            PunchThroughs.Punch punch = one.punch();
            Vector3d way = way(one);
            vector(shader, "Strike", one.strike());
            vector(shader, "Hull", one.hull());
            vector(shader, "Way", way);
            vector(shader, "Across", across(way));
            shader.safeGetUniform("Burst").set((float) (now - punch.start()), (float) punch.reach(),
                    (float) punch.share(), punch.seed());
            var viewer = AccessibilityHolder.get();
            boolean still = viewer.motionReduced();
            shader.safeGetUniform("Flight").set((float) punch.travel(), (float) punch.width(), still ? 1.0f : 0.0f,
                    still || viewer.flashReduced() ? 1.0f : 0.0f);
            return shader;
        }

        void mesh(VertexBuffer mesh, ShaderInstance shader) {
            mesh.bind();
            mesh.drawWithShader(view, projection, shader);
        }
    }

    private static Vector3d way(Drawn one) {
        return new Vector3d(one.hull()).sub(one.strike()).normalize();
    }

    private static Vector3d across(Vector3d way) {
        Vector3d across = new Vector3d(way).cross(0.0, 1.0, 0.0);
        return across.lengthSquared() < 1e-6 ? new Vector3d(1.0, 0.0, 0.0) : across.normalize();
    }

    private static void jet(Pass pass, ShaderInstance fire, Drawn one) {
        double wide = one.punch().width();
        Vector3d way = way(one);
        Vector3d across = across(way);
        fire.safeGetUniform("Part").set(0.0f);
        fire.safeGetUniform("Smoke").set(0.0f);
        box(pass, fire, new Vector3d(one.strike()).lerp(one.hull(), 0.5), new Vector3d(across).mul(wide * 1.7),
                new Vector3d(way).cross(across).mul(wide * 1.7),
                new Vector3d(way).mul(one.strike().distance(one.hull()) * 0.5 + wide));
    }

    private static void burst(Pass pass, ShaderInstance shader, Drawn one, float smoke) {
        shader.safeGetUniform("Part").set(1.0f);
        shader.safeGetUniform("Smoke").set(smoke);
        ball(pass, shader, one.hull(), one.punch().reach() * 1.75);
    }

    private static void ball(Pass pass, ShaderInstance shader, Vector3d middle, double size) {
        box(pass, shader, middle, new Vector3d(size, 0, 0), new Vector3d(0, size, 0), new Vector3d(0, 0, size));
    }

    /** A box by its middle and half its sides, which are right-handed, so that its far side is the one left. */
    private static void box(Pass pass, ShaderInstance shader, Vector3d middle, Vector3d x, Vector3d y, Vector3d z) {
        vector(shader, "Middle", middle);
        vector(shader, "SideX", x);
        vector(shader, "SideY", y);
        vector(shader, "SideZ", z);
        if (cube == null) {
            cube = LightLayer.triangles(cube());
        }
        pass.mesh(cube, shader);
    }

    private static void vector(ShaderInstance shader, String name, Vector3d v) {
        shader.safeGetUniform(name).set((float) v.x, (float) v.y, (float) v.z);
    }

    /** A cube from -1 to 1, its faces wound to be seen from outside. */
    static float[] cube() {
        float[] out = new float[108];
        int n = 0;
        for (int axis = 0; axis < 3; axis++) {
            for (int side = -1; side <= 1; side += 2) {
                for (int[] corner : SQUARE) {
                    out[n + axis] = side;
                    out[n + (axis + 1) % 3] = corner[0] * side;
                    out[n + (axis + 2) % 3] = corner[1];
                    n += 3;
                }
            }
        }
        return out;
    }

    /** Squares: x and y a corner, z which one. */
    static float[] squares() {
        float[] out = new float[CHUNKS * 18];
        for (int i = 0; i < CHUNKS * 6; i++) {
            out[i * 3] = SQUARE[i % 6][0];
            out[i * 3 + 1] = SQUARE[i % 6][1];
            out[i * 3 + 2] = i / 6;
        }
        return out;
    }

    /** Drops them after a failure while drawing, until the next resource reload. */
    private static void failed(Throwable failure) {
        LOADED.clear();
        LOGGER.error("A round through a shield failed at draw time; only sparks until reload", failure);
    }
}
