package dev.voidcraft.adapter.fabric.client.projectile;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.projectile.ProjectilePose;
import dev.voidcraft.client.weapon.FlakBurstPlan.Lod;
import dev.voidcraft.client.weapon.FlakBurstPlan;
import dev.voidcraft.client.weapon.FlakImpactPlan;
import dev.voidcraft.client.weapon.FlakShellLook;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.weapon.FlakTuning;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * Draws flak shells in flight and flak bursts (Issue #716) in world space after the translucent pass.
 *
 * <p>A shell is a small brass body with a hot halo and a tapering tracer no longer than the path it has
 * flown. A burst is drawn from its {@link FlakBurstPlan}, layer by layer: haze (alpha blended, behind),
 * tumbling debris, then the additive layers (core flash, fireball lumps, fragment streaks, micro-bursts,
 * shock rings, embers). Distance thins detail by {@link Lod}; quality was already applied when the burst
 * was planned. Every vertex comes from a pure read of {@link FlakFxState} and the projectile tracks, so a
 * viewscreen's nested pass draws the same frame and advances nothing.
 */
public final class FlakFxRenderer {

    /** The effect atlas: glow, star, two smoke puffs. */
    public static final ResourceLocation ATLAS = new ResourceLocation("voidcraft", "textures/effect/flak_fx.png");

    private static final int GLOW = 0;
    private static final int STAR = 1;
    private static final int SMOKE = 2;
    private static final int DEBRIS_RGB = 0x2A2622;
    private static final int BODY_RGB = 0x6E5C3C;

    private FlakFxRenderer() {
    }

    /** Registers the world pass. */
    public static void registerAll() {
        FlakFxShaders.register();
        WorldRenderEvents.AFTER_TRANSLUCENT.register(FlakFxRenderer::render);
    }

    private record ShellDraw(double x, double y, double z, double hx, double hy, double hz, FlakShellLook look,
            double flown) {
    }

    private static void render(WorldRenderContext context) {
        if (context.world() == null || context.matrixStack() == null || context.camera() == null) {
            return;
        }
        List<FlakFxState.Burst> bursts = FlakFxState.bursts();
        Camera camera = context.camera();
        Vec3 eye = camera.getPosition();
        float frame = Float.isFinite(context.tickDelta()) ? Math.max(0f, Math.min(1f, context.tickDelta())) : 0f;
        List<ShellDraw> shells = shells(eye, frame);
        List<FlakFxState.Muzzle> muzzles = FlakFxState.muzzles();
        long tick = FlakFxState.tick();
        List<HitDraw> hits = hits(context, eye, tick + (double) frame);
        if (bursts.isEmpty() && shells.isEmpty() && muzzles.isEmpty() && hits.isEmpty()) {
            return;
        }
        double partial = frame;
        boolean flashReduced = AccessibilityHolder.get().flashReduced();
        boolean motionReduced = AccessibilityHolder.get().motionReduced();
        Matrix4f pose = context.matrixStack().last().pose();
        Quads q = new Quads(pose, camera.getLeftVector(), camera.getUpVector());
        Tesselator tesselator = Tesselator.getInstance();
        double night = Math.min(1.0, Math.max(0.0, context.world().getStarBrightness(frame) * 2.0));
        try {
            RenderSystem.enableBlend();
            RenderSystem.disableCull();
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);

            // Haze, alpha blended, first: it sits behind the bright layers.
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(FlakFxShaders.blended());
            RenderSystem.setShaderTexture(0, ATLAS);
            q.begin(tesselator.getBuilder(), DefaultVertexFormat.POSITION_TEX_COLOR);
            for (FlakFxState.Burst burst : bursts) {
                haze(q, burst, eye, tick - burst.spawnTick() + partial, 1.0 - night);
            }
            for (HitDraw hit : hits) {
                hitSmoke(q, hit);
            }
            q.end(tesselator);

            // Debris and shell bodies, alpha blended, untextured.
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            q.begin(tesselator.getBuilder(), DefaultVertexFormat.POSITION_COLOR);
            for (FlakFxState.Burst burst : bursts) {
                debris(q, burst, eye, tick - burst.spawnTick() + partial);
            }
            for (ShellDraw shell : shells) {
                body(q, shell);
            }
            for (HitDraw hit : hits) {
                hitChips(q, hit);
            }
            q.end(tesselator);

            // Everything that glows, additive.
            RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
            RenderSystem.setShader(FlakFxShaders.additive());
            // Added light saturates a daylight sky to flat white; at noon the glow is held back (the
            // fireball's body is then the blended layer drawn with the haze), at night it burns in full.
            q.gain = 0.35 + 0.65 * night;
            RenderSystem.setShaderTexture(0, ATLAS);
            q.begin(tesselator.getBuilder(), DefaultVertexFormat.POSITION_TEX_COLOR);
            for (FlakFxState.Burst burst : bursts) {
                glow(q, burst, eye, tick - burst.spawnTick() + partial, flashReduced, motionReduced);
            }
            for (ShellDraw shell : shells) {
                tracer(q, shell);
            }
            for (FlakFxState.Muzzle muzzle : muzzles) {
                muzzleGlow(q, muzzle, eye, tick - muzzle.tick() + partial, flashReduced);
            }
            for (HitDraw hit : hits) {
                hitGlow(q, hit, flashReduced);
            }
            q.end(tesselator);
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
        }
    }

    private static List<ShellDraw> shells(Vec3 eye, float frame) {
        List<ShellDraw> out = new ArrayList<>();
        int flak = MunitionKind.FLAK.ordinal();
        long clientTick = ProjectileClientState.tick();
        double partial = ProjectileClientState.partialTick(frame);
        ProjectilePose pose = new ProjectilePose();
        ProjectileClientState.tracks().forEachTrack(track -> {
            if (track.munitionKindOrdinal() != flak || track.expired(clientTick)) {
                return;
            }
            track.sample(clientTick, partial, pose);
            FlakFxState.Shell shell = FlakFxState.shell(track.projectileVisualId());
            ComponentGrade grade = shell == null ? ComponentGrade.STANDARD : shell.grade();
            FlakShellLook look = FlakShellLook.of(grade);
            double flown = shell == null ? look.tracerLength()
                    : FlakTuning.of(grade).muzzleSpeedMetresPerTick() * (FlakFxState.tick() - shell.shotTick() + frame);
            out.add(new ShellDraw(pose.worldX() - eye.x, pose.worldY() - eye.y, pose.worldZ() - eye.z,
                    pose.headingX(), pose.headingY(), pose.headingZ(), look, flown));
        });
        return out;
    }

    /** The world-space glow a muzzle flash throws: a soft bloom and a star, seen from any side. */
    private static void muzzleGlow(Quads q, FlakFxState.Muzzle muzzle, Vec3 eye, double age, boolean flashReduced) {
        FlakFxState.Shell shell = FlakFxState.shell(muzzle.shellId());
        FlakShellLook look = FlakShellLook.of(shell == null ? ComponentGrade.STANDARD : shell.grade());
        double flash = look.flash(age) * (flashReduced ? 0.45 : 1.0);
        if (flash <= 0.0) {
            return;
        }
        double x = muzzle.x() - eye.x;
        double y = muzzle.y() - eye.y;
        double z = muzzle.z() - eye.z;
        double size = look.muzzleGlow() * (0.8 + 0.5 * age / look.flashTicks());
        q.billboard(x, y, z, size * 1.8, 0.0, GLOW, look.tailRgb(), flash * 0.55);
        q.billboard(x, y, z, size, muzzle.shellId() * 0.7, STAR, look.tracerRgb(), flash);
    }

    // --- shells ----------------------------------------------------------------------------------------

    private static void tracer(Quads q, ShellDraw s) {
        double distance = Math.sqrt(s.x() * s.x() + s.y() * s.y() + s.z() * s.z());
        FlakShellLook look = s.look();
        q.billboard(s.x(), s.y(), s.z(), Math.max(look.haloSize(), distance * 0.006), 0.0, GLOW, look.tracerRgb(),
                0.95);
        if (distance > FlakShellLook.TRACER_METRES) {
            return;
        }
        double length = look.tracerFor(s.flown());
        if (length < 0.05) {
            return;
        }
        double width = Math.max(look.tracerWidth(), distance * 0.0025);
        double hx = s.x() - s.hx() * length * 0.25;
        double hy = s.y() - s.hy() * length * 0.25;
        double hz = s.z() - s.hz() * length * 0.25;
        q.ribbon(s.x(), s.y(), s.z(), hx, hy, hz, width, width * 0.8, look.tracerRgb(), 1.0, look.tracerRgb(), 0.85);
        q.ribbon(hx, hy, hz, s.x() - s.hx() * length, s.y() - s.hy() * length, s.z() - s.hz() * length,
                width * 0.8, width * 0.25, look.tailRgb(), 0.85, look.tailRgb(), 0.0);
    }

    private static void body(Quads q, ShellDraw s) {
        double distance = Math.sqrt(s.x() * s.x() + s.y() * s.y() + s.z() * s.z());
        if (distance > FlakShellLook.BODY_METRES) {
            return;
        }
        FlakShellLook look = s.look();
        double[] h = normalise(s.hx(), s.hy(), s.hz());
        double[] a = perpendicular(h);
        double[] b = cross(h, a);
        double len = look.bodyLength();
        double[] nose = {s.x() + h[0] * len * 0.55, s.y() + h[1] * len * 0.55, s.z() + h[2] * len * 0.55};
        double[] tail = {s.x() - h[0] * len * 0.45, s.y() - h[1] * len * 0.45, s.z() - h[2] * len * 0.45};
        double[] waist = {s.x() + h[0] * len * 0.05, s.y() + h[1] * len * 0.05, s.z() + h[2] * len * 0.05};
        int sides = 6;
        for (int i = 0; i < sides; i++) {
            double t0 = Math.PI * 2 * i / sides;
            double t1 = Math.PI * 2 * (i + 1) / sides;
            double[] p0 = around(waist, a, b, t0, look.bodyRadius());
            double[] p1 = around(waist, a, b, t1, look.bodyRadius());
            float shade = (float) (0.6 + 0.4 * Math.abs(Math.cos(t0 + 0.6)));
            q.colourTriangle(nose, p0, p1, FlakBurstPlan.mix(BODY_RGB, 0xC8A060, 0.35), shade, 1f);
            q.colourTriangle(tail, p1, p0, BODY_RGB, shade * 0.7f, 1f);
        }
    }

    // --- bursts ----------------------------------------------------------------------------------------

    private static void haze(Quads q, FlakFxState.Burst burst, Vec3 eye, double age, double day) {
        FlakBurstPlan.Plan plan = burst.plan();
        double cx = burst.x() - eye.x;
        double cy = burst.y() - eye.y;
        double cz = burst.z() - eye.z;
        double distance = Math.sqrt(cx * cx + cy * cy + cz * cz);
        Lod lod = Lod.of(distance);
        if (day > 0.05) {
            // By day the fireball needs a body of its own: the same lumps, blended, in fire colours.
            for (int i = 0; i < plan.lumps().size(); i += lod.lumpStride()) {
                FlakBurstPlan.Point lump = plan.lumps().get(i);
                double p = FlakBurstPlan.progress(lump, age);
                double alpha = FlakBurstPlan.lumpAlpha(p) * 0.7 * day;
                if (alpha <= 0.005) {
                    continue;
                }
                double out = 1.0 + 0.9 * Math.min(1.0, p * 2.0);
                double size = FlakBurstPlan.lumpSize(plan, lump, p);
                if (lod != Lod.NEAR) {
                    size = FlakBurstPlan.visibleSize(size, distance);
                }
                int rgb = FlakBurstPlan.mix(plan.palette().fire(), plan.palette().smoke(), Math.min(1.0, p * 1.6));
                q.billboard(cx + lump.x() * out, cy + lump.y() * out, cz + lump.z() * out, size * 0.85,
                        i * 2.3 + p * 0.6, SMOKE + (i & 1), rgb, alpha);
            }
        }
        int drawn = 0;
        for (int i = 0; i < plan.puffs().size() && drawn < lod.maxPuffs(); i++) {
            FlakBurstPlan.Point puff = plan.puffs().get(i);
            double p = FlakBurstPlan.progress(puff, age);
            double alpha = FlakBurstPlan.puffAlpha(p);
            if (alpha <= 0.005) {
                continue;
            }
            drawn++;
            double drift = 1.0 + 0.5 * Math.min(1.0, Math.max(0.0, p));
            int rgb = FlakBurstPlan.mix(FlakBurstPlan.mix(plan.palette().fire(), plan.palette().smoke(), 0.7),
                    plan.palette().smoke(), Math.min(1.0, p * 2.0));
            q.billboard(cx + puff.x() * drift, cy + puff.y() * drift, cz + puff.z() * drift,
                    FlakBurstPlan.puffSize(puff, p), i * 1.7 + age * 0.01, SMOKE + (i & 1), rgb, alpha);
        }
    }

    private static void debris(Quads q, FlakFxState.Burst burst, Vec3 eye, double age) {
        FlakBurstPlan.Plan plan = burst.plan();
        double cx = burst.x() - eye.x;
        double cy = burst.y() - eye.y;
        double cz = burst.z() - eye.z;
        if (!Lod.of(Math.sqrt(cx * cx + cy * cy + cz * cz)).drawsSmallDetail()) {
            return;
        }
        for (FlakBurstPlan.Mover chip : plan.chips()) {
            if (age >= chip.life()) {
                continue;
            }
            double d = chip.distance(age);
            double[] centre = {cx + chip.dx() * d, cy + chip.dy() * d, cz + chip.dz() * d};
            double[] dir = {chip.dx(), chip.dy(), chip.dz()};
            double[] a = perpendicular(dir);
            double[] b = cross(dir, a);
            double angle = Math.toRadians(chip.spin() * age);
            double[] u = mixAxes(a, b, angle, chip.size());
            double[] v = mixAxes(a, dir, angle * 0.7 + 1.0, chip.size() * 0.7);
            double fade = Math.min(1.0, (chip.life() - age) / (0.3 * chip.life()));
            int rgb = FlakBurstPlan.mix(plan.palette().ember(), DEBRIS_RGB, Math.min(1.0, age / 8.0));
            q.colourQuad(centre, u, v, rgb, (float) fade);
        }
    }

    private static void glow(Quads q, FlakFxState.Burst burst, Vec3 eye, double age, boolean flashReduced,
            boolean motionReduced) {
        FlakBurstPlan.Plan plan = burst.plan();
        FlakBurstPlan.Palette c = plan.palette();
        double cx = burst.x() - eye.x;
        double cy = burst.y() - eye.y;
        double cz = burst.z() - eye.z;
        double distance = Math.sqrt(cx * cx + cy * cy + cz * cz);
        Lod lod = Lod.of(distance);
        double flash = flashReduced ? 0.45 : 1.0;
        double spin = burst.spawnTick() * 0.37 + plan.radius();

        double core = FlakBurstPlan.coreAlpha(plan, age) * flash;
        if (core > 0.0) {
            double size = FlakBurstPlan.visibleSize(FlakBurstPlan.coreSize(plan, age), distance);
            q.billboard(cx, cy, cz, size * 1.7, spin, GLOW, c.hot(), core * 0.7);
            q.billboard(cx, cy, cz, size, spin + age * 0.2, STAR, c.core(), core);
        }
        double fireball = FlakBurstPlan.fireballAlpha(plan, age);
        if (fireball > 0.0) {
            double size = FlakBurstPlan.fireballSize(plan, age);
            if (lod != Lod.NEAR) {
                size = FlakBurstPlan.visibleSize(size, distance * 1.5);
            }
            q.billboard(cx, cy, cz, size, spin, GLOW, FlakBurstPlan.lumpColour(plan, age / (plan.expandTicks() * 1.6)),
                    fireball * 0.65);
            if (lod != Lod.NEAR) {
                // Far off, the lumps merge into a few pixels; a hot pip keeps the burst legible as one.
                q.billboard(cx, cy, cz, size * 0.45, spin, GLOW, c.hot(), fireball);
            }
        }
        for (int i = 0; i < plan.lumps().size(); i += lod.lumpStride()) {
            FlakBurstPlan.Point lump = plan.lumps().get(i);
            double p = FlakBurstPlan.progress(lump, age);
            double alpha = FlakBurstPlan.lumpAlpha(p) * 0.8;
            if (alpha <= 0.005) {
                continue;
            }
            double out = 1.0 + 0.9 * Math.min(1.0, p * 2.0);
            double size = FlakBurstPlan.lumpSize(plan, lump, p);
            if (lod != Lod.NEAR) {
                size = FlakBurstPlan.visibleSize(size, distance);
            }
            // Billowed, not round: the smoke tiles drawn additively give the fireball its texture.
            q.billboard(cx + lump.x() * out, cy + lump.y() * out, cz + lump.z() * out, size, i * 2.3 + p * 0.6,
                    SMOKE + (i & 1), FlakBurstPlan.lumpColour(plan, p), alpha);
        }
        for (int i = 0; i < plan.fragments().size(); i += lod.fragmentStride()) {
            FlakBurstPlan.Mover f = plan.fragments().get(i);
            double alpha = FlakBurstPlan.moverAlpha(f, age);
            if (alpha <= 0.005) {
                continue;
            }
            double head = f.distance(age);
            double tail = f.distance(Math.max(0.0, age - (f.spin() > 0.5 ? 2.5 : 1.5)));
            double width = lod == Lod.FAR ? Math.max(f.size(), distance * 0.002) : f.size();
            q.ribbon(cx + f.dx() * head, cy + f.dy() * head, cz + f.dz() * head,
                    cx + f.dx() * tail, cy + f.dy() * tail, cz + f.dz() * tail, width, width * 0.4,
                    FlakBurstPlan.mix(c.core(), c.hot(), age / f.life()), alpha, c.ember(), 0.0);
        }
        if (lod.drawsMicroBursts()) {
            for (FlakBurstPlan.Point micro : plan.microBursts()) {
                double p = FlakBurstPlan.progress(micro, age);
                double alpha = FlakBurstPlan.microAlpha(p) * flash;
                if (alpha <= 0.005) {
                    continue;
                }
                double mx = cx + micro.x();
                double my = cy + micro.y();
                double mz = cz + micro.z();
                double size = micro.size() * (0.7 + 1.1 * p);
                q.billboard(mx, my, mz, size * 1.6, p, GLOW, c.fire(), alpha * 0.6);
                q.billboard(mx, my, mz, size, micro.x() + p, STAR, c.hot(), alpha);
                if (lod.drawsSmallDetail()) {
                    double[] n = normalise(micro.x(), micro.y(), micro.z());
                    double[] a = perpendicular(n);
                    double[] b = cross(n, a);
                    double reach = size * (0.6 + 1.6 * p);
                    for (double[] s : new double[][] {a, b, {-a[0], -a[1], -a[2]}, {-b[0], -b[1], -b[2]}, n}) {
                        q.ribbon(mx + s[0] * reach, my + s[1] * reach, mz + s[2] * reach, mx, my, mz,
                                size * 0.12, size * 0.05, c.hot(), alpha, c.ember(), 0.0);
                    }
                }
            }
        }
        double ringAlpha = FlakBurstPlan.ringAlpha(plan, age);
        if (ringAlpha > 0.0) {
            double radius = FlakBurstPlan.ringRadius(plan, age);
            double width = radius * 0.05 + 0.08;
            int segments = lod == Lod.FAR ? 12 : 28;
            for (FlakBurstPlan.Direction ring : plan.rings()) {
                q.annulus(cx, cy, cz, new double[] {ring.x(), ring.y(), ring.z()}, radius, width, segments,
                        FlakBurstPlan.mix(c.hot(), c.ember(), age / plan.ringTicks()), ringAlpha * 0.45);
            }
        }
        if (lod != Lod.FAR) {
            int stride = lod == Lod.NEAR ? 1 : 2;
            for (int i = 0; i < plan.embers().size(); i += stride) {
                FlakBurstPlan.Mover ember = plan.embers().get(i);
                double alpha = FlakBurstPlan.emberAlpha(ember, age, motionReduced);
                if (alpha <= 0.005) {
                    continue;
                }
                double d = ember.distance(age);
                q.billboard(cx + ember.dx() * d, cy + ember.dy() * d, cz + ember.dz() * d, ember.size(), 0.0,
                        GLOW, c.ember(), alpha);
            }
        }
    }

    // --- committed hits (Stage 6) ---------------------------------------------------------------------------

    /**
     * One hit placed for this frame: its point camera-relative and its frame in world axes, re-read from the
     * struck ship's transform so the effect rides the ship.
     */
    private record HitDraw(FlakImpactPlan.Plan plan, double[] at, double[] n, double[] u, double[] v, double age,
            double distance) {
    }

    /** Pulls hull sparks down, metres per tick squared. */
    private static final double SPARK_GRAVITY = 0.012;
    /** Pulls debris down, metres per tick squared. */
    private static final double CHIP_GRAVITY = 0.02;
    /** Smoke rises, metres per tick. */
    private static final double SMOKE_RISE = 0.006;
    /** Past this, a hull hit draws only its flash. */
    private static final double HIT_DETAIL_METRES = 160.0;

    private static List<HitDraw> hits(WorldRenderContext context, Vec3 eye, double now) {
        List<FlakFxState.Hit> hits = FlakFxState.hits();
        List<HitDraw> out = new ArrayList<>(hits.size());
        for (FlakFxState.Hit hit : hits) {
            double age = now - hit.spawnTick();
            if (age < 0.0 || hit.plan().finished(age)) {
                continue;
            }
            Optional<Matrix4dc> toWorld = VsClientShipTransforms.renderShipToWorld(context.world(), hit.shipId());
            double[] world;
            double[] n;
            double[] u;
            double[] v;
            if (toWorld.isPresent()) {
                Matrix4dc m = toWorld.get();
                Vector3d p = m.transformPosition(new Vector3d(hit.local()[0], hit.local()[1], hit.local()[2]));
                world = new double[] {p.x, p.y, p.z};
                n = direction(m, hit.normal());
                u = direction(m, hit.tangentU());
                v = direction(m, hit.tangentV());
            } else {
                world = hit.world();
                n = hit.normal();
                u = hit.tangentU();
                v = hit.tangentV();
            }
            double[] at = {world[0] - eye.x, world[1] - eye.y, world[2] - eye.z};
            out.add(new HitDraw(hit.plan(), at, n, u, v, age, Math.sqrt(at[0] * at[0] + at[1] * at[1]
                    + at[2] * at[2])));
        }
        return out;
    }

    private static double[] direction(Matrix4dc m, double[] local) {
        Vector3d d = m.transformDirection(new Vector3d(local[0], local[1], local[2]));
        return normalise(d.x, d.y, d.z);
    }

    /** Where a thrown particle is at an age, camera-relative, with gravity (or lift) in world down. */
    private static double[] thrown(HitDraw hit, FlakImpactPlan.Particle p, double age, double fall) {
        double[] d = {hit.n()[0] * p.out() + hit.u()[0] * p.side() + hit.v()[0] * p.lift(),
            hit.n()[1] * p.out() + hit.u()[1] * p.side() + hit.v()[1] * p.lift(),
            hit.n()[2] * p.out() + hit.u()[2] * p.side() + hit.v()[2] * p.lift()};
        double t = Math.max(0.0, age);
        // Drag: fast at the plate, slowing as it flies.
        double travel = p.speed() * (1.0 - Math.exp(-t / 6.0)) * 6.0;
        return new double[] {hit.at()[0] + d[0] * travel, hit.at()[1] + d[1] * travel - fall * t * t,
            hit.at()[2] + d[2] * travel};
    }

    private static double[] onFace(HitDraw hit, double u, double v, double out) {
        return new double[] {hit.at()[0] + hit.u()[0] * u + hit.v()[0] * v + hit.n()[0] * out,
            hit.at()[1] + hit.u()[1] * u + hit.v()[1] * v + hit.n()[1] * out,
            hit.at()[2] + hit.u()[2] * u + hit.v()[2] * v + hit.n()[2] * out};
    }

    private static void hitSmoke(Quads q, HitDraw hit) {
        if (hit.distance() > HIT_DETAIL_METRES) {
            return;
        }
        int i = 0;
        for (FlakImpactPlan.Particle puff : hit.plan().smoke()) {
            double t = hit.age() - 1.0 - i * 0.6;
            i++;
            if (t < 0.0 || t >= puff.life()) {
                continue;
            }
            double p = t / puff.life();
            double[] at = thrown(hit, puff, t, -SMOKE_RISE / Math.max(1.0, t));
            double alpha = Math.min(1.0, t / 3.0) * Math.pow(1.0 - p, 1.4) * 0.55;
            q.billboard(at[0], at[1], at[2], puff.size() * (0.6 + 1.4 * p), i * 1.9 + p * 0.8, SMOKE + (i & 1),
                    FlakBurstPlan.mix(hit.plan().warmRgb(), puff.rgb(), Math.min(1.0, 0.6 + p)), alpha);
        }
    }

    private static void hitChips(Quads q, HitDraw hit) {
        if (hit.distance() > HIT_DETAIL_METRES) {
            return;
        }
        int i = 0;
        for (FlakImpactPlan.Particle chip : hit.plan().chips()) {
            i++;
            if (hit.age() >= chip.life()) {
                continue;
            }
            double[] centre = thrown(hit, chip, hit.age(), CHIP_GRAVITY);
            double angle = Math.toRadians(chip.spin() * hit.age() + i * 47.0);
            double[] u = mixAxes(hit.u(), hit.n(), angle, chip.size());
            double[] v = mixAxes(hit.v(), hit.u(), angle * 0.7 + 1.0, chip.size() * 0.6);
            double fade = Math.min(1.0, (chip.life() - hit.age()) / (0.3 * chip.life()));
            int rgb = FlakBurstPlan.mix(hit.plan().warmRgb(), chip.rgb(), Math.min(1.0, hit.age() / 5.0));
            q.colourQuad(centre, u, v, rgb, (float) fade);
        }
    }

    private static void hitGlow(Quads q, HitDraw hit, boolean flashReduced) {
        FlakImpactPlan.Plan plan = hit.plan();
        double flash = flashReduced ? 0.45 : 1.0;
        double age = hit.age();
        double[] at = hit.at();
        if (plan.surface() == FlakImpactPlan.Surface.SHIELD) {
            for (int i = 0; i < plan.flashes().size(); i++) {
                FlakImpactPlan.Flash f = plan.flashes().get(i);
                double alpha = FlakImpactPlan.flashAlpha(f, age) * flash;
                if (alpha <= 0.01) {
                    continue;
                }
                double[] p = onFace(hit, f.u(), f.v(), 0.06);
                q.billboard(p[0], p[1], p[2], f.size() * 2.2, i * 0.9, GLOW, plan.warmRgb(), alpha * 0.6);
                q.billboard(p[0], p[1], p[2], f.size(), i * 1.3 + age * 0.2, STAR, plan.hotRgb(), alpha);
            }
            for (FlakImpactPlan.Arc arc : plan.arcs()) {
                double alpha = FlakImpactPlan.arcAlpha(arc, age) * flash;
                if (alpha <= 0.01) {
                    continue;
                }
                double[][] path = FlakImpactPlan.arcPath(arc, plan.flashes().get(arc.from()),
                        plan.flashes().get(arc.to()), age);
                for (int k = 0; k + 1 < path.length; k++) {
                    double[] a = onFace(hit, path[k][0], path[k][1], path[k][2]);
                    double[] b = onFace(hit, path[k + 1][0], path[k + 1][1], path[k + 1][2]);
                    // Width grows a little with distance so an arc stays a line, not a hair, across a fight.
                    double w = Math.max(1.0, hit.distance() / 30.0);
                    q.ribbon(a[0], a[1], a[2], b[0], b[1], b[2], 0.4 * w, 0.4 * w, plan.warmRgb(), alpha * 0.55,
                            plan.warmRgb(), alpha * 0.55);
                    q.ribbon(a[0], a[1], a[2], b[0], b[1], b[2], 0.12 * w, 0.12 * w, plan.hotRgb(), alpha,
                            plan.hotRgb(), alpha);
                }
            }
            return;
        }
        // The hit's own flash: a hard white point off armour, a broader orange bloom out of torn plating.
        double core = age < 1.0 ? 1.0 : Math.max(0.0, 1.0 - (age - 1.0) / 4.0);
        if (core > 0.0) {
            double[] p = onFace(hit, 0, 0, 0.1);
            double size = plan.flashSize() * (1.0 + 0.6 * Math.min(1.0, age / 3.0));
            size = Math.max(size, hit.distance() * 0.004);
            q.billboard(p[0], p[1], p[2], size * 2.0, 0.0, GLOW, plan.warmRgb(), core * 0.7 * flash);
            q.billboard(p[0], p[1], p[2], size, age * 0.3, STAR, plan.hotRgb(), core * flash);
        }
        if (hit.distance() > HIT_DETAIL_METRES) {
            return;
        }
        for (FlakImpactPlan.Particle spark : plan.sparks()) {
            streak(q, hit, spark, age, SPARK_GRAVITY, 1.4, flash);
        }
        for (FlakImpactPlan.Particle ricochet : plan.ricochets()) {
            streak(q, hit, ricochet, age, SPARK_GRAVITY * 0.3, 3.0, flash);
        }
    }

    private static void streak(Quads q, HitDraw hit, FlakImpactPlan.Particle p, double age, double fall,
            double trail, double flash) {
        if (age >= p.life()) {
            return;
        }
        double life = age / p.life();
        double[] head = thrown(hit, p, age, fall);
        double[] tail = thrown(hit, p, Math.max(0.0, age - trail), fall);
        double alpha = (1.0 - life) * flash;
        int rgb = FlakBurstPlan.mix(p.rgb(), hit.plan().warmRgb(), Math.min(1.0, life * 1.4));
        q.ribbon(head[0], head[1], head[2], tail[0], tail[1], tail[2], p.size(), p.size() * 0.3, hit.plan().hotRgb(),
                alpha, rgb, 0.0);
    }

    // --- geometry --------------------------------------------------------------------------------------

    private static double[] normalise(double x, double y, double z) {
        double l = Math.sqrt(x * x + y * y + z * z);
        return l > 1e-9 ? new double[] {x / l, y / l, z / l} : new double[] {0, 1, 0};
    }

    private static double[] perpendicular(double[] n) {
        double[] other = Math.abs(n[1]) < 0.9 ? new double[] {0, 1, 0} : new double[] {1, 0, 0};
        double[] c = cross(n, other);
        return normalise(c[0], c[1], c[2]);
    }

    private static double[] cross(double[] a, double[] b) {
        return new double[] {a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
    }

    private static double[] around(double[] centre, double[] a, double[] b, double t, double r) {
        double ca = Math.cos(t) * r;
        double sb = Math.sin(t) * r;
        return new double[] {centre[0] + a[0] * ca + b[0] * sb, centre[1] + a[1] * ca + b[1] * sb,
            centre[2] + a[2] * ca + b[2] * sb};
    }

    private static double[] mixAxes(double[] a, double[] b, double angle, double scale) {
        double c = Math.cos(angle) * scale;
        double s = Math.sin(angle) * scale;
        return new double[] {a[0] * c + b[0] * s, a[1] * c + b[1] * s, a[2] * c + b[2] * s};
    }

    /** One batch's quads, camera-relative. */
    private static final class Quads {
        private final Matrix4f pose;
        private final Vector3f left;
        private final Vector3f up;
        private BufferBuilder buffer;
        private int count;
        /** Scales every textured vertex's alpha: the glow pass is held back against a bright sky. */
        private double gain = 1.0;

        Quads(Matrix4f pose, Vector3f left, Vector3f up) {
            this.pose = pose;
            this.left = left;
            this.up = up;
        }

        void begin(BufferBuilder builder, com.mojang.blaze3d.vertex.VertexFormat format) {
            buffer = builder;
            count = 0;
            buffer.begin(VertexFormat.Mode.QUADS, format);
        }

        void end(Tesselator tesselator) {
            if (count == 0) {
                // Nothing went in: close the builder without drawing.
                buffer.end().release();
                return;
            }
            tesselator.end();
        }

        private void tex(double x, double y, double z, float u, float v, int rgb, double alpha) {
            buffer.vertex(pose, (float) x, (float) y, (float) z).uv(u, v)
                    .color(((rgb >> 16) & 0xFF) / 255f, ((rgb >> 8) & 0xFF) / 255f, (rgb & 0xFF) / 255f,
                            (float) Math.max(0.0, Math.min(1.0, alpha * gain)))
                    .endVertex();
        }

        private void colour(double[] p, int rgb, float shade, float alpha) {
            buffer.vertex(pose, (float) p[0], (float) p[1], (float) p[2])
                    .color(((rgb >> 16) & 0xFF) / 255f * shade, ((rgb >> 8) & 0xFF) / 255f * shade,
                            (rgb & 0xFF) / 255f * shade, Math.max(0f, Math.min(1f, alpha)))
                    .endVertex();
        }

        private static float u0(int tile) {
            return (tile % 2) * 0.5f + 1f / 128f;
        }

        private static float v0(int tile) {
            return (tile / 2) * 0.5f + 1f / 128f;
        }

        private static float span() {
            return 0.5f - 2f / 128f;
        }

        void billboard(double x, double y, double z, double size, double rotation, int tile, int rgb, double alpha) {
            double h = size / 2.0;
            double c = Math.cos(rotation);
            double s = Math.sin(rotation);
            double rx = (left.x() * c + up.x() * s) * h;
            double ry = (left.y() * c + up.y() * s) * h;
            double rz = (left.z() * c + up.z() * s) * h;
            double sx = (-left.x() * s + up.x() * c) * h;
            double sy = (-left.y() * s + up.y() * c) * h;
            double sz = (-left.z() * s + up.z() * c) * h;
            float u0 = u0(tile);
            float v0 = v0(tile);
            float u1 = u0 + span();
            float v1 = v0 + span();
            tex(x - rx - sx, y - ry - sy, z - rz - sz, u0, v1, rgb, alpha);
            tex(x - rx + sx, y - ry + sy, z - rz + sz, u0, v0, rgb, alpha);
            tex(x + rx + sx, y + ry + sy, z + rz + sz, u1, v0, rgb, alpha);
            tex(x + rx - sx, y + ry - sy, z + rz - sz, u1, v1, rgb, alpha);
            count++;
        }

        /** A camera-facing strip from one point to another, soft across its width. */
        void ribbon(double x0, double y0, double z0, double x1, double y1, double z1, double w0, double w1,
                int rgb0, double a0, int rgb1, double a1) {
            double dx = x1 - x0;
            double dy = y1 - y0;
            double dz = z1 - z0;
            // Camera at the origin: the side is across both the strip and the line of sight.
            double mx = (x0 + x1) / 2;
            double my = (y0 + y1) / 2;
            double mz = (z0 + z1) / 2;
            double sx = dy * mz - dz * my;
            double sy = dz * mx - dx * mz;
            double sz = dx * my - dy * mx;
            double l = Math.sqrt(sx * sx + sy * sy + sz * sz);
            if (l < 1e-9) {
                return;
            }
            sx /= l;
            sy /= l;
            sz /= l;
            float u0 = u0(GLOW);
            float u1 = u0 + span();
            float v = v0(GLOW) + span() / 2f;
            tex(x0 - sx * w0 / 2, y0 - sy * w0 / 2, z0 - sz * w0 / 2, u0, v, rgb0, a0);
            tex(x0 + sx * w0 / 2, y0 + sy * w0 / 2, z0 + sz * w0 / 2, u1, v, rgb0, a0);
            tex(x1 + sx * w1 / 2, y1 + sy * w1 / 2, z1 + sz * w1 / 2, u1, v, rgb1, a1);
            tex(x1 - sx * w1 / 2, y1 - sy * w1 / 2, z1 - sz * w1 / 2, u0, v, rgb1, a1);
            count++;
        }

        /** A flat ring in the plane with a normal, soft across its width. */
        void annulus(double cx, double cy, double cz, double[] normal, double radius, double width, int segments,
                int rgb, double alpha) {
            double[] a = perpendicular(normal);
            double[] b = cross(normal, a);
            float u0 = u0(GLOW);
            float u1 = u0 + span();
            float v = v0(GLOW) + span() / 2f;
            double inner = Math.max(0.0, radius - width);
            double outer = radius + width;
            for (int i = 0; i < segments; i++) {
                double t0 = Math.PI * 2 * i / segments;
                double t1 = Math.PI * 2 * (i + 1) / segments;
                double[] c = {cx, cy, cz};
                double[] i0 = around(c, a, b, t0, inner);
                double[] o0 = around(c, a, b, t0, outer);
                double[] o1 = around(c, a, b, t1, outer);
                double[] i1 = around(c, a, b, t1, inner);
                tex(i0[0], i0[1], i0[2], u0, v, rgb, alpha);
                tex(o0[0], o0[1], o0[2], u1, v, rgb, alpha);
                tex(o1[0], o1[1], o1[2], u1, v, rgb, alpha);
                tex(i1[0], i1[1], i1[2], u0, v, rgb, alpha);
                count++;
            }
        }

        void colourTriangle(double[] a, double[] b, double[] c, int rgb, float shade, float alpha) {
            colour(a, rgb, shade, alpha);
            colour(b, rgb, shade, alpha);
            colour(c, rgb, shade, alpha);
            colour(c, rgb, shade, alpha);
            count++;
        }

        void colourQuad(double[] centre, double[] u, double[] v, int rgb, float alpha) {
            colour(new double[] {centre[0] - u[0] - v[0], centre[1] - u[1] - v[1], centre[2] - u[2] - v[2]}, rgb,
                    1f, alpha);
            colour(new double[] {centre[0] - u[0] + v[0], centre[1] - u[1] + v[1], centre[2] - u[2] + v[2]}, rgb,
                    0.8f, alpha);
            colour(new double[] {centre[0] + u[0] + v[0], centre[1] + u[1] + v[1], centre[2] + u[2] + v[2]}, rgb,
                    0.6f, alpha);
            colour(new double[] {centre[0] + u[0] - v[0], centre[1] + u[1] - v[1], centre[2] + u[2] - v[2]}, rgb,
                    0.8f, alpha);
            count++;
        }
    }
}
