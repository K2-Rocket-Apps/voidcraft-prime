package dev.voidcraft.adapter.fabric.client.space;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.client.space.BodyCulling;
import dev.voidcraft.client.space.BodyDetail;
import dev.voidcraft.client.space.BodyEffects;
import dev.voidcraft.client.space.BodySpin;
import dev.voidcraft.client.space.CelestialPlan;
import dev.voidcraft.client.space.CelestialTextures;
import dev.voidcraft.client.space.DayNightLook;
import dev.voidcraft.client.space.SkyDiagnostics;
import dev.voidcraft.client.space.SkyDraw;
import dev.voidcraft.client.space.SkyScene;
import dev.voidcraft.client.space.SkySettings;
import dev.voidcraft.client.space.SkySmoother;
import dev.voidcraft.client.space.ViewCone;
import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.model.celestial.BodyPresentation;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.network.chat.Component;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Draws one sky's stars, planets and moons with the space shaders (ADR-0126 D4).
 *
 * <p>Each body is one draw: a camera-facing square on the sky shell that just covers the body, its
 * atmosphere and its ring, or, when the body fills more than about a radian of sky, a box around the
 * camera, so a planet seen from low orbit is still drawn whole. The vertices are camera-relative and in
 * world axes; the view rotation is put on the model-view matrix for the draw, so the shader reads each
 * fragment's world ray straight from its interpolated position.
 *
 * <p>What it is told and how it is placed:
 * <ul>
 *   <li>direction and apparent size from the sky, glided by {@link SkySmoother} between skies;</li>
 *   <li>the turn the sky carried, advanced by the spin rate for the time since it arrived;</li>
 *   <li>the star's direction from the body, so the lit side, the terminator and a crescent are right.</li>
 * </ul>
 *
 * <p>Returns false for a body it cannot draw, and the caller draws the body's plain disc instead
 * (ADR-0060 D5).
 */
final class CelestialPass {

    /** Where geometry is put, in blocks: inside the far plane at any render distance, like every sky draw. */
    private static final double SHELL = 100.0;

    /** A body whose drawn reach is wider than this many radians is drawn on a box around the camera. */
    private static final double BOX_ABOVE = CelestialPlan.BOX_ABOVE;

    /** How far past the cube's inscribed radius a quad must reach to hold its corners. */
    private static final double CORNER = CelestialPlan.CORNER;

    private static final SkySmoother SMOOTHER = new SkySmoother();
    private static final Set<CelestialKey> INSIDE = new HashSet<>();

    /**
     * Each body's tier last frame, so a body on a boundary does not flicker between two. One map for each pass: the
     * viewscreen's nested pass is capped lower and measures its own pixels, and must not move the main view's tiers.
     */
    private static final Map<CelestialKey, BodyDetail> MAIN_TIERS = new HashMap<>();
    private static final Map<CelestialKey, BodyDetail> SECONDARY_TIERS = new HashMap<>();

    /** What the last frame did with each body: one for the main view and one for the viewscreen's nested pass. */
    private static final SkyDiagnostics MAIN_DIAGNOSTICS = new SkyDiagnostics();
    private static final SkyDiagnostics SECONDARY_DIAGNOSTICS = new SkyDiagnostics();

    private final Matrix4f view;
    private final SkySettings settings;
    private final Optional<SkyDraw.Celestial> star;
    private final double now;
    private final long gameTime;
    private final float partialTick;
    private final Map<SkyDraw.Celestial, CelestialPlan.Decision> decisions = new IdentityHashMap<>();
    private final SkyDiagnostics diagnostics;
    private final BodyDetail cap;
    private final long startedNanos = System.nanoTime();

    CelestialPass(Matrix4f view, SkySettings settings, SkyScene.Frame frame, Optional<ViewCone> cone) {
        this.view = new Matrix4f(view);
        this.settings = settings;
        // Stars and dust come first in a frame's draws and are thousands of points; the bodies follow them.
        List<SkyDraw> draws = frame.draws();
        List<SkyDraw> bodyDraws = draws.subList(Math.min(draws.size(), frame.starCount() + frame.dustCount()),
                draws.size());
        this.star = bodyDraws.stream()
                .filter(SkyDraw.Celestial.class::isInstance)
                .map(SkyDraw.Celestial.class::cast)
                .filter(SkyDraw.Celestial::star)
                .findFirst();
        this.now = System.nanoTime() / 1.0e9;
        Minecraft client = Minecraft.getInstance();
        this.gameTime = client.level == null ? 0L : client.level.getGameTime();
        this.partialTick = client.getFrameTime();
        this.diagnostics = settings.secondaryPass() ? SECONDARY_DIAGNOSTICS : MAIN_DIAGNOSTICS;
        this.diagnostics.begin();

        List<SkyDraw.Celestial> celestials = new ArrayList<>();
        for (SkyDraw draw : bodyDraws) {
            if (draw instanceof SkyDraw.Celestial celestial) {
                celestials.add(celestial);
            }
        }
        // The richer detail needs the fancy sky, and the viewscreen's nested pass is always the reduced one (ADR-0060
        // D6); a startup property can lower it further for a before-and-after picture.
        this.cap = BodyDetail.capFor(settings.fancy(), settings.secondaryPass(),
                SpaceVisualSettings.bodyDetailCap());
        for (CelestialPlan.Decision decision : CelestialPlan.plan(celestials,
                body -> SMOOTHER.pose(body.key(), body.direction(), body.radiusRadians(), now), settings, cone, cap,
                settings.secondaryPass() ? SECONDARY_TIERS : MAIN_TIERS)) {
            decisions.put(decision.body(), decision);
        }
    }

    /** Forget every glide and notice: a new world, a new dimension. */
    static void reset() {
        SMOOTHER.clear();
        INSIDE.clear();
        MAIN_TIERS.clear();
        SECONDARY_TIERS.clear();
        MAIN_DIAGNOSTICS.reset();
        SECONDARY_DIAGNOSTICS.reset();
    }

    /** @return the main view's last frame as the diagnostics record it */
    static SkyDiagnostics mainDiagnostics() {
        return MAIN_DIAGNOSTICS;
    }

    /** @return the viewscreen's nested pass's last frame as the diagnostics record it */
    static SkyDiagnostics secondaryDiagnostics() {
        return SECONDARY_DIAGNOSTICS;
    }

    /**
     * @param body the body
     * @return whether it was dealt with; false sends the caller to its plain disc (a body culled is dealt with: there
     *     is nothing to draw)
     */
    boolean draw(SkyDraw.Celestial body) {
        CelestialPlan.Decision decision = decisions.get(body);
        if (decision == null) {
            return false;
        }
        BodyPresentation look = body.presentation();
        double spin = BodySpin.angleAt(look, gameTime, partialTick);
        if (!decision.drawn()) {
            record(decision, spin, decision.culling() == BodyCulling.Reason.OFF_SCREEN
                    ? SkyDiagnostics.Outcome.CULLED_OFF_SCREEN : SkyDiagnostics.Outcome.CULLED_OCCLUDED);
            return true;
        }
        if (!SpaceVisualSettings.cubeBodies()) {
            record(decision, spin, SkyDiagnostics.Outcome.DISC_SETTING);
            return false;
        }
        if (decision.detail() == BodyDetail.DISC) {
            // Too small to hold a surface, or capped to a disc by a setting: no map is painted for it either way.
            record(decision, spin, SkyDiagnostics.discOutcome(decision.diameterPixels(), cap));
            return false;
        }
        Optional<ShaderInstance> program = body.star() ? SpaceShaders.star() : SpaceShaders.body();
        if (program.isEmpty()) {
            record(decision, spin, SkyDiagnostics.Outcome.DISC_NO_SHADER);
            return false;
        }
        ShaderInstance shader = program.get();
        Optional<SpaceTextures.Atlas> painted = SpaceTextures.body(body.key(), look.category());
        if (painted.isEmpty()) {
            record(decision, spin, SpaceTextures.failed(body.key())
                    ? SkyDiagnostics.Outcome.DISC_MAP_FAILED : SkyDiagnostics.Outcome.DISC_PAINTING);
            return false;
        }
        SpaceTextures.Atlas atlas = painted.get();
        SkySmoother.Pose pose = decision.pose();
        WorldVector centre = pose.direction();
        // The cube is one unit away and its inscribed sphere has the apparent radius: tan, as the server's atan2.
        double half = Math.tan(Math.min(pose.angularRadius(), 1.5));

        Matrix4f worldToBody = worldToBody(look.spinAxis(), spin);
        noticeInside(body.key(), worldToBody, centre, half);

        double reach = decision.reachRadians();
        if (body.star()) {
            setStarUniforms(shader, body, look, centre, half, worldToBody, atlas, reach);
        } else {
            setBodyUniforms(shader, body, look, centre, half, worldToBody, spin, atlas, decision.detail());
        }

        PoseStack modelView = RenderSystem.getModelViewStack();
        modelView.pushPose();
        try {
            modelView.mulPoseMatrix(view);
            RenderSystem.applyModelViewMatrix();
            // Every body's square lies on its own tangent plane; with the depth test on, two that overlap would cut
            // each other along the planes' intersection. Order is the depth ranks' job, never the depth buffer's.
            RenderSystem.disableDepthTest();
            RenderSystem.setShader(() -> shader);
            RenderSystem.setShaderTexture(0, atlas.id());
            if (body.star()) {
                RenderSystem.blendFunc(GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE);
            } else {
                RenderSystem.blendFunc(GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
            }
            Tesselator tesselator = Tesselator.getInstance();
            BufferBuilder buffer = tesselator.getBuilder();
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
            if (reach > BOX_ABOVE) {
                box(buffer);
            } else {
                billboard(buffer, centre, reach);
            }
            tesselator.end();
        } finally {
            modelView.popPose();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.enableDepthTest();
            RenderSystem.defaultBlendFunc();
        }
        record(decision, spin, body.star() ? SkyDiagnostics.Outcome.STAR : SkyDiagnostics.Outcome.CUBE);
        return true;
    }

    /**
     * The plain disc for a body this pass did not draw as itself, at the place and size the decision judged it by (the
     * glided pose), not the server's raw ones: culling and the picture must be about the same disc.
     *
     * @param body the body {@link #draw} sent to its plain disc
     * @return the disc to draw
     */
    SkyDraw.Disc fallbackFor(SkyDraw.Celestial body) {
        SkyDraw.Disc plain = body.fallback();
        CelestialPlan.Decision decision = decisions.get(body);
        if (decision == null) {
            return plain;
        }
        double radius = Math.max(decision.pose().angularRadius(), 0.75 * settings.pixelAngleRadians());
        return new SkyDraw.Disc(decision.pose().direction(), radius, plain.rgb(), plain.alpha(), plain.glow(),
                plain.lightDirection(), plain.pulses());
    }

    private void record(CelestialPlan.Decision decision, double spin, SkyDiagnostics.Outcome outcome) {
        BodyPresentation look = decision.body().presentation();
        diagnostics.record(new SkyDiagnostics.Entry(decision.body().key(), look.category(), decision.body().star(),
                look.depthRank(), decision.diameterPixels(), decision.detail(), outcome, spin,
                look.sunward().isPresent(), look.nightLightFraction()));
    }

    /**
     * Ends the pass: drops glides for bodies no longer in the sky and commits what the frame did to the diagnostics.
     *
     * @param sky the sky the frame was drawn from
     */
    void finish(SkyProjection sky) {
        // Every frame, drawn or not: bodies are posed (and so tracked) whatever becomes of them, and with cubes off or
        // every body a disc nothing would ever be forgotten otherwise.
        SMOOTHER.prune(now);
        diagnostics.commit(gameTime, partialTick, settings.secondaryPass(), sky.revision(), sky.available(),
                System.nanoTime() - startedNanos, SkyProjectionClientState.refusal());
    }

    private void setBodyUniforms(ShaderInstance shader, SkyDraw.Celestial body, BodyPresentation look,
            WorldVector centre, double half, Matrix4f worldToBody, double spin, SpaceTextures.Atlas atlas,
            BodyDetail detail) {
        shader.safeGetUniform("WorldToBody").set(worldToBody);
        DayNightLook dayNight = DayNightLook.of(look);
        shader.safeGetUniform("DayNight").set((float) dayNight.nightLight(), (float) dayNight.terminatorFrom(),
                (float) dayNight.terminatorTo(), detail == BodyDetail.FULL ? 1.0f : 0.0f);
        shader.safeGetUniform("BodyCentre").set((float) centre.x(), (float) centre.y(), (float) centre.z());
        shader.safeGetUniform("HalfExtent").set((float) half);
        if (look.sunward().isPresent()) {
            WorldVector sun = look.sunward().get();
            shader.safeGetUniform("SunDir").set((float) sun.x(), (float) sun.y(), (float) sun.z(), 1.0f);
        } else {
            shader.safeGetUniform("SunDir").set(0.0f, 1.0f, 0.0f, 0.0f);
        }
        int sunRgb = star.map(SkyDraw.Celestial::rgb).orElse(0xFFF4E0);
        shader.safeGetUniform("SunColor").set(towardWhite(sunRgb, 16), towardWhite(sunRgb, 8),
                towardWhite(sunRgb, 0));
        int air = look.atmosphereRgb();
        shader.safeGetUniform("Atmosphere").set(((air >> 16) & 0xFF) / 255.0f, ((air >> 8) & 0xFF) / 255.0f,
                (air & 0xFF) / 255.0f, look.atmosphereDensity() / 255.0f);
        shader.safeGetUniform("AtmosphereReach").set((float) look.atmosphereFraction());
        // The cloud deck turns a little faster than the ground under it, unless the player asked for less motion.
        shader.safeGetUniform("Clouds").set(look.cloudCover() / 255.0f,
                (float) BodyEffects.cloudDeck(settings, spin, now));
        if (look.hasRing()) {
            shader.safeGetUniform("Ring").set(look.ringInner() / 50.0f, look.ringOuter() / 50.0f, 1.0f, 0.0f);
        } else {
            shader.safeGetUniform("Ring").set(0.0f, 0.0f, 0.0f, 0.0f);
        }
        int ring = look.ringRgb();
        shader.safeGetUniform("RingColor").set(((ring >> 16) & 0xFF) / 255.0f, ((ring >> 8) & 0xFF) / 255.0f,
                (ring & 0xFF) / 255.0f);
        shader.safeGetUniform("Texel").set((float) atlas.width(), (float) atlas.height(),
                sharpTexels(body, atlas) ? 1.0f : 0.0f, 0.0f);
        shader.safeGetUniform("Opacity").set(1.0f);
    }

    private void setStarUniforms(ShaderInstance shader, SkyDraw.Celestial body, BodyPresentation look,
            WorldVector centre, double half, Matrix4f worldToBody, SpaceTextures.Atlas atlas,
            double reach) {
        shader.safeGetUniform("WorldToBody").set(worldToBody);
        shader.safeGetUniform("BodyCentre").set((float) centre.x(), (float) centre.y(), (float) centre.z());
        shader.safeGetUniform("HalfExtent").set((float) half);
        int rgb = body.rgb();
        shader.safeGetUniform("CoreColor").set(((rgb >> 16) & 0xFF) / 255.0f, ((rgb >> 8) & 0xFF) / 255.0f,
                (rgb & 0xFF) / 255.0f);
        int corona = look.atmosphereRgb() != 0 ? look.atmosphereRgb() : rgb;
        shader.safeGetUniform("CoronaColor").set(((corona >> 16) & 0xFF) / 255.0f, ((corona >> 8) & 0xFF) / 255.0f,
                (corona & 0xFF) / 255.0f, (float) Math.max(0.08, look.atmosphereFraction() * 1.6));
        // flashReduced caps the glare's peak; it never flickers either way.
        shader.safeGetUniform("Glare").set(BodyEffects.glare(settings), (float) glareRadius());
        shader.safeGetUniform("Texel").set((float) atlas.width(), (float) atlas.height(),
                sharpTexels(body, atlas) ? 1.0f : 0.0f, (float) Math.min(reach, BOX_ABOVE + 0.5));
        shader.safeGetUniform("Opacity").set(1.0f);
    }

    /** The smallest glare a star gets: about four pixels, so a far star still reads as bright. */
    private double glareRadius() {
        return settings.pixelAngleRadians() * 4.0;
    }

    /**
     * Whether a face is big enough on screen that its texels should be drawn as crisp pixels: from about where a
     * body is drawn at full detail (a face of 128 texels across 96 pixels), so the ground is crisp wherever the cloud
     * deck's own cells are, and a close body never shows a blurred map under sharp clouds. Below that a texel is
     * well under a pixel and filtering keeps it from shimmering as the body turns.
     */
    private boolean sharpTexels(SkyDraw.Celestial body, SpaceTextures.Atlas atlas) {
        return 2.0 * body.radiusRadians() / settings.pixelAngleRadians() > atlas.width() / 3.0 * 0.75;
    }

    /**
     * Says once, when the camera goes inside a body's cube, that there is no surface there yet. The picture
     * is an overcast fill; this is the words for it.
     */
    private static void noticeInside(CelestialKey key, Matrix4f worldToBody, WorldVector centre, double half) {
        Vector3f camera = worldToBody.transformDirection(
                new Vector3f((float) -centre.x(), (float) -centre.y(), (float) -centre.z()));
        boolean inside = Math.max(Math.abs(camera.x), Math.max(Math.abs(camera.y), Math.abs(camera.z))) < half;
        if (inside && INSIDE.add(key)) {
            Minecraft client = Minecraft.getInstance();
            if (client.gui != null) {
                client.gui.setOverlayMessage(Component.translatable("voidcraft.space.no_surface"), false);
            }
        } else if (!inside) {
            INSIDE.remove(key);
        }
    }

    /**
     * The rotation from world axes into the body's: the body's +Y is its spin axis, and it has turned
     * {@code spin} radians about it.
     */
    static Matrix4f worldToBody(WorldVector axis, double spin) {
        Quaternionf tilt = new Quaternionf().rotationTo(0.0f, 1.0f, 0.0f, (float) axis.x(), (float) axis.y(),
                (float) axis.z());
        Quaternionf bodyToWorld = new Quaternionf(tilt).rotateY((float) spin);
        return new Matrix4f().rotation(bodyToWorld.conjugate());
    }

    /** A square on the sky shell facing the camera, centred on the body and {@code reach} radians across. */
    private static void billboard(BufferBuilder buffer, WorldVector centre, double reach) {
        double refX = 0.0;
        double refY = 1.0;
        if (Math.abs(centre.y()) > 0.999) {
            refX = 1.0;
            refY = 0.0;
        }
        double rx = centre.y() * 0.0 - centre.z() * refY;
        double ry = centre.z() * refX - centre.x() * 0.0;
        double rz = centre.x() * refY - centre.y() * refX;
        double length = Math.sqrt(rx * rx + ry * ry + rz * rz);
        rx /= length;
        ry /= length;
        rz /= length;
        double ux = ry * centre.z() - rz * centre.y();
        double uy = rz * centre.x() - rx * centre.z();
        double uz = rx * centre.y() - ry * centre.x();
        double size = SHELL * Math.tan(reach);
        double cx = centre.x() * SHELL;
        double cy = centre.y() * SHELL;
        double cz = centre.z() * SHELL;
        corner(buffer, cx - rx * size - ux * size, cy - ry * size - uy * size, cz - rz * size - uz * size);
        corner(buffer, cx + rx * size - ux * size, cy + ry * size - uy * size, cz + rz * size - uz * size);
        corner(buffer, cx + rx * size + ux * size, cy + ry * size + uy * size, cz + rz * size + uz * size);
        corner(buffer, cx - rx * size + ux * size, cy - ry * size + uy * size, cz - rz * size + uz * size);
    }

    /** A box around the camera: every direction gets a fragment, for a body that fills the sky. */
    private static void box(BufferBuilder buffer) {
        double s = SHELL * 0.57;
        double[][] corners = {
            {-s, -s, -s}, {s, -s, -s}, {s, s, -s}, {-s, s, -s},
            {-s, -s, s}, {s, -s, s}, {s, s, s}, {-s, s, s},
        };
        int[][] faces = {
            {0, 1, 2, 3}, {5, 4, 7, 6}, {4, 0, 3, 7}, {1, 5, 6, 2}, {3, 2, 6, 7}, {4, 5, 1, 0},
        };
        for (int[] face : faces) {
            for (int index : face) {
                corner(buffer, corners[index][0], corners[index][1], corners[index][2]);
            }
        }
    }

    private static void corner(BufferBuilder buffer, double x, double y, double z) {
        buffer.vertex((float) x, (float) y, (float) z).endVertex();
    }

    /** One channel of a star's colour, pulled halfway toward white: sunlight is near white whatever the star's tint. */
    private static float towardWhite(int rgb, int shift) {
        float channel = ((rgb >> shift) & 0xFF) / 255.0f;
        return 0.5f + 0.5f * channel;
    }
}
