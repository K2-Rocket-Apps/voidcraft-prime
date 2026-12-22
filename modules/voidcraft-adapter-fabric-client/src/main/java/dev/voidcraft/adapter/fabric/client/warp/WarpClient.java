package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.warp.WarpPackets;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.warp.WarpClock;
import dev.voidcraft.client.warp.WarpPalette;
import dev.voidcraft.client.warp.WarpVisuals;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import dev.voidcraft.adapter.vs.client.drag.VsClientDragGuard;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import org.joml.Matrix4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The warp drive on the client (Issue #43, ADR-0171 D9): the crew's {@code voidcraft:warp_state} records and nearby
 * observers' {@code voidcraft:warp_event}s, received strictly, kept in {@link WarpVisuals} and drawn from it. The HUD
 * strip says what the drive is doing in words; the sky pass draws the stretch and the tunnel ({@link #drawSky}); a
 * flash marks the bubble forming and collapsing; and an observer sees a departure or arrival where it happened
 * ({@link WarpEventEffects}). Everything follows a committed record; nothing here predicts. The record that says its
 * player has left the ship ends all of it but the observer's part (ADR-0171 Amendment 7).
 *
 * <p>{@code -Dvoidcraft.warp.visuals=off} turns every warp visual off, {@code -Dvoidcraft.warp.tunnel=off} the tunnel,
 * the stretch and the screen layer ({@link WarpHud}), leaving the strip, for a frame-time comparison. Reduced motion,
 * reduced flash and the colour-safe palette are the client's own accessibility settings. {@code WARP-CLIENT} log lines
 * record what was received, for live harnesses.
 */
public final class WarpClient {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/warp-client");
    private static final WarpVisuals VISUALS = new WarpVisuals();
    private static final WarpClock CLOCK = new WarpClock();
    private static final boolean VISUALS_ON = !"off".equalsIgnoreCase(System.getProperty("voidcraft.warp.visuals"));
    private static final boolean TUNNEL_ON = !"off".equalsIgnoreCase(System.getProperty("voidcraft.warp.tunnel"));
    private static final boolean DIAGNOSTICS = Boolean.getBoolean("voidcraft.bridgeDiagnostics");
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
                LOGGER.info(String.format(Locale.ROOT, "WARP-CLIENT event=%s at=(%.1f, %.1f, %.1f) radius=%.1f",
                        event.kind(), event.x(), event.y(), event.z(), event.radius()));
                if (event.kind() == Warp.EventKind.TURBULENCE) {
                    // Her own crew's: the tunnel shudders and reddens, and the alarm sounds where they stand.
                    VISUALS.shudder(now());
                    WarpAudio.onShudder();
                } else {
                    WarpEventEffects.add(event, System.nanoTime());
                    WarpAudio.onEvent(event);
                }
            });
        });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(WarpClient::forget));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(WarpClient::forget));
        // Before the level drags its entities: a player placed aboard a hull that teleported (a warp jump, a drop-out)
        // is not dragged by the jump as well (VsClientDragGuard).
        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            // Client ticks go on behind the pause menu: this is how the clock sees a pause no frame was drawn in.
            WarpAudio.tick(now());
            if (client.player != null) {
                VsClientDragGuard.guard(client.player).ifPresent(ship -> LOGGER.info(
                        "WARP-CLIENT drag guard: not dragged by ship {}'s teleport", ship));
                if (DIAGNOSTICS && VISUALS.current().state() != Warp.State.IDLE
                        && client.player.tickCount % 20 == 0) {
                    VsClientDragGuard.describe(client).forEach(line -> LOGGER.info("WARP-CLIENT {}", line));
                }
            }
        });
        HudRenderCallback.EVENT.register(WarpClient::renderHud);
        WorldRenderEvents.AFTER_TRANSLUCENT.register(WarpEventEffects::render);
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
        WarpEventEffects.clear();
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

    /**
     * Called by the space sky pass: draws the spin-up stretch and the tunnel over the stars.
     *
     * @param pose the sky pass's pose
     * @param seconds the sky's clock
     * @return how much of the sky the tunnel now is, 0 to 1, so the pass can dim the stars behind it
     */
    public static double drawSky(Matrix4f pose, double seconds) {
        if (!VISUALS_ON || !TUNNEL_ON) {
            return 0;
        }
        long now = now();
        AccessibilityConfig access = AccessibilityHolder.get();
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

    private static void renderHud(GuiGraphics graphics, float partialTick) {
        Minecraft minecraft = Minecraft.getInstance();
        // The warp panel shows the same record in full: the strip would only repeat it above the panel.
        if (!VISUALS_ON || minecraft.options.hideGui || minecraft.screen instanceof WarpPanelScreen) {
            return;
        }
        long now = now();
        int width = minecraft.getWindow().getGuiScaledWidth();
        int height = minecraft.getWindow().getGuiScaledHeight();
        AccessibilityConfig access = AccessibilityHolder.get();
        double shudder = VISUALS.shudder(now, access.motionReduced());
        if (TUNNEL_ON) {
            // The screen layer: vignette, speed lines, the charge reticle, the flash and its shock ring, the red rim.
            boolean fancy = minecraft.options.graphicsMode().get() != GraphicsStatus.FAST;
            WarpHud.draw(graphics, width, height, new WarpHud.Frame(VISUALS.tunnel(now),
                    VISUALS.stretch(now, access.motionReduced()), VISUALS.exitShock(now),
                    VISUALS.flash(now, access.flashReduced()), shudder, VISUALS.flashRed(), VISUALS.emergency(),
                    now / 1e9, fancy, access.motionReduced(), access.flashReduced(),
                    WarpPalette.of(VISUALS.emergency(), access.colorSafePalette(), shudder)));
        }
        if (!VISUALS.strip(now)) {
            return;
        }
        strip(graphics, minecraft, width / 2, 6);
    }

    private static void strip(GuiGraphics graphics, Minecraft minecraft, int centreX, int y) {
        String headline = VISUALS.headline();
        String detail = VISUALS.detail();
        Warp.State state = VISUALS.current().state();
        int colour = state == Warp.State.DROPPING_OUT || state == Warp.State.QUARANTINED
                || VISUALS.current().refusal() != Warp.Refusal.NONE ? RED
                : state == Warp.State.COOLDOWN || state == Warp.State.CHARGING ? AMBER : CYAN;
        int line = minecraft.font.lineHeight;
        int textWidth = Math.max(minecraft.font.width(headline), minecraft.font.width(detail));
        int barWidth = Math.max(textWidth, 160);
        int left = centreX - barWidth / 2;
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
    }
}
