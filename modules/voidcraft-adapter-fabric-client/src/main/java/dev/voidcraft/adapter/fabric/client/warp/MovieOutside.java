package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.vs.client.defense.VsShipHide;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.adapter.vs.client.warp.VsWarpRenderMotion;
import dev.voidcraft.client.warp.WarpMotion;
import dev.voidcraft.client.warp.WarpSightings;
import dev.voidcraft.client.warp.WarpVisuals;
import dev.voidcraft.model.warp.Warp;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * The bridge demo Movie's normal warp in the world (Issue #43): what everyone sees of a ship going or coming, and her
 * own bubble round her crew. Drawn after the translucent pass, depth-tested against the world, with the warp's shaders
 * ({@link WarpGpu}) and bloomed by its glow pass; the CPU look of {@link MovieWarp} when the shaders are not loaded.
 *
 * <p><b>From outside</b> (anyone not aboard, from the server's {@code voidcraft:warp_event}s, {@link WarpSightings}):
 * her amber bubble sweeps on over her from the bow, the strings gather round her bow and tighten, her engines brighten,
 * she crouches back and shakes; at the snap she stretches fifty-fold and is gone bow first, the strings whipping and
 * flung off in a wake, a long trail of light down her lane and a flash far off where she went. Coming in, she arrives
 * stretched down her lane, the net ahead of her bow catches her and throws her on and back, and her bubble fades as it
 * swells. Her hull itself moves, through a render-only offset of her Valkyrien Skies render transform
 * ({@link VsWarpRenderMotion}, {@link WarpMotion}); her physics never.
 *
 * <p><b>Her crew</b> see the bubble from inside: its wall round their hull, faint, its inside glowing. Warp space and
 * the bow are in the sky ({@link WarpClient#drawSky}).
 */
final class MovieOutside {

    static final float[] AMBER = {1f, 0.55f, 0.18f};
    static final float[] HOT = {1f, 0.5f, 0.14f};
    static final float[] RED = {1f, 0.28f, 0.2f};
    private static final float[] BOW_BLUE = {0.5f, 0.78f, 1f};
    private static final float[] BOW_AMBER = {1f, 0.55f, 0.2f};
    private static final float[] CATCH_BLUE = {0.55f, 0.8f, 1f};
    private static final float[] CATCH_AMBER = {1f, 0.62f, 0.3f};
    private static final float[] WAKE = {1f, 0.8f, 0.55f};
    private static final float[] TRAIL = {1f, 0.78f, 0.5f};
    private static final float[] WHITE_BLUE = {0.8f, 0.9f, 1f};
    private static final float[] ENGINE = {1f, 0.62f, 0.3f};

    private static final WarpSightings SIGHTINGS = new WarpSightings();

    /** What this client keeps of one sighting's hull. */
    private static final class Seen {
        Long ship;
        WarpHull rest;
        /** How far from her place she was drawn when the player stepped off her: {right, up, along}, metres. */
        double[] back;
        boolean moving;
    }

    /** What the stream lights the room with. */
    private static final float[] STREAM_ROOM = {0.9f, 0.5f, 0.2f};

    private MovieOutside() {
    }

    static void accept(Warp.Event event, long now) {
        keep(SIGHTINGS.accept(event, now), now);
    }

    /** Her own crew's player has left her part way through her spin-up: they see the rest of it, and her going. */
    static void steppedOff(Warp.Event event, double clock, long now, long ship, WarpHull hull) {
        WarpSightings.Sighting s = SIGHTINGS.steppedOff(event, clock, now);
        Seen seen = new Seen();
        seen.ship = ship;
        seen.rest = hull;
        s.memo = seen;
        keep(s, now);
    }

    /**
     * Where she and her warp are drawn from: her own place, and for one who has just stepped off her, back by as much
     * as she was drawn away from it by then, so that she goes from where they were standing.
     */
    private static WarpHull from(Seen seen) {
        return seen.rest == null || seen.back == null ? seen.rest
                : seen.rest.moved(-seen.back[0], -seen.back[1], -seen.back[2]);
    }

    private static double[] less(double[] drawn, double[] back) {
        if (back != null) {
            for (int a = 0; a < 3; a++) {
                drawn[a] -= back[a];
            }
        }
        return drawn;
    }

    private static void keep(WarpSightings.Sighting s, long now) {
        if (s == null) {
            return;
        }
        if (!(s.memo instanceof Seen)) {
            s.memo = new Seen();
        }
        // A spin-up seen: find her now, while she is where it began.
        Minecraft client = Minecraft.getInstance();
        find(client.level, s, (Seen) s.memo, now);
    }

    static void clear() {
        SIGHTINGS.clear();
        WarpWindows.clear();
        WarpMates.clear();
        VsWarpRenderMotion.clear(Minecraft.getInstance().level);
    }

    /** Once a client tick: ships whose motion has ended get their own render transform back. */
    static void tick(Level level) {
        VsWarpRenderMotion.tidy(level);
        WarpHullModel.tick(level);
    }

    static boolean busy(long now) {
        return !SIGHTINGS.live(now).isEmpty();
    }

    // ---------------------------------------------------------------------------------------------------------------

    static void render(WorldRenderContext context, long now, Optional<double[]> crew) {
        Minecraft client = Minecraft.getInstance();
        Level level = client.level;
        Vec3 camera = context.camera().getPosition();
        Matrix4f pose = context.matrixStack().last().pose();
        boolean calm = AccessibilityHolder.get().motionReduced();
        boolean dim = AccessibilityHolder.get().flashReduced();
        double t = now / 1e9;
        boolean gpu = WarpShaders.wall != null && WarpShaders.net != null && WarpShaders.line != null
                && WarpShaders.dot != null;
        WarpMates.look(now);
        if (!gpu) {
            cpu(context, now, crew);
            return;
        }
        for (WarpSightings.Sighting s : SIGHTINGS.live(now)) {
            Seen seen = (Seen) s.memo;
            if (gone(s)) {
                // She has gone, and so have we: she is in the lane with us now.
                continue;
            }
            find(level, s, seen, now);
            if (hidden(seen)) {
                continue;
            }
            WarpPainter painter = WarpPainter.of(s.event().way());
            if (painter != null) {
                double q = s.arriving() ? s.arrivalClock(now) : s.departureClock(now);
                if (!Double.isInfinite(q)) {
                    WarpHull rest = from(seen);
                    painter.picture(context, camera, seen.ship, TranswarpOutside.measure(s.event(), rest,
                            s.arriving()), rest, q, !s.arriving(), now, calm, dim);
                }
            } else if (seen.rest != null) {
                hullLight(context, camera, seen.ship, from(seen), s.arriving(), s.arriving() ? s.arrivalClock(now)
                        : s.departureClock(now), t, calm, dim);
            }
        }
        // Her own ship, watched from outside with the Warp camera, is drawn as any other is.
        WarpHull own = dev.voidcraft.adapter.fabric.client.render.RenderPass.secondary() ? null
                : WarpCamera.watched().orElse(null);
        Long mine = own == null ? null : WarpHold.aboard(client.player).orElse(null);
        WarpPainter lane = WarpPainter.own(now);
        WarpLight.apart(() -> WarpMates.each(now, (id, h) -> {
            if (lane == null) {
                underWayLight(context, camera, id, h, now, WarpMates.clock(now), calm);
            } else {
                lane.underWayPicture(context, camera, id, h, now, WarpClient.visuals().secondsToDropOut(now), calm);
            }
        }));
        WarpLight.apart(() -> WarpMates.each(now, (id, h, k) -> {
            if (lane == null) {
                hullLight(context, camera, id, h, false, k, t, calm, dim);
            } else {
                lane.picture(context, camera, id, h, h, k, true, now, calm, dim);
            }
        }));
        double going = WarpCamera.going(now);
        double coming = WarpCamera.coming(now);
        WarpPainter ours = own == null ? null : WarpPainter.own(now);
        if (ours != null) {
            if (!Double.isNaN(going) || !Double.isNaN(coming)) {
                boolean in = !Double.isNaN(going);
                ours.picture(context, camera, mine, own, own, in ? going : coming, in, now, calm, dim);
            } else if (WarpCamera.transit(now)) {
                ours.underWayPicture(context, camera, mine, own, now, WarpClient.visuals().secondsToDropOut(now),
                        calm);
            }
        } else if (own != null) {
            if (!Double.isNaN(going)) {
                hullLight(context, camera, mine, own, false, going, t, calm, dim);
            } else if (!Double.isNaN(coming)) {
                hullLight(context, camera, mine, own, true, coming, t, calm, dim);
            } else if (WarpCamera.transit(now)) {
                underWayLight(context, camera, mine, own, now, t, calm);
            }
        } else {
            if (crew.isPresent() || WarpPainter.own(now) != null) {
                crewLight(context, client, camera, now, t, calm, dim);
            }
        }
        // What transwarp and Riptide go through hides what is behind it, so it goes on the picture itself, and first.
        WarpGpu.Lights lights = new WarpGpu.Lights();
        others(pose, lights, camera, ours, mine, own, going, coming, now, calm, dim);
        boolean layered = WarpGpu.beginLayer();
        try {
            for (WarpSightings.Sighting s : SIGHTINGS.live(now)) {
                Seen seen = (Seen) s.memo;
                if (WarpPainter.of(s.event().way()) != null || gone(s)) {
                    continue;
                }
                WarpHull h = seen.rest != null ? from(seen) : WarpHull.ofEvent(s.event());
                if (s.arriving()) {
                    arrival(pose, lights, camera, h, s.emergency(), s.arrivalClock(now), t, calm);
                } else {
                    departure(pose, lights, camera, h, s.departureClock(now), t, calm, dim);
                }
            }
            WarpMates.each(now, (id, h) -> {
                if (lane == null) {
                    underWay(pose, lights, camera, h, now, WarpMates.clock(now), calm);
                } else {
                    lane.underWayLights(pose, lights, camera, id, h, now, calm);
                }
            });
            if (lane == null) {
                WarpMates.each(now, (id, h, k) -> departure(pose, lights, camera, h, k, t, calm, dim));
            }
            if (own == null && WarpPainter.own(now) != null) {
                crewSparks(lights, client, camera, now);
            }
            if (ours != null) {
                if (WarpCamera.transit(now)) {
                    ours.underWayLights(pose, lights, camera, mine, own, now, calm);
                }
            } else if (own == null) {
                crew.ifPresent(b -> crewBubble(pose, client, camera, b, t, now));
                if (WarpPainter.own(now) == null) {
                    crewSparks(lights, client, camera, now);
                }
            } else if (!Double.isNaN(going)) {
                departure(pose, lights, camera, own, going, t, calm, dim);
            } else if (!Double.isNaN(coming)) {
                arrival(pose, lights, camera, own, WarpClient.visuals().flashRed(), coming, t, calm);
            } else if (WarpCamera.transit(now)) {
                underWay(pose, lights, camera, own, now, t, calm);
            }
            lights.draw(pose);
        } finally {
            if (layered) {
                WarpGpu.endLayer(WarpClient.visuals().flash(now, dim)
                        + (WarpCamera.on() && !WarpCamera.transit(now) ? 0 : WarpStorm.glare(now)));
            }
            restore();
        }
    }

    /** Every transwarp and Riptide in sight, the player's own from the Warp camera with them. */
    private static void others(Matrix4f pose, WarpGpu.Lights lights, Vec3 camera, WarpPainter ours, Long mine,
            WarpHull own, double going, double coming, long now, boolean calm, boolean dim) {
        for (WarpSightings.Sighting s : SIGHTINGS.live(now)) {
            double q = s.arriving() ? s.arrivalClock(now) : s.departureClock(now);
            WarpPainter painter = WarpPainter.of(s.event().way());
            if (painter == null || Double.isInfinite(q) || gone(s)) {
                continue;
            }
            Seen seen = (Seen) s.memo;
            WarpHull rest = from(seen);
            painter.draw(pose, lights, camera, seen.ship, TranswarpOutside.measure(s.event(), rest, s.arriving()),
                    rest, q, !s.arriving(), now, calm, dim);
        }
        if (ours != null) {
            WarpMates.each(now, (id, h, k) -> ours.draw(pose, lights, camera, id, h, h, k, true, now, calm, dim));
        }
        if (ours != null && (!Double.isNaN(going) || !Double.isNaN(coming))) {
            boolean in = !Double.isNaN(going);
            ours.draw(pose, lights, camera, mine, own, own, in ? going : coming, in, now, calm, dim);
        }
    }

    /**
     * @return whether a ship in sight may be part way through a hole, or the water, now, and the sky behind her has to
     *     be kept
     */
    static boolean cuts(long now) {
        for (WarpSightings.Sighting s : SIGHTINGS.live(now)) {
            WarpPainter painter = WarpPainter.of(s.event().way());
            if (painter != null && !gone(s)
                    && painter.cuts(s.arriving() ? s.arrivalClock(now) : s.departureClock(now), !s.arriving())) {
                return true;
            }
        }
        WarpPainter ours = WarpCamera.on() ? WarpPainter.own(now) : null;
        return ours != null && (ours.cuts(WarpCamera.going(now), true) || ours.cuts(WarpCamera.coming(now), false)
                || WarpMates.cuts(ours, now));
    }

    /**
     * Finds her hull, and sets her moving. A departure's hull is the one where her spin-up began; an arrival's is the
     * one that has come to rest where the event says, which may take a moment to reach this client.
     */
    private static void find(Level level, WarpSightings.Sighting s, Seen seen, long now) {
        if (level == null) {
            return;
        }
        Warp.Event e = s.event();
        if (seen.ship == null) {
            double k = s.departureClock(now);
            if (!s.arriving() && k > WarpMotion.GONE_AFTER) {
                return;
            }
            Optional<Long> found = VsClientShipTransforms.shipAt(level, e.x(), e.y(), e.z());
            Minecraft client = Minecraft.getInstance();
            Optional<Long> mine = client.player == null ? Optional.empty()
                    : WarpHold.aboard(client.player);
            if (found.isEmpty() || found.equals(mine)) {
                return;
            }
            seen.ship = found.get();
            if (s.arriving()) {
                s.hullSeen(now);
            }
        }
        long id = seen.ship;
        // Where she really is, without her render motion: until the snap, and all through an arrival.
        boolean rested = s.arriving() || s.departureClock(now) < 0 || seen.rest == null;
        if (rested) {
            WarpHull.of(level, id, true).ifPresent(h -> {
                if (seen.rest == null || distance(seen.rest.centre(), h.centre()) < VsWarpRenderMotion.JUMP_METRES) {
                    seen.rest = h;
                }
            });
        }
        if (!seen.moving && seen.rest != null) {
            boolean calm = AccessibilityHolder.get().motionReduced();
            WarpHull at = seen.rest;
            WarpPainter painter = WarpPainter.of(s.event().way());
            if (painter != null) {
                boolean in = !s.arriving();
                WarpHull by = TranswarpOutside.measure(s.event(), at, !in);
                if (s.leftBehind()) {
                    // Where the picture had got to when they stepped off her: she goes from where they were standing.
                    seen.back = painter.drawn(by, s.departureClock(now), true, now, calm);
                }
                double[] behind = seen.back;
                seen.moving = VsWarpRenderMotion.start(level, id, new VsWarpRenderMotion.Motion() {
                    @Override
                    public double[] at(long nanos) {
                        double q = in ? s.departureClock(nanos) : s.arrivalClock(nanos);
                        return q > (in ? s.after() : painter.arrivalSeconds()) ? null
                                : in ? less(painter.drawn(by, q, true, nanos, calm), behind)
                                        : painter.drawn(by, q, false, nanos, calm);
                    }

                    @Override
                    public boolean holdsThroughJump() {
                        return in;
                    }
                });
                return;
            }
            if (s.leftBehind()) {
                double k = s.departureClock(now);
                seen.back = drawn(at, WarpMotion.departure(k, now / 1e9, calm), now / 1e9, WarpMotion.departureSway(k),
                        calm);
            }
            double[] back = seen.back;
            VsWarpRenderMotion.Motion motion = s.arriving() ? new VsWarpRenderMotion.Motion() {
                @Override
                public double[] at(long nanos) {
                    double q = s.arrivalClock(nanos);
                    return q > WarpMotion.ARRIVAL_SECONDS ? null
                            : drawn(at, WarpMotion.arrival(q, calm), nanos / 1e9, WarpMotion.arrivalSway(q), calm);
                }

                @Override
                public boolean holdsThroughJump() {
                    return false;
                }
            } : new VsWarpRenderMotion.Motion() {
                @Override
                public double[] at(long nanos) {
                    double k = s.departureClock(nanos);
                    return k > WarpSightings.DEPARTURE_AFTER ? null
                            : less(drawn(at, WarpMotion.departure(k, nanos / 1e9, calm), nanos / 1e9,
                                    WarpMotion.departureSway(k), calm), back);
                }

                @Override
                public boolean holdsThroughJump() {
                    return true;
                }
            };
            seen.moving = VsWarpRenderMotion.start(level, id, motion);
        }
    }

    /** Whether a ship seen going is in the lane with the player's own, and drawn there, or has cloaked since. */
    private static boolean gone(WarpSightings.Sighting s) {
        Seen seen = (Seen) s.memo;
        return hidden(seen) || !s.arriving() && WarpMates.has(seen.ship);
    }

    /** Whether she is kept out of this client's frame (ADR-0148): her warp would show where she is. */
    private static boolean hidden(Seen seen) {
        return seen.ship != null && VsShipHide.hides(seen.ship);
    }

    /** @return how a ship going by the ordinary warp is drawn, {@code k} seconds from her snap */
    static double[] going(WarpHull h, double k, long now, boolean calm) {
        return drawn(h, WarpMotion.departure(k, now / 1e9, calm), now / 1e9, WarpMotion.departureSway(k), calm);
    }

    /**
     * Where she is drawn: the Movie's pose, and her sway on top of it.
     *
     * @return {right, up, along} in metres, her stretch, 1 to draw her or 0 to hide her, her roll in radians
     */
    private static double[] drawn(WarpHull h, WarpMotion.Pose p, double t, double sway, boolean calm) {
        return drawn(h, p, t, sway, false, calm);
    }

    /** As above, and as she sways under way when {@code transit}. */
    static double[] drawn(WarpHull h, WarpMotion.Pose p, double t, double sway, boolean transit, boolean calm) {
        double la = h.length();
        double[] s = WarpMotion.sway(t, transit);
        double k = calm ? 0 : sway * WarpLook.sway();
        return new double[] {(p.right() + s[0] * k) * la, (p.up() + s[1] * k) * la, (p.along() + s[2] * k) * la,
            p.stretch(), p.visible() ? 1 : 0, s[3] * k + (transit ? WarpStorm.frame(System.nanoTime()).roll() : 0)};
    }

    private static double distance(double[] a, double[] b) {
        double dx = a[0] - b[0];
        double dy = a[1] - b[1];
        double dz = a[2] - b[2];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** The warp's light on her hull and the pull of the picture, before any of the warp's own light is added. */
    private static void hullLight(WorldRenderContext context, Vec3 camera, Long ship, WarpHull h, boolean in, double q,
            double t, boolean calm, boolean dim) {
        if (Double.isInfinite(q) || in && q < -1.3) {
            return;
        }
        double la = h.length();
        // Where the picture is drawn to, and where the flash that lights her is: ahead of her bow.
        double ahead = in ? la * 0.6 : la * 8;
        if (!calm) {
            WarpLight.pull(context, h.at(camera, 0, 0, ahead), in ? la * 1.6 : la * 2, WarpLook.pull(), q);
        }
        WarpLight.corners(in ? 1 - WarpMotion.ease(2, WarpMotion.ARRIVAL_SECONDS, q)
                : WarpMotion.ease(-3, -1.5, q) * (1 - WarpMotion.ease(1, WarpSightings.DEPARTURE_AFTER, q)));
        WarpMotion.Pose p = in ? WarpMotion.arrival(q, calm) : WarpMotion.departure(q, t, calm);
        if (!p.visible()) {
            return;
        }
        double sway = in ? WarpMotion.arrivalSway(q) : WarpMotion.departureSway(q);
        double[] o = drawn(h, p, t, sway, calm);
        double flash = q > 0 ? 4 * Math.exp(-3 * q) : 0;
        float f = (float) (flash > 0.12 * 4 ? flash * (dim ? 0.25 : 1) : 0);
        double amount = in ? 1 - WarpMotion.ease(2, WarpMotion.ARRIVAL_SECONDS, q) : WarpMotion.ease(-3, -1.8, q);
        WarpLight.hull(context, ship, h, h.at(camera, o[0], o[1], o[2]), p.stretch(), t, new WarpLight.HullLight(amount,
                WarpLight.KEY_SPACE, WarpLight.SIDE_SPACE, WarpLight.RIM,
                new double[] {0, la * 0.5, ahead - o[2] + la * 0.2}, new float[] {f, f * 0.8f, f * 0.55f}));
        WarpWindows.draw(context, Minecraft.getInstance().level, ship, amount);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Going

    private static void departure(Matrix4f pose, WarpGpu.Lights lights, Vec3 camera, WarpHull h, double k, double t,
            boolean calm, boolean dim) {
        if (Double.isInfinite(k)) {
            return;
        }
        double la = h.length();
        WarpMotion.Pose p = WarpMotion.departure(k, t, calm);
        double[] o = drawn(h, p, t, WarpMotion.departureSway(k), calm);
        double[] centre = h.at(camera, o[0], o[1], o[2]);
        // Her bubble, moving and stretching with her until she is gone.
        if (p.bubble() > 0 && (k < 0 || p.visible())) {
            WarpGpu.wall(pose, centre, h.bubbleAxes(1, p.stretch()), t, p.bubble() * 0.85, 0, p.reveal(), AMBER);
        }
        double[] p0 = h.at(camera, 0, 0, 0);
        // The bow: drawn round her through the spin-up, snapping and whipping after.
        if (k > -2.8 && k < WarpSightings.DEPARTURE_AFTER) {
            WarpGpu.strings(pose, p0, h.right(), h.up(), h.bow(), h.bowScale(), k, WarpGpu.BOW, WarpMotion.tension(k),
                    0, 0.72 * (k > 0 ? 0.75 : 1), 1, BOW_BLUE, BOW_AMBER);
        }
        // The wake: strings flung off ahead where she went.
        if (k > 0 && k < 1.2) {
            WarpGpu.strings(pose, h.at(camera, 0, 0, la * 0.3), h.right(), h.up(), h.bow(), la, k, WarpGpu.WAKE, 0, 0,
                    1, 1, WAKE, WAKE);
        }
        if (p.visible()) {
            engines(lights, h, camera, o, p.engines(), WarpMotion.ease(-3, -2, k));
        }
        // Her engines brightening at her stern as she gathers.
        if (k > -1.4 && k < 0) {
            double[] stern = h.at(camera, o[0], o[1], o[2] - h.size()[2] * 0.5);
            lights.dot(stern, la * 1.2 * WarpMotion.ease(-1.4, 0, k) * 0.5, ENGINE, 0.9 * (p.engines() - 0.4));
        }
        // After the snap: her trail down the lane, and a flash far off where she went.
        if (k > 0) {
            double e = Math.exp(-k * 4);
            double[] far = h.at(camera, 0, 0, la * 70);
            lights.strip(h.at(camera, 0, 0, la * Math.min(60, k * 160)), far, la * 0.22, TRAIL, e * 0.7, e * 0.9);
            lights.strip(p0, h.at(camera, 0, 0, la * 30), la * 0.06, WHITE_BLUE, e * 0.5, e * 0.7);
            double flash = Math.exp(-k * 2.6) * WarpMotion.ease(0.05, 0.3, k) * (dim ? 0.25 : 1);
            lights.dot(far, la * 11 * flash, WHITE_BLUE, 1.2 * flash);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Coming

    private static void arrival(Matrix4f pose, WarpGpu.Lights lights, Vec3 camera, WarpHull h, boolean emergency,
            double q, double t, boolean calm) {
        if (q < -0.6) {
            return;
        }
        double la = h.length();
        WarpMotion.Pose p = WarpMotion.arrival(q, calm);
        float[] wallColour = emergency ? RED : AMBER;
        double[] o = drawn(h, p, t, WarpMotion.arrivalSway(q), calm);
        double[] pos = h.at(camera, o[0], o[1], o[2]);
        if (p.visible() && p.bubble() > 0.002) {
            WarpGpu.wall(pose, pos, h.bubbleAxes(p.swell(), p.stretch()), t, p.bubble() * 0.85, 0, 1,
                    wallColour);
        }
        if (p.visible()) {
            engines(lights, h, camera, o, p.engines(), 1 - WarpMotion.ease(2, WarpMotion.ARRIVAL_SECONDS, q));
        }
        // The net ahead of her bow that catches her.
        if (q > -0.6 && q < WarpMotion.ARRIVAL_SECONDS) {
            WarpGpu.strings(pose, h.at(camera, 0, 0, h.size()[2] * 0.5), h.right(), h.up(), h.bow(), la, q,
                    WarpGpu.NET, 0, WarpMotion.netZ(q), 1, 1, emergency ? RED : CATCH_BLUE,
                    emergency ? HOT : CATCH_AMBER);
        }
        // The trail she came down.
        if (q < 0 && p.visible()) {
            lights.strip(h.at(camera, 0, 0, -la * 70), pos, la * 0.2, TRAIL, 0, 0.9);
        } else if (q >= 0) {
            double e = Math.exp(-q * 4);
            lights.strip(h.at(camera, 0, 0, -la * 60), h.at(camera, o[0], o[1], o[2] - la * 0.5), la * 0.16,
                    TRAIL, 0, e * 0.8);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Under way, from the Warp camera

    private static void underWay(Matrix4f pose, WarpGpu.Lights lights, Vec3 camera, WarpHull h, long now, double t,
            boolean calm) {
        WarpMotion.Pose p = WarpMates.pose(now);
        double[] o = drawn(h, p, t, 1, true, calm);
        double bad = WarpClient.visuals().shudder(now, calm);
        float[] colour = new float[3];
        for (int a = 0; a < 3; a++) {
            colour[a] = (float) (AMBER[a] + (RED[a] - AMBER[a]) * bad);
        }
        double flicker = 1 - bad * 0.35 * (0.5 + 0.5 * WarpMotion.jolt(t, 9));
        double[] centre = h.at(camera, o[0], o[1], o[2]);
        double[][] axes = h.bubbleAxes(1, p.stretch());
        if (!WarpStorm.wall(pose, centre, axes, t, 0.85, 0, AMBER, now)) {
            WarpGpu.wall(pose, centre, axes, t, 0.85 * flicker, 0, 1, colour);
        }
        WarpStorm.sparks(lights, h, camera, o, false, WarpStorm.ion(), now);
        engines(lights, h, camera, o, p.engines(), 1);
    }

    private static void underWayLight(WorldRenderContext context, Vec3 camera, Long ship, WarpHull h, long now,
            double t, boolean calm) {
        WarpMotion.Pose p = WarpMates.pose(now);
        double[] o = drawn(h, p, t, 1, true, calm);
        WarpLight.corners(1);
        WarpLight.hull(context, ship, h, h.at(camera, o[0], o[1], o[2]), p.stretch(), t,
                WarpStorm.lit(new WarpLight.HullLight(1, WarpLight.KEY_WARP, WarpLight.SIDE_WARP, WarpLight.RIM,
                        new double[] {0, h.length() * 0.5, h.length() * 12}, new float[] {0, 0, 0}), h,
                        WarpStorm.ion(), now));
        WarpWindows.draw(context, Minecraft.getInstance().level, ship, 1);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Her crew

    private static void crewBubble(Matrix4f pose, Minecraft client, Vec3 camera, double[] b, double t,
            long now) {
        if (client.player == null) {
            return;
        }
        Optional<WarpHull> hull = WarpHold.aboard(client.player)
                .flatMap(id -> WarpHull.of(client.level, id, false));
        if (hull.isEmpty()) {
            return;
        }
        WarpHull h = hull.get();
        if (dev.voidcraft.adapter.fabric.client.render.RenderPass.secondary()) {
            // A hull camera is out at her bow; the Movie's bridge looks out through her whole bubble.
            double[] middle = MovieSky.off(h, new double[] {0, 0, 0.45}, h.length());
            MovieSky.closer(() -> WarpGpu.wall(pose, middle, h.bubbleAxes(b[2], 1), t, b[0] * 0.45, 0.35 * b[0], b[1],
                    AMBER));
            return;
        }
        if (b[1] >= 1 && WarpStorm.wall(pose, h.at(camera, 0, 0, 0), h.bubbleAxes(b[2], 1), t, b[0] * 0.45,
                0.35 * b[0], AMBER, now)) {
            return;
        }
        WarpGpu.wall(pose, h.at(camera, 0, 0, 0), h.bubbleAxes(b[2], 1), t, b[0] * 0.45, 0.35 * b[0], b[1], AMBER);
    }

    /** What the blows of turbulence strike off her bubble, seen by her crew through her windows. */
    private static void crewSparks(WarpGpu.Lights lights, Minecraft client, Vec3 camera, long now) {
        if (client.player == null || !WarpStorm.on(now)
                || dev.voidcraft.adapter.fabric.client.render.RenderPass.secondary()) {
            return;
        }
        float[] colour = TranswarpSky.on(now) ? WarpStorm.shard() : RiptideSky.on(now) ? WarpStorm.spray()
                : WarpStorm.ion();
        WarpHold.aboard(client.player).flatMap(id -> WarpHull.of(client.level, id, false)).ifPresent(
                h -> WarpStorm.sparks(lights, h, camera, new double[3], true, colour, now));
    }

    /**
     * The warp's light for those aboard: the windows' light on the room about them, or on her hull when they stand out
     * on it, the flash of the snap and the catch, and the pull of what is outside.
     */
    private static void crewLight(WorldRenderContext context, Minecraft client, Vec3 camera, long now, double t,
            boolean calm, boolean dim) {
        if (client.player == null || dev.voidcraft.adapter.fabric.client.render.RenderPass.secondary()) {
            return;
        }
        Optional<Long> id = WarpHold.aboard(client.player);
        Optional<WarpHull> hull = id.flatMap(i -> WarpHull.of(client.level, i, false));
        if (hull.isEmpty()) {
            return;
        }
        WarpHull h = hull.get();
        double la = h.length();
        WarpVisuals visuals = WarpClient.visuals();
        double snap = visuals.snapClock(now);
        double caught = visuals.catchClock(now);
        double amount = visuals.swayAmount(now);
        boolean space = visuals.warpSpace(now) > 0;
        WarpLight.aboard(h);
        WarpLight.corners(amount);
        if (TranswarpSky.on(now) && TranswarpSky.ready()) {
            transwarpLight(context, h, camera, WarpHull.roofed(client.level, id.get(), camera), now, t, calm, dim);
            return;
        }
        boolean water = RiptideSky.on(now) && RiptideSky.ready();
        double join = 0;
        double streamed = 0;
        if (water) {
            dev.voidcraft.client.warp.RiptideMotion.Stream s = RiptideSky.stream(now);
            join = s.join() * 0.6;
            streamed = s.stream() * 0.55;
            double q = caught >= 0 ? caught : snap;
            if (!calm && q > 0) {
                WarpLight.ripple(context, MovieSky.off(h, new double[] {0, 0, WarpLight.RIPPLE_AHEAD}, la), la,
                        0.7 * WarpLook.pull(), q);
            }
        }
        if (!water && !calm && !Double.isNaN(snap)) {
            WarpLight.pull(context, h.at(camera, 0, 0, la * 12), la * 2, 0.7 * WarpLook.pull(), snap);
        }
        if (!water && !calm && !Double.isNaN(caught)) {
            WarpLight.pull(context, h.at(camera, 0, 0, la * 0.6), la * 1.6, 0.7 * WarpLook.pull(), caught);
        }
        double flash = ((snap > 0 && snap < 1 ? 1.6 * Math.exp(-snap * 4) : 0)
                + (caught >= 0 ? 1.4 * Math.exp(-caught * 3) : 0)) * (dim ? 0.2 : 1);
        float f = (float) flash;
        boolean red = visuals.flashRed();
        float[] flashColour = red ? new float[] {f, 0.3f * f, 0.2f * f} : new float[] {
            Math.max(0.8f * f, (float) join), Math.max(0.9f * f, 0.62f * (float) join),
            Math.max(f, 0.3f * (float) join)};
        double[] centre = h.at(camera, 0, 0, 0);
        if (WarpHull.roofed(client.level, id.get(), camera)) {
            float bad = (float) visuals.shudder(now, false);
            float[] sky = space ? new float[] {0.18f + 0.7f * bad, 0.38f * (1 - 0.7f * bad), 0.8f * (1 - 0.8f * bad)}
                    : new float[] {0.09f, 0.10f, 0.13f};
            for (int a = 0; a < 3 && space; a++) {
                // The stream's amber falls in on them instead of warp space's blue.
                sky[a] += (STREAM_ROOM[a] - sky[a]) * (float) streamed;
            }
            // Her lamps go down as the bow is drawn, so that the snap lights the room, and stay down under way.
            float down = Double.isNaN(snap) ? 1 : (float) (1 - 0.5 * WarpMotion.ease(-2.8, -0.4, snap));
            float[] tint = space ? new float[] {0.40f, 0.48f, 0.66f} : new float[] {down, down, down};
            // The light comes in from ahead of where they stand, a little above their eyes.
            double[] window = local(h, centre, 7, 1);
            WarpLight.room(context, h, centre, window, amount, tint, sky, flashColour);
        } else {
            WarpLight.hull(context, null, h, centre, 1, t, new WarpLight.HullLight(amount,
                    space ? WarpLight.KEY_WARP : WarpLight.KEY_SPACE, space ? WarpLight.SIDE_WARP
                    : WarpLight.SIDE_SPACE,
                    WarpLight.RIM, new double[] {0, la * 0.5, la * (caught >= 0 ? 0.8 : 12)},
                    new float[] {2.5f * flashColour[0], 2.5f * flashColour[1], 2.5f * flashColour[2]}));
        }
    }

    /**
     * Transwarp's light for those aboard: the hole's magenta growing on the room as she nears it, the flash of the jump
     * and of the way out, the glow of the tunnel's walls, and the picture outside breaking into tiles.
     */
    private static void transwarpLight(WorldRenderContext context, WarpHull h, Vec3 camera, boolean roofed, long now,
            double t, boolean calm, boolean dim) {
        WarpVisuals visuals = WarpClient.visuals();
        double k = visuals.snapClock(now);
        double q = visuals.catchClock(now);
        double left = visuals.secondsToDropOut(now);
        double la = h.length();
        boolean tunnel = visuals.warpSpace(now) > 0;
        dev.voidcraft.client.warp.TranswarpMotion.Blow blow = dev.voidcraft.client.warp.TranswarpMotion.blow(k,
                tunnel ? Double.NaN : q, true);
        if (blow != null && !calm) {
            WarpLight.tiles(context, MovieSky.off(h, new double[] {0, 0, blow.along()}, la), blow.size() * la,
                    0.7 * blow.thrown() * WarpLook.pull(), blow.clock());
        }
        float light = (float) dev.voidcraft.client.warp.TranswarpMotion.room(
                tunnel && k >= 0 ? k : tunnel ? Double.NaN : k,
                tunnel ? Double.NaN : q, tunnel ? left : Double.NaN, dim);
        float bad = (float) visuals.shudder(now, false);
        float[] colour = {light, 0.4f * light * (1 - 0.5f * bad), 0.9f * light * (1 - 0.7f * bad)};
        double[] centre = h.at(camera, 0, 0, 0);
        double amount = visuals.swayAmount(now);
        if (roofed) {
            float down = Double.isNaN(k) ? 1 : (float) (1 - 0.5 * WarpMotion.ease(-3.2, -1, k));
            WarpLight.room(context, h, centre, local(h, centre, 7, 1), amount,
                    tunnel ? new float[] {0.54f, 0.40f, 0.58f} : new float[] {down, down, down},
                    tunnel ? new float[] {0.55f + 0.3f * bad, 0.16f, 0.55f * (1 - 0.7f * bad)}
                            : new float[] {0.09f, 0.10f, 0.13f}, colour);
        } else {
            WarpLight.hull(context, null, h, centre, 1, t, new WarpLight.HullLight(amount,
                    tunnel ? TranswarpOutside.KEY_TUNNEL : WarpLight.KEY_SPACE,
                    tunnel ? TranswarpOutside.SIDE_TUNNEL : WarpLight.SIDE_SPACE, TranswarpOutside.RIM,
                    new double[] {0, la * 0.5, la * 3},
                    new float[] {2.5f * colour[0], 2.5f * colour[1], 2.5f * colour[2]}));
        }
    }

    /** A point ahead of and above the camera, metres right, up and ahead of her middle. */
    private static double[] local(WarpHull h, double[] centre, double ahead, double above) {
        double[] out = new double[3];
        double[][] axes = {h.right(), h.up(), h.bow()};
        for (int a = 0; a < 3; a++) {
            out[a] = -(centre[0] * axes[a][0] + centre[1] * axes[a][1] + centre[2] * axes[a][2]);
        }
        out[1] += above;
        out[2] += ahead;
        return out;
    }

    /**
     * @param now the clock
     * @param camera where they watch from
     * @return how hard the ships going and coming near them shake the view, 0 to 1.6
     */
    static double rattle(long now, Vec3 camera) {
        double most = 0;
        for (WarpSightings.Sighting s : SIGHTINGS.live(now)) {
            double q = s.arriving() ? s.arrivalClock(now) : s.departureClock(now);
            if (Double.isInfinite(q) || q < -1.4) {
                continue;
            }
            WarpPainter painter = WarpPainter.of(s.event().way());
            if (painter != null) {
                most = Math.max(most, painter.rattle(TranswarpOutside.measure(s.event(), ((Seen) s.memo).rest,
                        s.arriving()), camera, q, !s.arriving()));
                continue;
            }
            WarpHull h = ((Seen) s.memo).rest != null ? ((Seen) s.memo).rest : WarpHull.ofEvent(s.event());
            double la = h.length();
            double[] at = h.at(camera, 0, 0, s.arriving() ? la * 0.6 : la * 8);
            most = Math.max(most, WarpMotion.rattle(q, Math.sqrt(at[0] * at[0] + at[1] * at[1] + at[2] * at[2]),
                    s.arriving() ? la * 1.6 : la * 2));
        }
        return most;
    }

    /** Her two engines at her stern, burning brighter as she gathers: the Movie's. */
    private static void engines(WarpGpu.Lights lights, WarpHull h, Vec3 camera, double[] o, double glow,
            double amount) {
        engines(lights, h, camera, o, glow, amount, HOT);
    }

    /** As above, in another colour. */
    static void engines(WarpGpu.Lights lights, WarpHull h, Vec3 camera, double[] o, double glow, double amount,
            float[] colour) {
        double sx = h.size()[0];
        double size = Math.max(0.6 * sx, 0.36 * h.size()[2]) * (0.8 + 0.25 * glow) * 0.5;
        double back = h.size()[2] * 0.5 * o[3];
        for (int side = -1; side <= 1; side += 2) {
            lights.dot(h.at(camera, o[0] + side * 0.33 * sx, o[1], o[2] - back), size, colour,
                    (0.75 + 0.25 * glow) * amount);
        }
    }

    private static void restore() {
        RenderSystem.enableCull();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableBlend();
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Without the shaders: the CPU look

    private static void cpu(WorldRenderContext context, long now, Optional<double[]> crew) {
        Minecraft client = Minecraft.getInstance();
        Vec3 camera = context.camera().getPosition();
        Matrix4f pose = context.matrixStack().last().pose();
        boolean calm = AccessibilityHolder.get().motionReduced();
        double t = now / 1e9;
        Tesselator tesselator = Tesselator.getInstance();
        BufferBuilder buffer = tesselator.getBuilder();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        try {
            for (WarpSightings.Sighting s : SIGHTINGS.live(now)) {
                Seen seen = (Seen) s.memo;
                find(client.level, s, seen, now);
                if (gone(s)) {
                    continue;
                }
                WarpHull h = seen.rest != null ? from(seen) : WarpHull.ofEvent(s.event());
                double la = h.length();
                Warp.Event e = s.event();
                if (s.arriving()) {
                    double q = s.arrivalClock(now);
                    if (q < -WarpMotion.ARRIVAL_LEAD) {
                        continue;
                    }
                    WarpMotion.Pose p = WarpMotion.arrival(q, calm);
                    double[] c = h.at(camera, 0, 0, 0);
                    MovieWarp.arrival(buffer, pose, c[0], c[1], c[2], e.radius(), h.bow()[0], h.bow()[2],
                            Math.max(0, q), calm);
                    MovieWarp.bubble(buffer, pose, h.at(camera, 0, 0, p.along() * la),
                            h.bubbleAxes(p.swell(), p.stretch()), p.bubble(), 1, t, false);
                } else {
                    double k = s.departureClock(now);
                    if (Double.isInfinite(k)) {
                        continue;
                    }
                    WarpMotion.Pose p = WarpMotion.departure(k, t, calm);
                    double[] c = h.at(camera, 0, 0, 0);
                    if (k < 0) {
                        MovieWarp.spinUp(buffer, pose, c, e.radius(), h.bow()[0], h.bow()[2], k, calm);
                    } else {
                        MovieWarp.departure(buffer, pose, c[0], c[1], c[2], e.radius(), h.bow()[0], h.bow()[2], k,
                                calm);
                    }
                    if (p.bubble() > 0 && (k < 0 || p.visible())) {
                        MovieWarp.bubble(buffer, pose, h.at(camera, p.right() * la, p.up() * la, p.along() * la),
                                h.bubbleAxes(1, p.stretch()), p.bubble(), p.reveal(), t, false);
                    }
                }
            }
            crew.ifPresent(b -> {
                if (client.player == null) {
                    return;
                }
                WarpHold.aboard(client.player).flatMap(id -> WarpHull.of(client.level, id, false))
                        .ifPresent(h -> MovieWarp.bubble(buffer, pose, h.at(camera, 0, 0, 0), h.bubbleAxes(b[2], 1),
                                b[0], b[1], t, true));
            });
        } finally {
            tesselator.end();
            restore();
        }
    }
}
