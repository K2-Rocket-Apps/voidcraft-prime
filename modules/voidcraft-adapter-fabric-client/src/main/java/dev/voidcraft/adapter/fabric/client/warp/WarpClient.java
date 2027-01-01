package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.adapter.fabric.client.alert.ShipAlertHud;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.farhull.BreachHulls;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceHud;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityClient;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.adapter.fabric.client.scenario.ScenarioCaptionClient;
import dev.voidcraft.adapter.fabric.warp.WarpPackets;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.warp.WarpMotion;
import dev.voidcraft.client.warp.WarpPalette;
import dev.voidcraft.client.warp.WarpStripPlace;
import dev.voidcraft.client.warp.WarpVisuals;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import dev.voidcraft.client.warp.WarpFollow;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.joml.Matrix4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The warp drive on the client (Issue #43, ADR-0171 D9): the crew's {@code voidcraft:warp_state} records and nearby
 * observers' {@code voidcraft:warp_event}s, received strictly, kept in {@link WarpVisuals} and drawn from it. The HUD
 * strip says what the drive is doing in words; the sky pass draws the stretch and the tunnel ({@link #drawSky}); a
 * flash marks the bubble forming and collapsing; and an observer sees a departure or arrival where it happened
 * ({@link WarpEventEffects}). Everything follows a committed record; nothing here predicts.
 *
 * <p>{@code -Dvoidcraft.warp.visuals=off} turns every warp visual off, {@code -Dvoidcraft.warp.tunnel=off} the tunnel,
 * the stretch and the screen layer ({@link WarpHud}), leaving the strip, for a frame-time comparison. Reduced motion,
 * reduced flash and the colour-safe palette are the client's own accessibility settings. {@code WARP-CLIENT} log lines
 * record what was received, for live harnesses.
 */
public final class WarpClient {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/warp-client");
    private static final WarpFollow FOLLOW = new WarpFollow();
    private static final WarpVisuals VISUALS = new WarpVisuals(FOLLOW);
    private static final boolean VISUALS_ON = !"off".equalsIgnoreCase(System.getProperty("voidcraft.warp.visuals"));
    private static final boolean TUNNEL_ON = !"off".equalsIgnoreCase(System.getProperty("voidcraft.warp.tunnel"));
    /**
     * Which look the warp has: the bridge demo Movie's normal warp ({@link MovieWarp}, the default), or
     * {@code -Dvoidcraft.warp.look=classic} for the earlier corridor tunnel ({@link WarpTunnel}).
     */
    static final boolean MOVIE = !"classic".equalsIgnoreCase(System.getProperty("voidcraft.warp.look"));
    private static final boolean DIAGNOSTICS = Boolean.getBoolean("voidcraft.bridgeDiagnostics");
    private static final int CYAN = 0x7FE6FF;
    private static final int AMBER = 0xFFC24D;
    private static final int RED = 0xFF5A5A;

    private static long lastSecondarySkyLog;
    /** The last warp group logged, so an unchanged re-send is not logged again. Client thread. */
    private static Warp.Group lastGroup;

    private WarpClient() {
    }

    /** Registers the channels, the HUD strip and the outside effects. Called once at client start. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(WarpPackets.STATE, (client, handler, buffer, sender) -> {
            WarpPackets.CrewRecord told;
            try {
                told = WarpPackets.readState(buffer);
            } catch (RuntimeException malformed) {
                LOGGER.warn("Rejected a malformed warp progress record", malformed);
                return;
            }
            client.execute(() -> {
                if (client.getConnection() != handler) {
                    return;
                }
                if (told.released()) {
                    onRelease(told.ship());
                } else {
                    onRecord(client, told.ship(), told.progress(), System.nanoTime());
                }
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(WarpPackets.GROUP, (client, handler, buffer, sender) -> {
            Warp.Group group;
            try {
                group = WarpPackets.readGroup(buffer);
            } catch (RuntimeException malformed) {
                LOGGER.warn("Rejected a malformed warp group", malformed);
                return;
            }
            client.execute(() -> {
                if (client.getConnection() != handler) {
                    return;
                }
                if (!group.equals(lastGroup)) {
                    // Logged when it changed; the server re-sends an unchanged group now and then for late boarders.
                    LOGGER.info("WARP-CLIENT group ship={} mates={}", group.ship(), group.mates());
                    lastGroup = group;
                }
                FOLLOW.group(group, VISUALS);
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(WarpPackets.EVENT, (client, handler, buffer, sender) -> {
            Warp.Event event;
            try {
                event = WarpPackets.readEvent(buffer);
            } catch (RuntimeException malformed) {
                LOGGER.warn("Rejected a malformed warp event", malformed);
                return;
            }
            client.execute(() -> {
                if (client.getConnection() != handler) {
                    return;
                }
                LOGGER.info(String.format(Locale.ROOT, "WARP-CLIENT event=%s at=(%.1f, %.1f, %.1f) radius=%.1f",
                        event.kind(), event.x(), event.y(), event.z(), event.radius()));
                if (event.kind() == Warp.EventKind.TURBULENCE) {
                    // Her own crew's warning: it strikes 2.4 s from now. The alarm sounds once, where they stand.
                    VISUALS.warned(System.nanoTime(), event.seed());
                    WarpAudio.onShudder();
                } else {
                    if (event.kind() == Warp.EventKind.DEPART && VISUALS.current().state() == Warp.State.ENGAGING
                            && DEPARTURE.mayStepOff(FOLLOW.ship(), client.player != null
                                    && ClientShips.engine().shipCarrying(client.player).filter(id ->
                                            id == FOLLOW.ship()).isPresent())
                            && DEPARTURE.hull().near(event)) {
                        // Only those she leaves behind are told she has gone.
                        stepOff(client);
                    }
                    WarpEventEffects.add(event, System.nanoTime());
                    WarpAudio.onEvent(event);
                }
            });
        });
        // ADR-0186: the crew's warp scanner picture, for the Helm's scanner view (WarpScanView).
        ClientPlayNetworking.registerGlobalReceiver(WarpPackets.SCAN, (client, handler, buffer, sender) -> {
            dev.voidcraft.contract.warp.WarpScanProjection picture;
            try {
                picture = WarpPackets.readScan(buffer);
            } catch (RuntimeException malformed) {
                LOGGER.warn("Rejected a malformed warp scan picture", malformed);
                return;
            }
            client.execute(() -> {
                if (client.getConnection() != handler) {
                    return;
                }
                if (DIAGNOSTICS) {
                    LOGGER.info("WARP-CLIENT scan status={} grade={} fields={} wakes={} intercept={}",
                            picture.status(), picture.grade().orElse(null), picture.rows().size(),
                            picture.wakes().size(), picture.intercept().map(i -> i.refusal()).orElse(null));
                }
                WarpScanView.received(picture);
            });
        });
        // ADR-0193: what the crew's charting instruments have read ahead of her in warp (WarpSurveyView).
        ClientPlayNetworking.registerGlobalReceiver(WarpPackets.SURVEY, (client, handler, buffer, sender) -> {
            dev.voidcraft.contract.warp.WarpSurveyProjection picture;
            try {
                picture = WarpPackets.readSurvey(buffer);
            } catch (RuntimeException malformed) {
                LOGGER.warn("Rejected a malformed warp survey picture", malformed);
                return;
            }
            client.execute(() -> {
                if (client.getConnection() != handler) {
                    return;
                }
                if (DIAGNOSTICS) {
                    LOGGER.info("WARP-CLIENT survey toward={} underway={} instruments={} finds={}",
                            picture.survey().map(t -> t.toward().name()).orElse(null),
                            picture.survey().map(t -> t.underway()).orElse(null),
                            picture.survey().map(t -> t.instruments().size()).orElse(0), picture.finds().size());
                }
                WarpSurveyView.received(picture, System.nanoTime());
            });
        });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(WarpClient::disconnected));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(WarpClient::disconnected));
        // A player placed aboard a hull before her new transform reached this client forgets her drag state here, so
        // the jump does not carry them a second time when it comes (VsClientDragGuard). Whoever the transform reaches
        // first is kept from being dragged by it at the dragger itself (VsTeleportDragMixin, "VS-DRAG side=client").
        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            long heard = ServerHeard.last();
            if (heard != Long.MIN_VALUE && client.getConnection() != null) {
                // A spin-up is held while the server is heard from at all (the Cosco hang, 2026-12-29).
                VISUALS.heard(heard);
            }
            if (client.player != null) {
                ClientShips.engine().releaseFromTeleportedShip(client.player).ifPresent(ship -> LOGGER.info(
                        "WARP-CLIENT drag guard: forgot ship {} (placed away from her, or she teleported)", ship));
                if (DIAGNOSTICS && VISUALS.current().state() != Warp.State.IDLE
                        && client.player.tickCount % 20 == 0) {
                    ClientShips.engine().describeShips(client).forEach(line -> LOGGER.info("WARP-CLIENT {}", line));
                }
            }
        });
        HudRenderCallback.EVENT.register(WarpClient::renderHud);
        WorldRenderEvents.START.register(context -> {
            if (!RenderPass.secondary()) {
                WarpLight.begin();
            }
        });
        WorldRenderEvents.AFTER_SETUP.register(context -> {
            if (MOVIE && !RenderPass.secondary() && MovieOutside.cuts(WarpFrame.now())) {
                WarpLight.keepSky();
            }
        });
        WorldRenderEvents.AFTER_TRANSLUCENT.register(WarpEventEffects::render);
        dev.voidcraft.adapter.fabric.client.farhull.FarHullPass.look(MovieOutside.BEYOND);
        // Hulls near are made ready ahead of any warp and kept; one that charges here is brought up to date soon.
        WorldRenderEvents.AFTER_TRANSLUCENT.register(context -> {
            Minecraft client = Minecraft.getInstance();
            if (MOVIE && client.player != null && !RenderPass.secondary()) {
                java.util.Optional<Long> aboard = WarpHold.aboard(client.player);
                if (aboard.isPresent() && VISUALS.current().state().busy()) {
                    WarpHullModel.prepare(client.level, aboard.get());
                } else {
                    WarpHullModel.ahead(client.level, aboard.orElse(null), client.player.position());
                }
                WarpHullModel.drain();
            }
        });
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents.CHUNK_LOAD.register(
                (level, chunk) -> WarpHullModel.came(chunk.getPos().x, chunk.getPos().z));
        // After the sunlight, which is registered before it: the last thing done to the picture.
        WorldRenderEvents.LAST.register(WarpLight::finish);
        WarpLook.load();
        WarpFilm.register();
        WarpCamera.register();
        WarpWindows.register();
        // Until the engine holds the other ship of a break-in, she is drawn from her far hull.
        ClientShips.engine().warpClock(WarpFrame::now);
        WarpBreach.standIn(new WarpBreach.StandIn() {
            @Override
            public Optional<double[]> size(long id) {
                return BreachHulls.size(id);
            }

            @Override
            public boolean engineHas(long id) {
                return BreachHulls.engineHas(id);
            }

            @Override
            public boolean draw(net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext context, long id,
                    double[] centre, double[][] axes, double roll, double[] lamp, float[] light) {
                return BreachHulls.draw(context, id, centre, axes, roll, lamp, light);
            }
        });
        // The Movie's look: its shaders, and the render-only motion of hulls seen going and coming.
        WarpShaders.register();
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            leftBehind(client);
            MovieOutside.tick(client.level);
            MovieWarpAudio.silenceHidden(client.level);
        });
    }

    private static void onRecord(Minecraft client, long ship, Warp.Progress progress, long now) {
        Long aboard = client.player == null ? null : WarpHold.aboard(client.player).orElse(null);
        boolean overHer = ship == overShip && over >= 0;
        if (overHer && progress.request() == over && progress.state() != Warp.State.IDLE && aboard == null
                && !(steppedOff && progress.state() == Warp.State.TRANSIT)) {
            // Her crew list still has them, but this trip has gone on without them.
            return;
        }
        WarpFollow.Said said = FOLLOW.hear(ship, progress.state(), aboard);
        if (said == WarpFollow.Said.OTHER) {
            return;
        }
        boolean boarded = said == WarpFollow.Said.BOARDED;
        if (boarded) {
            // Another ship's trip: nothing of the last one is carried into it.
            if (VISUALS.underWay(now)) {
                endCrew();
            } else {
                WarpAudio.endCrew();
                VISUALS.end(now);
            }
        }
        if (steppedOff && overHer) {
            // Back aboard before she went, or taken along after all: she is theirs again, not one seen going.
            WarpEventEffects.clear();
        }
        steppedOff = steppedOff && !overHer;
        if (overHer) {
            over = -1;
        }
        Warp.Progress before = VISUALS.current();
        if (!VISUALS.accept(progress, now)) {
            return;
        }
        FOLLOW.accepted(VISUALS);
        if (before.state() != progress.state()) {
            LOGGER.info("WARP-CLIENT state={} request={} refusal={} drop={} charge={} progress={} eta={} ship={}",
                    progress.state(), progress.request(), progress.refusal(), progress.dropCause(),
                    progress.chargePermille(), progress.progressPermille(), progress.etaTicks(), ship);
        }
        WarpAudio.onRecord(before, progress, ship, boarded);
    }

    /** The server says a ship's warp is no longer this player's: they left her, or she is gone. */
    private static void onRelease(long ship) {
        if (FOLLOW.released(ship)) {
            LOGGER.info("WARP-CLIENT released from ship {} while {}", ship, VISUALS.current().state());
            endCrew();
        }
    }

    /**
     * Her crew's picture, strip and sound end, silently; ships seen going or coming outside, and their sound, go on
     * (one who stepped off her in her spin-up watches her go).
     */
    private static void endCrew() {
        WarpAudio.endCrew();
        VISUALS.end(System.nanoTime());
        WarpCamera.off();
        WarpHold.forget();
    }

    /**
     * How long a player under warp may be off every ship before the warp is over for them: the jump itself is shorter.
     */
    private static final int LEFT_TICKS = 40;
    /** Whether they left her in her spin-up, and now watch her go. */
    private static boolean steppedOff;
    private static net.minecraft.client.multiplayer.ClientLevel level;
    private static int left;
    /** The trip that has gone on without this player, by its request; -1 none. */
    private static long over = -1;
    private static long overShip = -1;
    private static final WarpDeparture DEPARTURE = new WarpDeparture(() -> ClientShips.engine().forgetWarpPlace());

    /**
     * Ends the warp at once, picture and sound, for a player it has gone on without: dead, in another dimension, or
     * fallen out of the bubble. The server tells only her crew how she fares, so nothing else would say so.
     */
    private static void leftBehind(Minecraft client) {
        long followed = FOLLOW.ship();
        if (FOLLOW.lapsed()) {
            // The one backstop on the client: the server says when a warp is no longer theirs, but a busy ship nothing
            // has been heard of for eight of the server's seconds is not believed any longer.
            LOGGER.info("WARP-CLIENT lease ran out: ship {} unheard of for {} server seconds while {}", followed,
                    WarpFollow.LEASE_SECONDS, VISUALS.current().state());
            endCrew();
        }
        boolean moved = level != client.level;
        level = client.level;
        if (moved && !VISUALS.underWay(System.nanoTime())) {
            // Another world: the ships seen warping in the last one, and the Warp camera, stay behind in it.
            forget();
            FOLLOW.forget();
        }
        if (client.player == null) {
            left = 0;
            return;
        }
        java.util.Optional<Long> aboard = WarpHold.aboard(client.player);
        remember(client);
        if (!VISUALS.underWay(System.nanoTime())) {
            // One who leaves a ship that is only charging is released by the server (WarpAudience).
            left = 0;
            return;
        }
        left = aboard.isPresent() ? 0 : left + 1;
        if (!moved && client.player.isAlive() && VISUALS.current().state() == Warp.State.ENGAGING
                && DEPARTURE.mayStepOff(FOLLOW.ship(), aboard.filter(id -> id == followed).isPresent())
                && WarpStepOff.now(left, WarpHold.pastBubble(client.player), DEPARTURE.hull().centre(),
                        WarpHold.ridden(client.level).map(WarpHull::centre),
                        new double[] {client.player.getX(), client.player.getY(), client.player.getZ()})) {
            stepOff(client);
            return;
        }
        if (moved || !client.player.isAlive() || left > LEFT_TICKS) {
            over = VISUALS.current().request();
            overShip = FOLLOW.ship();
            FOLLOW.forget();
            LOGGER.info("WARP-CLIENT over for this player: moved={} alive={} off={}", moved, client.player.isAlive(),
                    left);
            forget();
            left = 0;
        }
    }

    /**
     * Keeps where the ship they are aboard is while she spins up; her jump, which parts them, does not move it. Her
     * render transform survives spin-up for {@link WarpDeparture#KEPT_TICKS} ticks. A late sighting still draws her
     * from where she was when the jump began.
     */
    private static void remember(Minecraft client) {
        if (VISUALS.current().state() != Warp.State.ENGAGING) {
            DEPARTURE.idle();
            return;
        }
        DEPARTURE.engaging();
        long ship = WarpHold.riddenShip();
        if (!DEPARTURE.mayRemember(FOLLOW.ship(), ship)) {
            return;
        }
        ClientShips.engine().rememberWarpPlace(client.level, ship);
        WarpHold.ridden(client.level).ifPresent(hull -> DEPARTURE.see(ship, hull));
    }

    /**
     * A player who has left her in her spin-up: from now on she is a ship they see go, from the moment she has reached,
     * and none of her crew's picture is theirs. Her spin-up's sound plays on.
     */
    private static void stepOff(Minecraft client) {
        long now = System.nanoTime();
        // Ended first, and everything of the trip read from it: the visuals hold no trip after this (round 5).
        WarpVisuals.Ended trip = VISUALS.end(now);
        // Finding 5: "ticksOut=1" when they walked or flew off her where she lay (no dark gap); a DEPART or a wait of
        // WarpStepOff.WAIT_TICKS otherwise.
        LOGGER.info("WARP-CLIENT stepped off request={} clock={} ticksOut={} way={}", trip.request(), trip.clock(),
                left, trip.way().name().toLowerCase(java.util.Locale.ROOT));
        over = trip.request();
        overShip = FOLLOW.ship();
        FOLLOW.forget();
        steppedOff = true;
        left = 0;
        WarpCamera.off();
        WarpHold.forget();
        WarpHull place = DEPARTURE.hull();
        MovieOutside.steppedOff(place.event(Warp.EventKind.ENGAGE, trip.heading(), trip.way()), trip.clock(), now,
                DEPARTURE.ship(), place);
    }

    /** How much of the shake reaches a crew member her artificial gravity and inertial dampers hold. */
    private static final double DAMPED = 0.8;

    /**
     * The warp's motion on the camera, where vanilla tilts it for a hurt: aboard, the Movie's slow look-round, and a
     * jolt that rises as the bow is drawn, kicks at the snap and kicks again as the net catches her, less when her
     * dampers hold the player; outside, the rattle of a ship going or coming near. Reduced motion has none.
     *
     * @param pose the world view's pose
     * @param partialTick the frame's partial tick
     */
    public static void applyShake(com.mojang.blaze3d.vertex.PoseStack pose, float partialTick) {
        if (!VISUALS_ON || !MOVIE || AccessibilityHolder.get().motionReduced()) {
            return;
        }
        long now = WarpFrame.now();
        double t = now / 1e9;
        Minecraft client = Minecraft.getInstance();
        double yaw = 0;
        double pitch = 0;
        double roll = 0;
        if (WarpCamera.on()) {
            double q = WarpCamera.going(now);
            q = Double.isNaN(q) ? WarpCamera.coming(now) : q;
            double ra = Double.isNaN(q) ? 0.25 * VISUALS.shudder(now, false)
                    : WarpMotion.rattle(q, 3, 1) * WarpLook.shake();
            yaw = WarpMotion.jolt(t, 11) * 0.03 * ra;
            pitch = WarpMotion.jolt(t, 13) * 0.03 * ra;
            roll = WarpMotion.jolt(t * 0.8, 17) * 0.035 * ra;
        } else if (VISUALS.underWay(now)) {
            double held = client.player != null && CrewGravityClient.holds(client.player) ? DAMPED : 1;
            double sway = VISUALS.swayAmount(now) * WarpLook.sway();
            double sh = VISUALS.shake(now, false) * WarpLook.shake() * held;
            deck(pose, client.gameRenderer.getMainCamera(), t, sway * held);
            yaw = WarpMotion.wob(t * 0.6, 2) * 0.008 * sway + WarpMotion.jolt(t, 1) * 0.007 * sh;
            pitch = WarpMotion.wob(t * 0.5, 7) * 0.006 * sway + WarpMotion.jolt(t, 6) * 0.009 * sh;
            pose.translate(0, -WarpMotion.jolt(t, 9) * 0.02 * sh, 0);
        } else if (MovieOutside.busy(now)) {
            double ra = MovieOutside.rattle(now, client.gameRenderer.getMainCamera().getPosition())
                    * WarpLook.shake();
            yaw = WarpMotion.jolt(t, 11) * 0.03 * ra;
            pitch = WarpMotion.jolt(t, 13) * 0.03 * ra;
            roll = WarpMotion.jolt(t * 0.8, 17) * 0.035 * ra;
        }
        if (yaw != 0 || pitch != 0 || roll != 0) {
            pose.mulPose(com.mojang.math.Axis.ZP.rotation((float) roll));
            pose.mulPose(com.mojang.math.Axis.XP.rotation((float) pitch));
            pose.mulPose(com.mojang.math.Axis.YP.rotation((float) yaw));
        }
    }

    /**
     * The deck swaying under them: the room rolls slowly about her bow and shifts a little, whichever way they look, as
     * part of the roll and drift she is seen to have from outside.
     */
    private static void deck(com.mojang.blaze3d.vertex.PoseStack pose, net.minecraft.client.Camera camera, double t,
            double sway) {
        double[] bow = sway <= 0 ? null : aboardHeading().orElse(null);
        if (bow == null) {
            return;
        }
        double[] d = WarpMotion.deck(t);
        org.joml.Vector3f shift = seen(camera, -bow[1] * d[0] * sway, d[1] * sway, bow[0] * d[0] * sway);
        pose.translate(shift.x, shift.y, shift.z);
        org.joml.Vector3f about = seen(camera, bow[0], 0, bow[1]).normalize();
        pose.mulPose(new org.joml.Quaternionf().rotationAxis((float) (d[2] * sway), about));
    }

    /** A level direction as the camera has it: x to its right, y up, z toward it. */
    private static org.joml.Vector3f seen(net.minecraft.client.Camera camera, double x, double y, double z) {
        org.joml.Vector3f v = new org.joml.Vector3f((float) x, (float) y, (float) z);
        return new org.joml.Vector3f(-v.dot(camera.getLeftVector()), v.dot(camera.getUpVector()),
                -v.dot(camera.getLookVector()));
    }

    /**
     * @return the level direction of the bow of the ship the player stands aboard (her +z, the way her bridge faces),
     *     from her render transform; empty when not aboard or when she points nearly straight up or down
     */
    static java.util.Optional<double[]> aboardHeading() {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null) {
            return java.util.Optional.empty();
        }
        return WarpHold.aboard(client.player)
                .flatMap(id -> ClientShips.engine()
                        .renderShipToWorld(client.level, id))
                .flatMap(toWorld -> {
                    org.joml.Vector3d bow = toWorld.transformDirection(new org.joml.Vector3d(0, 0, 1));
                    double level = Math.hypot(bow.x, bow.z);
                    return level < 0.2 ? java.util.Optional.empty()
                            : java.util.Optional.of(new double[] {bow.x / level, bow.z / level});
                });
    }

    /** A new connection, or none. */
    private static void disconnected() {
        over = -1;
        overShip = -1;
        FOLLOW.forget();
        steppedOff = false;
        lastGroup = null;
        DEPARTURE.disconnected();
        MovieWarpAudio.forgetTrip();
        WarpScanView.forget();
        WarpSurveyView.forget();
        WarpHullModel.clear();
        forget();
    }

    private static void forget() {
        WarpAudio.reset();
        VISUALS.end(System.nanoTime());
        WarpEventEffects.clear();
        WarpCamera.off();
        WarpHold.forget();
    }

    /**
     * The server has sent its time of day, which it does once a second: the follow lease counts these, so that a
     * stalled or paused server ends nobody's warp ({@code ClientPacketListenerWarpLeaseMixin}). The client thread's.
     */
    public static void serverSecond() {
        FOLLOW.serverSecond();
    }

    /** A block changed on this client: the part it is in, of a hull made ready, is made again. */
    public static void blockChanged(net.minecraft.core.BlockPos at) {
        WarpHullModel.changed(at);
    }

    /** A section is drawn otherwise though no block in it changed: the part it is in, of a hull made ready, is too. */
    public static void sectionChanged(long section) {
        WarpHullModel.sectionChanged(section);
    }

    /** @return the visuals, read only by the sky pass and the harnesses */
    public static WarpVisuals visuals() {
        return VISUALS;
    }

    /**
     * @param now the clock
     * @return whether the player's own ship's warp moves the whole view: turning as she charges, or anywhere between
     *     the bow being drawn and the net letting her go
     */
    public static boolean moving(long now) {
        return VISUALS_ON && (VISUALS.current().state() == Warp.State.CHARGING || VISUALS.underWay(now));
    }

    /** Whether a viewscreen pass would draw warp space instead of the local stars. */
    public static boolean warpSky(long now) {
        return VISUALS_ON && TUNNEL_ON && (MOVIE ? VISUALS.warpSpace(now) : VISUALS.tunnel(now)) > 0;
    }

    /**
     * Called by the space sky pass before it draws anything: her crew's sky turns as transwarp twists her.
     *
     * @param poses the pass's poses
     */
    public static void turnSky(com.mojang.blaze3d.vertex.PoseStack poses) {
        if (VISUALS_ON && TUNNEL_ON && MOVIE) {
            TranswarpSky.turn(poses);
            RiptideSky.turn(poses);
        }
    }

    /** Where the warp sky's clock starts: near zero, as the shaders hold it in a float. */
    private static final long SKY_ZERO = System.nanoTime();

    /**
     * Called by the space sky pass: draws the spin-up stretch and the tunnel over the stars.
     *
     * @param pose the sky pass's pose
     * @param seconds the sky's clock
     * @return how much of the sky the tunnel now is, 0 to 1, so the pass can dim the stars behind it
     */
    public static double drawSky(Matrix4f pose, double seconds) {
        return drawSky(pose, seconds, Minecraft.getInstance().gameRenderer.getMainCamera().getPosition());
    }

    /**
     * Called by the space sky pass: draws the spin-up stretch and the tunnel over the stars.
     *
     * @param pose the sky pass's pose
     * @param seconds the sky's clock
     * @param camera where the pass draws from (the player's eye, or a viewscreen's hull camera)
     * @return how much of the sky the tunnel now is, 0 to 1, so the pass can dim the stars behind it
     */
    public static double drawSky(Matrix4f pose, double seconds, net.minecraft.world.phys.Vec3 camera) {
        if (!VISUALS_ON || !TUNNEL_ON) {
            return 0;
        }
        long now = WarpFrame.now();
        AccessibilityConfig access = AccessibilityHolder.get();
        if (MOVIE) {
            // The Movie looks out along her bow: aboard, the bow is drawn ahead of her and warp space streams back
            // past her, whichever way she lies on the lane; anyone else sees it along the lane.
            double[] travel = aboardHeading().or(VISUALS::heading).orElse(null);
            if (travel == null) {
                return 0;
            }
            // From outside her, warp space opens once she has gone and closes before she is back, and her bow and her
            // net are drawn round her in the world instead.
            boolean outside = WarpCamera.on() && !RenderPass.secondary();
            double space = outside ? WarpCamera.transit(now) ? 1 : 0 : VISUALS.warpSpace(now);
            if (TranswarpSky.on(now) && TranswarpSky.draw(pose, travel, space, camera, outside)
                    || RiptideSky.on(now) && RiptideSky.draw(pose, travel, space, camera, outside)) {
                return space;
            }
            boolean drew = MovieSky.draw(pose, travel, space, outside ? Double.NaN : VISUALS.snapClock(now),
                    // Its own clock, not the level's: the server puts the level's right once a second, and the streaks
                    // would jump with it.
                    outside ? Double.NaN : VISUALS.catchClock(now), (now - SKY_ZERO) / 1e9, camera,
                    access.motionReduced(),
                    access.motionReduced() ? 0 : WarpLook.sway());
            if (RenderPass.secondary() && VISUALS.warpSpace(now) > 0
                    && now - lastSecondarySkyLog > 5_000_000_000L) {
                // For live harnesses: whether the viewscreen's nested pass draws warp space too.
                lastSecondarySkyLog = now;
                LOGGER.info("WARP-CLIENT sky pass=secondary space={} gpu={}", String.format(Locale.ROOT, "%.2f",
                        VISUALS.warpSpace(now)), drew);
            }
            if (drew) {
                return space;
            }
            MovieWarp.Frame frame = new MovieWarp.Frame(travel[0], travel[1], VISUALS.warpSpace(now),
                    VISUALS.snapClock(now), VISUALS.catchClock(now), seconds,
                    Minecraft.getInstance().options.graphicsMode().get() != GraphicsStatus.FAST,
                    access.motionReduced());
            MovieWarp.draw(pose, frame);
            return frame.space();
        }
        double tunnel = VISUALS.tunnel(now);
        double stretch = VISUALS.stretch(now, access.motionReduced());
        double exit = VISUALS.exitShock(now);
        double[] heading = VISUALS.heading().orElse(null);
        if (heading == null || tunnel <= 0 && stretch <= 0 && exit <= 0) {
            return 0;
        }
        boolean fancy = Minecraft.getInstance().options.graphicsMode().get() != GraphicsStatus.FAST;
        double shudder = VISUALS.shudder(now, access.motionReduced());
        Matrix4f drawn = pose;
        if (shudder > 0 && !access.motionReduced()) {
            // Turbulence: the tunnel is jolted a little off its axis, hardest at first.
            double phase = now / 1e9 * 31.0;
            drawn = new Matrix4f(pose).rotateX((float) (Math.sin(phase) * 0.02 * shudder))
                    .rotateY((float) (Math.cos(phase * 1.3) * 0.02 * shudder));
        }
        int[][] palette = WarpPalette.of(VISUALS.emergency(), access.colorSafePalette(), shudder);
        WarpTunnel.draw(drawn, new WarpTunnel.Frame(heading[0], heading[1], tunnel, stretch, exit, VISUALS.flashRed(),
                VISUALS.emergency(), VISUALS.progress(now), seconds, fancy, access.motionReduced(), palette));
        return tunnel;
    }

    private static WarpStripPlace.Box stripDrawn = WarpStripPlace.Box.NOTHING;

    /** The bounds of all the drive information drawn in this frame, including sensors and failed checks. */
    public static WarpStripPlace.Box stripDrawn() {
        return stripDrawn;
    }

    private static void renderHud(GuiGraphics graphics, float partialTick) {
        stripDrawn = WarpStripPlace.Box.NOTHING;
        Minecraft minecraft = Minecraft.getInstance();
        if (!hudShown(minecraft)) {
            return;
        }
        long now = WarpFrame.now();
        int width = minecraft.getWindow().getGuiScaledWidth();
        int height = minecraft.getWindow().getGuiScaledHeight();
        WarpCamera.hint(graphics, minecraft, width, height);
        AccessibilityConfig access = AccessibilityHolder.get();
        double shudder = VISUALS.shudder(now, access.motionReduced());
        if (TUNNEL_ON) {
            // The screen layer: vignette, speed lines, the charge reticle, the flash and its shock ring, the red rim.
            boolean fancy = minecraft.options.graphicsMode().get() != GraphicsStatus.FAST;
            WarpHud.draw(graphics, width, height,
                    new WarpHud.Frame(MOVIE ? VISUALS.warpSpace(now) : VISUALS.tunnel(now),
                    MOVIE ? 0 : VISUALS.stretch(now, access.motionReduced()), MOVIE ? 0 : VISUALS.exitShock(now),
                    VISUALS.flash(now, access.flashReduced()), shudder, VISUALS.flashRed(), VISUALS.emergency(),
                    now / 1e9, fancy, access.motionReduced(), access.flashReduced(),
                    WarpPalette.of(VISUALS.emergency(), access.colorSafePalette(), shudder), MOVIE));
        }
        long told = System.nanoTime();
        int head = WarpCamera.on() ? 0 : WarpCaption.head(VISUALS.strip(now), VISUALS.sensors(now).isPresent(),
                (int) VISUALS.current().checks().stream().filter(check -> !check.passes()).count());
        var words = ScenarioCaptionClient.captions().current(told);
        words.ifPresent(w -> WarpCaption.draw(graphics, minecraft.font, w.caption().title(), w.caption().line(),
                w.caption().warning(), w.ageSeconds(), w.leftSeconds(), head, access.motionReduced()));
        WarpCaption.closing(WarpChaseClient.cues().alert(told), words.isPresent()).ifPresent(alert -> WarpCaption.draw(
                graphics, minecraft.font, Component.translatable(alert.translationKey(), alert.args()).getString(), "",
                true, WarpCaption.age(alert), WarpCaption.left(alert), head, access.motionReduced()));
        if (!VISUALS.strip(now)) {
            return;
        }
        strip(graphics, minecraft, width, now);
    }

    /** The warp panel shows the same record in full: the strip would only repeat it above the panel. */
    private static boolean hudShown(Minecraft minecraft) {
        return VISUALS_ON && !minecraft.options.hideGui && !(minecraft.screen instanceof WarpPanelScreen)
                && !(minecraft.screen instanceof WarpScannerScreen);
    }

    /** @return whether the warp strip is at the middle of the screen's top edge now */
    public static boolean stripShown() {
        return hudShown(Minecraft.getInstance()) && VISUALS.strip(WarpFrame.now());
    }

    private static void strip(GuiGraphics graphics, Minecraft minecraft, int screen, long now) {
        String headline = VISUALS.headline();
        String detail = VISUALS.detail();
        Warp.State state = VISUALS.current().state();
        int colour = state == Warp.State.DROPPING_OUT || state == Warp.State.QUARANTINED
                || VISUALS.current().refusal() != Warp.Refusal.NONE ? RED
                : state == Warp.State.COOLDOWN || state == Warp.State.CHARGING ? AMBER : CYAN;
        int line = minecraft.font.lineHeight;
        int textWidth = Math.max(minecraft.font.width(headline), minecraft.font.width(detail));
        java.util.Optional<String> sensors = VISUALS.sensors(now);
        List<Warp.Check> failing = new ArrayList<>();
        for (Warp.Check check : VISUALS.current().checks()) {
            if (!check.passes() && failing.size() < WarpCaption.MOST_CHECKS) {
                failing.add(check);
                textWidth = Math.max(textWidth, minecraft.font.width("✕ " + check.check().text()));
            }
        }
        int barWidth = Math.max(160, Math.max(textWidth, sensors.map(minecraft.font::width).orElse(0)));
        int width = barWidth + 16;
        int free = WarpStripPlace.left(screen, width, ScienceHud.right(), Math.min(screen, ShipAlertHud.left()));
        int x = free == WarpStripPlace.NO_ROOM ? Math.max(0, screen - width - WarpStripPlace.GAP) : free;
        int lower = Math.max(ShipAlertHud.bottom(), x < ScienceHud.right() ? ScienceHud.bottom() : 0);
        int y = free == WarpStripPlace.NO_ROOM ? lower + WarpStripPlace.GAP + 4 : 6;
        int left = x + 8;
        int centreX = left + barWidth / 2;
        int bottom = y + line * 2 + 12;
        graphics.fill(left - 8, y - 4, left + barWidth + 8, bottom, 0xB8000A18);
        graphics.renderOutline(left - 8, y - 4, barWidth + 16, bottom - y + 4, 0xFF000000 | colour);
        graphics.drawCenteredString(minecraft.font, headline, centreX, y, 0xFF000000 | colour);
        if (!detail.isEmpty()) {
            graphics.drawCenteredString(minecraft.font, detail, centreX, y + line + 2, 0xFFD8E8F0);
        }
        // Her sensors in transit: the speed and the distance going by, moving every frame.
        int row = bottom + 3;
        if (sensors.isPresent()) {
            int sensorY = y + line * 2 + 14;
            int sensorWidth = minecraft.font.width(sensors.get());
            graphics.fill(centreX - sensorWidth / 2 - 8, sensorY - 3, centreX + sensorWidth / 2 + 8,
                    sensorY + line + 2, 0xB8000A18);
            graphics.drawCenteredString(minecraft.font, sensors.get(), centreX, sensorY, 0xFF000000 | CYAN);
            row = sensorY + line + 4;
        }
        int barY = y + line * 2 + 6;
        graphics.fill(left, barY, left + barWidth, barY + 3, 0xFF203040);
        graphics.fill(left, barY, left + (int) (barWidth * VISUALS.bar()), barY + 3, 0xFF000000 | colour);
        for (Warp.Check check : failing) {
            graphics.drawCenteredString(minecraft.font, "✕ " + check.check().text(), centreX, row, 0xFFFF9A8A);
            row += line + 1;
        }
        stripDrawn = new WarpStripPlace.Box(x, y - 4, x + width, row == bottom + 3 ? bottom : row);
    }
}
