package dev.voidcraft.adapter.fabric.client.environment;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.damage.HullImpactClientState;
import dev.voidcraft.adapter.fabric.client.defense.HullFieldClient;
import dev.voidcraft.adapter.fabric.client.defense.HullFieldRenderer;
import dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.environment.EnvironmentLooks;
import dev.voidcraft.client.hullfield.HullSkin;
import dev.voidcraft.contract.environment.EnvironmentLookWire;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Vector3d;

/**
 * Issue #1055: the environment drawn on ships, from what the server committed and sent ({@link EnvironmentLookClient}).
 *
 * <ul>
 *   <li><b>Heat glow</b>: each face of her exterior skin glows the colour of its plating's temperature (dull red,
 *       orange, yellow, white; {@link EnvironmentLooks#heatArgb}), so the side turned to the star glows and the far
 *       side does not.</li>
 *   <li><b>Heat haze</b>: a faint, slowly drifting warm shimmer a little off plating hot enough to warn.</li>
 *   <li><b>Scorch</b>: a dark, uneven burn on every cell an environmental strike damaged, until it is repaired or
 *       replaced.</li>
 *   <li><b>Re-entry sheath</b>: the faces she drives into air glow pink, orange and white with the sheath's strength,
 *       and a few flames stream back off them.</li>
 *   <li><b>Flare glare</b>: while the star in this player's sky erupts, a glare toward it.</li>
 * </ul>
 *
 * <p>The skin is the hull fields' own ({@link HullFieldRenderer#demandSkin}), read and built under their budget. At
 * most {@link #FACE_BUDGET} quads are drawn a frame; past it the rest of the skin is skipped, never queued.
 * {@code -Dvoidcraft.environmentVfx=off} draws nothing here.
 */
public final class EnvironmentEffectsRenderer {

    /** {@code -Dvoidcraft.environmentVfx=off} (or {@code false}) draws no environmental effect. */
    public static final boolean ENABLED =
            !"off".equalsIgnoreCase(System.getProperty("voidcraft.environmentVfx", "on"))
                    && !"false".equalsIgnoreCase(System.getProperty("voidcraft.environmentVfx", "on"));

    /** The most quads drawn a frame across every ship. */
    public static final int FACE_BUDGET = 60_000;

    /** How far off the plating the haze drifts, blocks. */
    private static final double HAZE_LIFT = 0.35;

    /** Skin direction ({@link HullSkin#DIRECTIONS}) to face ordinal: forward, aft, port, starboard, dorsal, ventral. */
    private static final int[] FACE_OF_DIRECTION = {2, 3, 4, 5, 0, 1};

    private static final double[][][] CORNERS = new double[HullSkin.DIRECTIONS.length][][];

    static {
        for (int direction = 0; direction < HullSkin.DIRECTIONS.length; direction++) {
            CORNERS[direction] = corners(HullSkin.DIRECTIONS[direction]);
        }
    }

    private static long drawnFaces;

    private EnvironmentEffectsRenderer() {
    }

    /** Registers the world-render hook; once, at client start. */
    public static void registerAll() {
        WorldRenderEvents.AFTER_TRANSLUCENT.register(EnvironmentEffectsRenderer::render);
    }

    private record Quad(float[] xyz, int argb) {
    }

    private static void render(WorldRenderContext context) {
        ClientLevel level = context.world();
        if (!ENABLED || level == null || context.matrixStack() == null || context.camera() == null) {
            return;
        }
        Vec3 camera = context.camera().getPosition();
        Vector3d eye = new Vector3d(camera.x, camera.y, camera.z);
        double seconds = (EnvironmentLookClient.tick() + Math.max(0.0, Math.min(1.0, context.tickDelta()))) / 20.0;
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        List<Quad> light = new ArrayList<>();
        List<Quad> burn = new ArrayList<>();
        int budget = FACE_BUDGET;
        for (EnvironmentLookClient.Seen seen : EnvironmentLookClient.ships()) {
            EnvironmentLookWire.ShipLook look = seen.look();
            Optional<Matrix4dc> transform = VsClientShipTransforms.renderShipToWorld(level, look.engineId());
            if (transform.isEmpty()) {
                continue;
            }
            int[] faces = look.faceCelsius();
            boolean hot = false;
            for (int celsius : faces) {
                hot |= celsius > EnvironmentLooks.HAZE_FROM_CELSIUS;
            }
            if (hot || look.plasmaPermille() > 0) {
                HullFieldRenderer.demandSkin(look.engineId(), HullFieldClient.clientTick());
            }
            Optional<HullSkin> skin = HullFieldRenderer.skinOf(look.engineId());
            if (skin.isPresent() && budget > 0) {
                budget -= skin(skin.get(), transform.get(), eye, look, seconds, accessibility, budget, light);
                if (look.plasmaPermille() > 0) {
                    streamers(level, skin.get(), transform.get(), look);
                }
            }
            int[] scorch = seen.scorch();
            for (int i = 0; i + 2 < scorch.length && budget > 6; i += 3) {
                int argb = EnvironmentLooks.scorchArgb(scorch[i], scorch[i + 1], scorch[i + 2]);
                for (int direction = 0; direction < HullSkin.DIRECTIONS.length; direction++) {
                    burn.add(face(transform.get(), eye, scorch[i], scorch[i + 1], scorch[i + 2], direction, 0.004,
                            argb));
                }
                budget -= 6;
            }
        }
        glare(eye, seconds, accessibility, light);
        drawnFaces = light.size() + burn.size();
        if (light.isEmpty() && burn.isEmpty()) {
            return;
        }
        PoseStack poses = context.matrixStack();
        poses.pushPose();
        try {
            RenderSystem.enableBlend();
            RenderSystem.disableCull();
            RenderSystem.depthMask(false);
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            Matrix4f pose = poses.last().pose();
            // A burn darkens what it covers: ordinary blending.
            RenderSystem.defaultBlendFunc();
            draw(pose, burn);
            // Hot metal, haze, the sheath and the glare are light: additive, as the shield bubble is.
            RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
            draw(pose, light);
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            poses.popPose();
        }
    }

    /** Heat glow, haze and the sheath on one skin; returns the quads it used. */
    private static int skin(HullSkin skin, Matrix4dc toWorld, Vector3d eye, EnvironmentLookWire.ShipLook look,
            double seconds, AccessibilityConfig accessibility, int budget, List<Quad> out) {
        int[] faces = look.faceCelsius();
        int[] glow = new int[6];
        double[] haze = new double[6];
        boolean any = false;
        for (int face = 0; face < 6; face++) {
            glow[face] = EnvironmentLooks.heatArgb(faces[face]);
            haze[face] = EnvironmentLooks.haze(faces[face]);
            any |= glow[face] != 0 || haze[face] > 0.0;
        }
        int plasma = EnvironmentLooks.plasmaArgb(look.plasmaPermille(), seconds, accessibility.flashReduced());
        if (!any && plasma == 0) {
            return 0;
        }
        int used = 0;
        for (int face = 0; face < skin.size() && used < budget; face++) {
            int direction = skin.direction(face);
            int region = FACE_OF_DIRECTION[direction];
            int x = skin.x(face);
            int y = skin.y(face);
            int z = skin.z(face);
            if (glow[region] != 0) {
                out.add(face(toWorld, eye, x, y, z, direction, 0.01, glow[region]));
                used++;
            }
            if (haze[region] > 0.0 && ((x * 31 + y * 17 + z * 7) & 3) == 0) {
                double phase = accessibility.motionReduced() ? 0.0
                        : Math.sin(seconds * 1.1 + (x * 0.37 + y * 0.23 + z * 0.31));
                int alpha = (int) Math.round(255.0 * 0.10 * haze[region] * (0.75 + 0.25 * phase));
                out.add(face(toWorld, eye, x, y, z, direction, HAZE_LIFT + 0.08 * phase,
                        alpha << 24 | 0xffd8a8));
                used++;
            }
            if (plasma != 0) {
                int[] n = HullSkin.DIRECTIONS[direction];
                double facing = n[0] * look.plasmaX() + n[1] * look.plasmaY() + n[2] * look.plasmaZ();
                if (facing > 0.2) {
                    int alpha = (int) Math.round((plasma >>> 24) * Math.min(1.0, facing));
                    out.add(face(toWorld, eye, x, y, z, direction, 0.12 + 0.3 * facing,
                            alpha << 24 | (plasma & 0xffffff)));
                    used++;
                }
            }
        }
        return used;
    }

    /** A few flames streaming back off the leading faces, out of the shared hull-spark budget. */
    private static void streamers(ClientLevel level, HullSkin skin, Matrix4dc toWorld,
            EnvironmentLookWire.ShipLook look) {
        if (skin.size() == 0) {
            return;
        }
        int asked = Math.max(1, look.plasmaPermille() / 250);
        int cap = GraphicsSettingsHolder.get().profile().targets().hullSparksPerTick();
        int granted = HullImpactClientState.sparkBudget().grant(asked, HullImpactClientState.tick(), cap);
        Vector3d back = toWorld.transformDirection(new Vector3d(-look.plasmaX(), -look.plasmaY(), -look.plasmaZ()));
        if (back.lengthSquared() < 1e-9) {
            return;
        }
        back.normalize().mul(0.6);
        long seed = EnvironmentLookClient.tick() * 0x9E3779B97F4A7C15L ^ look.engineId();
        for (int i = 0; i < granted; i++) {
            seed = seed * 6_364_136_223_846_793_005L + 1_442_695_040_888_963_407L;
            int face = (int) Math.floorMod(seed >>> 17, (long) skin.size());
            int[] n = HullSkin.DIRECTIONS[skin.direction(face)];
            if (n[0] * look.plasmaX() + n[1] * look.plasmaY() + n[2] * look.plasmaZ() <= 0.2) {
                continue;
            }
            Vector3d at = toWorld.transformPosition(new Vector3d(skin.x(face) + 0.5 + n[0] * 0.6,
                    skin.y(face) + 0.5 + n[1] * 0.6, skin.z(face) + 0.5 + n[2] * 0.6));
            level.addParticle(ParticleTypes.FLAME, at.x, at.y, at.z, back.x, back.y, back.z);
        }
    }

    /** A soft glare toward an erupting star, drawn as a camera-facing fan far off in its direction. */
    private static void glare(Vector3d eye, double seconds, AccessibilityConfig accessibility, List<Quad> out) {
        EnvironmentLookWire.CrewLook crew = EnvironmentLookClient.crew();
        double strength = EnvironmentLooks.glare(crew.flareStage(), crew.flarePeakPermille(), seconds,
                accessibility.flashReduced());
        Vector3d toward = new Vector3d(crew.sunX(), crew.sunY(), crew.sunZ());
        if (strength <= 0.0 || toward.lengthSquared() < 1e-9) {
            return;
        }
        toward.normalize();
        // Nearer than any render distance's far plane; the world nearer still covers it, as it would the sun.
        double distance = 120.0;
        Vector3d centre = new Vector3d(toward).mul(distance);
        Vector3d right = new Vector3d(toward).cross(0, 1, 0);
        if (right.lengthSquared() < 1e-6) {
            right.set(1, 0, 0);
        }
        right.normalize();
        Vector3d up = new Vector3d(right).cross(toward).normalize();
        // Rings of quads from a bright core to a faint edge: a radial falloff without a texture.
        int[] rings = {12, 28, 50};
        double[] alphas = {0.55, 0.25, 0.08};
        for (int ring = 0; ring < rings.length; ring++) {
            double size = rings[ring];
            int alpha = (int) Math.round(255.0 * Math.min(1.0, alphas[ring] * strength));
            int colour = alpha << 24 | (ring == 0 ? 0xfff8e0 : ring == 1 ? 0xffe0a0 : 0xffb060);
            float[] xyz = new float[12];
            double[][] signs = {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}};
            for (int i = 0; i < 4; i++) {
                xyz[i * 3] = (float) (centre.x + (right.x * signs[i][0] + up.x * signs[i][1]) * size);
                xyz[i * 3 + 1] = (float) (centre.y + (right.y * signs[i][0] + up.y * signs[i][1]) * size);
                xyz[i * 3 + 2] = (float) (centre.z + (right.z * signs[i][0] + up.z * signs[i][1]) * size);
            }
            out.add(new Quad(xyz, colour));
        }
    }

    private static Quad face(Matrix4dc toWorld, Vector3d eye, int x, int y, int z, int direction, double lift,
            int argb) {
        int[] n = HullSkin.DIRECTIONS[direction];
        double[][] corners = CORNERS[direction];
        Vector3d scratch = new Vector3d();
        float[] xyz = new float[12];
        for (int i = 0; i < 4; i++) {
            double[] c = corners[i];
            toWorld.transformPosition(scratch.set(x + c[0] + n[0] * lift, y + c[1] + n[1] * lift,
                    z + c[2] + n[2] * lift));
            xyz[i * 3] = (float) (scratch.x - eye.x);
            xyz[i * 3 + 1] = (float) (scratch.y - eye.y);
            xyz[i * 3 + 2] = (float) (scratch.z - eye.z);
        }
        return new Quad(xyz, argb);
    }

    private static double[][] corners(int[] n) {
        if (n[0] != 0) {
            double x = n[0] > 0 ? 1 : 0;
            return new double[][] {{x, 0, 0}, {x, 1, 0}, {x, 1, 1}, {x, 0, 1}};
        }
        if (n[1] != 0) {
            double y = n[1] > 0 ? 1 : 0;
            return new double[][] {{0, y, 0}, {1, y, 0}, {1, y, 1}, {0, y, 1}};
        }
        double z = n[2] > 0 ? 1 : 0;
        return new double[][] {{0, 0, z}, {1, 0, z}, {1, 1, z}, {0, 1, z}};
    }

    private static void draw(Matrix4f pose, List<Quad> quads) {
        if (quads.isEmpty()) {
            return;
        }
        Tesselator tesselator = Tesselator.getInstance();
        BufferBuilder buffer = tesselator.getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        try {
            for (Quad quad : quads) {
                float r = ((quad.argb() >> 16) & 0xFF) / 255.0f;
                float g = ((quad.argb() >> 8) & 0xFF) / 255.0f;
                float b = (quad.argb() & 0xFF) / 255.0f;
                float a = ((quad.argb() >>> 24) & 0xFF) / 255.0f;
                for (int i = 0; i < 4; i++) {
                    buffer.vertex(pose, quad.xyz()[i * 3], quad.xyz()[i * 3 + 1], quad.xyz()[i * 3 + 2])
                            .color(r, g, b, a).endVertex();
                }
            }
        } finally {
            tesselator.end();
        }
    }

    /** @return how many quads the last frame drew, for diagnostics */
    public static String describe() {
        return "environment vfx #1055: faces=" + drawnFaces + " enabled=" + ENABLED + " "
                + EnvironmentLookClient.describe();
    }

}
