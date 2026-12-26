package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.voidcraft.adapter.fabric.client.alert.ShipAlertHud;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceHud;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.warp.WarpPackets;
import dev.voidcraft.client.warp.WarpClock;
import dev.voidcraft.client.warp.WarpConductor;
import dev.voidcraft.client.warp.WarpOutsideConductor;
import dev.voidcraft.client.warp.WarpRoomLight;
import dev.voidcraft.client.warp.WarpStripPlace;
import dev.voidcraft.client.warp.WarpViewKick;
import dev.voidcraft.client.warp.WarpVisuals;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import org.joml.Matrix4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The warp drive on the client (Issue #43, ADR-0171 D9): the crew's {@code voidcraft:warp_state} records and nearby
 * observers' {@code voidcraft:warp_event}s, received strictly, kept in {@link WarpVisuals} and drawn from it. The HUD
 * strip says what the drive is doing in words. What the crew see is Boreshot (Amendment 8): {@link WarpConductor}
 * turns the records into one frame, the sky pass draws the bore from it ({@link WarpSkyPass}), her rooms are lit by it
 * ({@link WarpRoomPass}, {@link #lightTexel}), and the view shakes and kicks with it ({@link #shakeView},
 * {@link #kickView}). An observer sees a departure or arrival where it happened ({@link WarpOutsideRenderer}).
 * Everything follows a committed record; nothing here predicts. The record that says its player has left the ship ends
 * all of it but the observer's part (ADR-0171 Amendment 7).
 *
 * <p>{@code -Dvoidcraft.warp.visuals=off} turns every warp visual off, {@code -Dvoidcraft.warp.tunnel=off} the bore and
 * everything it does to the rooms and the view, leaving the strip, for a frame-time comparison;
 * {@code -Dvoidcraft.warp.sky=plain} draws the version made for shader packs. Reduced motion, reduced flash and the
 * colour-safe palette are the client's own accessibility settings. {@code WARP-CLIENT} log lines
 * record what was received, for live harnesses.
 */
public final class WarpClient {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/warp-client");
    private static final WarpVisuals VISUALS = new WarpVisuals();
    private static final WarpClock CLOCK = new WarpClock();
    private static final WarpConductor CONDUCTOR = new WarpConductor();
    /** Where the strip was last drawn, with what is written under it. */
    private static WarpStripPlace.Box stripDrawn = WarpStripPlace.Box.NOTHING;
    /** What the light map is being written from: read once at its first texel, not 256 times. */
    private static WarpConductor.Frame lightFrame = new WarpConductor.Frame();
    private static final WarpConductor.Frame NOTHING = new WarpConductor.Frame();
    private static final boolean VISUALS_ON = !"off".equalsIgnoreCase(System.getProperty("voidcraft.warp.visuals"));
    private static final boolean TUNNEL_ON = !"off".equalsIgnoreCase(System.getProperty("voidcraft.warp.tunnel"));
    private static final boolean DIAGNOSTICS = Boolean.getBoolean("voidcraft.bridgeDiagnostics");
    /** How long ago a shot may have been, ticks, to be heard by someone who only now comes to see it. */
    private static final int SOUND_TICKS = 10;
    private static final int CYAN = 0x7FE6FF;
    private static final int AMBER = 0xFFC24D;
    private static final int RED = 0xFF5A5A;
    /** Whether this connection has been said to send records this build cannot read. */
    private static volatile boolean malformedTold;

    private WarpClient() {
    }

    /** Registers the channels, the HUD strip and the outside effects. Called once at client start. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(WarpPackets.STATE, (client, handler, buffer, sender) -> {
            Warp.CrewReport report;
            try {
                report = WarpPackets.readState(buffer);
            } catch (RuntimeException malformed) {
                rejected("progress record", malformed);
                return;
            }
            client.execute(() -> {
                if (client.getConnection() != handler) {
                    return;
                }
                onRecord(report);
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(WarpPackets.EVENT, (client, handler, buffer, sender) -> {
            Warp.Event event;
            try {
                event = WarpPackets.readEvent(buffer);
            } catch (RuntimeException malformed) {
                rejected("event", malformed);
                return;
            }
            client.execute(() -> {
                if (client.getConnection() != handler) {
                    return;
                }
                // A wait for a shot is told again every few ticks: it is logged and heard once.
                boolean news = event.kind() == Warp.EventKind.TURBULENCE || WarpOutsideRenderer.heard(event, now());
                if (news) {
                    LOGGER.info("WARP-CLIENT {}", WarpOutsideConductor.note(event, DIAGNOSTICS));
                }
                if (event.kind() == Warp.EventKind.TURBULENCE) {
                    // Her own crew's: the tunnel shudders and reddens, and the alarm sounds where they stand.
                    VISUALS.shudder(now());
                    WarpAudio.onShudder();
                } else if (news && event.kind().shot() && event.moment() < SOUND_TICKS) {
                    WarpAudio.onEvent(event);
                }
                if (news) {
                    // After its sound, which would not be heard from a hull that is hidden.
                    WarpOutsideRenderer.fired(event, now());
                }
            });
        });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(WarpClient::forget));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(WarpClient::forget));
        // Before the level drags its entities: a player placed aboard a hull that teleported (a warp jump, a drop-out)
        // is not dragged by the jump as well.
        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            // Client ticks go on behind the pause menu: this is how the clock sees a pause no frame was drawn in.
            WarpAudio.tick(now());
            if (client.player != null) {
                ClientShips.engine().releaseFromTeleportedShip(client.player).ifPresent(ship -> LOGGER.info(
                        "WARP-CLIENT drag guard: not dragged by ship {}'s teleport", ship));
                if (DIAGNOSTICS && VISUALS.current().state() != Warp.State.IDLE
                        && client.player.tickCount % 20 == 0) {
                    ClientShips.engine().describeShips(client).forEach(line -> LOGGER.info("WARP-CLIENT {}", line));
                }
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            WarpSkyPass.tick();
            WarpRoomPass.tick(frame(), VISUALS.report().ship());
        });
        WarpShaders.register();
        WorldRenderEvents.START.register(context -> WarpRoomPass.begin());
        WorldRenderEvents.BEFORE_ENTITIES.register(context -> {
            WarpRoomPass.render(context, frame());
            WarpRoomPass.end();
        });
        HudRenderCallback.EVENT.register(WarpClient::renderHud);
        WarpOutsideRenderer.register();
    }

    /**
     * A server of another build sends a layout this one refuses, four times a second to a warping crew: it is said once
     * a connection, not once a record.
     */
    private static void rejected(String what, RuntimeException malformed) {
        if (!malformedTold) {
            malformedTold = true;
            LOGGER.warn("Rejected a malformed warp {}. Is the server running another build of Voidcraft? More on this"
                    + " connection are not logged", what, malformed);
        }
    }

    private static void onRecord(Warp.CrewReport report) {
        long now = now();
        Warp.CrewReport before = VISUALS.report();
        Warp.CrewReport heard = VISUALS.heard(now);
        if (!VISUALS.accept(report, now)) {
            return;
        }
        Warp.Progress progress = report.progress();
        if (!report.aboard()) {
            LOGGER.info("WARP-CLIENT left ship={} was={} request={}", report.ship(), before.progress().state(),
                    before.progress().request());
        } else if (!before.aboard() || before.ship() != report.ship()
                || before.progress().state() != progress.state()) {
            LOGGER.info("WARP-CLIENT state={} request={} refusal={} drop={} charge={} progress={} eta={} ship={}",
                    progress.state(), progress.request(), progress.refusal(), progress.dropCause(),
                    progress.chargePermille(), progress.progressPermille(), progress.etaTicks(), report.ship());
        }
        WarpAudio.onRecord(before, heard, report, now);
    }

    private static void forget() {
        WarpAudio.reset();
        VISUALS.invalidate();
        WarpOutsideRenderer.forget();
        WarpSkyPass.release();
        WarpRoomPass.forget();
        malformedTold = false;
    }

    /**
     * The time to ask {@link #visuals()} for any amount at: not {@code System.nanoTime()}, which runs on through a
     * paused game. Client thread only.
     *
     * @return nanoseconds of the running game
     */
    public static long now() {
        return CLOCK.read(System.nanoTime(), Minecraft.getInstance().isPaused());
    }

    /** @return the visuals, read by the sky pass, the consoles and the harnesses, at {@link #now()} */
    public static WarpVisuals visuals() {
        return VISUALS;
    }

    /** @return what the crew see just now: one object, the same every time, not shown when the bore is off */
    public static WarpConductor.Frame frame() {
        return VISUALS_ON && TUNNEL_ON ? CONDUCTOR.frame(VISUALS, now(), AccessibilityHolder.get()) : NOTHING;
    }

    /**
     * Called last by the space sky pass: draws the bore over the stars.
     *
     * @param pose the sky pass's pose
     * @param projection the picture's projection
     */
    public static void drawSky(Matrix4f pose, Matrix4f projection) {
        WarpConductor.Frame frame = frame();
        if (!frame.shown) {
            return;
        }
        WarpSkyPass.draw(frame, VISUALS.report().ship(), pose, projection,
                Minecraft.getInstance().options.graphicsMode().get() != GraphicsStatus.FAST);
    }

    /** @return how much of the sky the bore has shut out, 0 to 1: the sun no longer lights her by so much */
    public static float skyShut() {
        return WarpRoomLight.shut(frame());
    }

    /**
     * One texel of the game's light map, sunk while the warp has hold of her rooms.
     *
     * @param block the lamp light it is for, 0 to 15
     * @param sky the sky light it is for, 0 to 15
     * @param colour the game's own answer
     * @return the colour to use; the very same number when there is no warp
     */
    public static int lightTexel(int block, int sky, int colour) {
        if (block == 0 && sky == 0) {
            lightFrame = frame();
        }
        return WarpRoomPass.MAP.texel(block, sky, colour, lightFrame);
    }

    /**
     * The game has made its light map.
     *
     * @param map its texture, whose pixels {@link #lightTexel} is asked for
     */
    public static void lightMap(DynamicTexture map) {
        WarpRoomPass.lightMap = texels -> {
            NativeImage pixels = map.getPixels();
            if (pixels != null) {
                for (int texel = 0; texel < texels.length; texel++) {
                    pixels.setPixelRGBA(texel % 16, texel / 16, texels[texel]);
                }
                map.upload();
            }
        };
    }

    /**
     * Shakes the view with the bore, where the game tilts it for a hit; never a viewscreen's.
     *
     * @param pose the view's pose
     */
    public static void shakeView(PoseStack pose) {
        WarpConductor.Frame frame = frame();
        if (!frame.shown || RenderPass.secondary()
                || frame.shake[0] == 0 && frame.shake[1] == 0 && frame.shake[2] == 0) {
            return;
        }
        pose.mulPose(Axis.ZP.rotation(-frame.shake[2]));
        pose.mulPose(Axis.XP.rotation(-frame.shake[1]));
        pose.mulPose(Axis.YP.rotation(frame.shake[0]));
    }

    /**
     * Widens or narrows the view with the bore, inside the player's own FOV Effects setting.
     *
     * @param degrees the field of view decided so far
     * @return the field of view to draw with
     */
    public static double kickView(double degrees) {
        WarpConductor.Frame frame = frame();
        return frame.shown && !RenderPass.secondary() ? WarpViewKick.apply(degrees, frame.viewKick,
                Minecraft.getInstance().options.fovEffectScale().get()) : degrees;
    }

    /** @return where the warp strip was last drawn, with what is written under it */
    public static WarpStripPlace.Box stripDrawn() {
        return stripDrawn;
    }

    private static void renderHud(GuiGraphics graphics, float partialTick) {
        stripDrawn = WarpStripPlace.Box.NOTHING;
        Minecraft minecraft = Minecraft.getInstance();
        // The warp panel shows the same record in full: the strip would only repeat it above the panel.
        if (!VISUALS_ON || minecraft.options.hideGui || minecraft.screen instanceof WarpPanelScreen) {
            return;
        }
        if (VISUALS.strip(now())) {
            strip(graphics, minecraft, minecraft.getWindow().getGuiScaledWidth(), 6);
        }
    }

    private static void strip(GuiGraphics graphics, Minecraft minecraft, int screen, int top) {
        String headline = VISUALS.headline();
        String detail = VISUALS.detail();
        Warp.State state = VISUALS.current().state();
        int colour = state == Warp.State.DROPPING_OUT || state == Warp.State.QUARANTINED
                || VISUALS.current().refusal() != Warp.Refusal.NONE ? RED
                : state == Warp.State.COOLDOWN || state == Warp.State.CHARGING ? AMBER : CYAN;
        int line = minecraft.font.lineHeight;
        int textWidth = Math.max(minecraft.font.width(headline), minecraft.font.width(detail));
        int barWidth = Math.max(textWidth, 160);
        int width = barWidth + 16;
        int free = WarpStripPlace.left(screen, width, ScienceHud.right(), Math.min(screen, ShipAlertHud.left()));
        // No room between the contact picture and the alerts: under the alerts, at their side of the screen.
        int left = (free == WarpStripPlace.NO_ROOM ? Math.max(0, screen - width - WarpStripPlace.GAP) : free) + 8;
        int y = free == WarpStripPlace.NO_ROOM ? ShipAlertHud.bottom() + WarpStripPlace.GAP + 4 : top;
        int centreX = left + barWidth / 2;
        int bottom = y + line * 2 + 12;
        graphics.fill(left - 8, y - 4, left + barWidth + 8, bottom, 0xB8000A18);
        graphics.renderOutline(left - 8, y - 4, barWidth + 16, bottom - y + 4, 0xFF000000 | colour);
        graphics.drawCenteredString(minecraft.font, headline, centreX, y, 0xFF000000 | colour);
        if (!detail.isEmpty()) {
            graphics.drawCenteredString(minecraft.font, detail, centreX, y + line + 2, 0xFFD8E8F0);
        }
        int barY = y + line * 2 + 6;
        graphics.fill(left, barY, left + barWidth, barY + 3, 0xFF203040);
        graphics.fill(left, barY, left + (int) (barWidth * VISUALS.bar()), barY + 3, 0xFF000000 | colour);
        List<Warp.Check> failing = new ArrayList<>();
        for (Warp.Check check : VISUALS.current().checks()) {
            if (!check.passes()) {
                failing.add(check);
            }
        }
        int row = bottom + 3;
        for (Warp.Check check : failing.subList(0, Math.min(4, failing.size()))) {
            graphics.drawCenteredString(minecraft.font, "✕ " + check.check().text(), centreX, row, 0xFFFF9A8A);
            row += line + 1;
        }
        stripDrawn = new WarpStripPlace.Box(left - 8, y - 4, left + barWidth + 8, failing.isEmpty() ? bottom : row);
    }
}
