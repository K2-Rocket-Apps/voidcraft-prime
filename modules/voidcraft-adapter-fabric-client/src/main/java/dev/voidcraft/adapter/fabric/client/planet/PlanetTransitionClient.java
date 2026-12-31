package dev.voidcraft.adapter.fabric.client.planet;

import dev.voidcraft.adapter.fabric.client.alert.ShipAlertHud;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceHud;
import dev.voidcraft.adapter.fabric.client.warp.WarpClient;
import dev.voidcraft.adapter.fabric.planet.PlanetTransitionPacket;
import dev.voidcraft.client.planet.PlanetTransitionView;
import dev.voidcraft.client.warp.WarpStripPlace;
import dev.voidcraft.model.planet.PlanetTransition.Phase;
import dev.voidcraft.model.planet.PlanetTransition.Progress;
import java.util.Optional;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ReceivingLevelScreen;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Issue #41, ADR-0170 D7: the crew's presentation of a planet crossing. A panel at the top of the HUD shows the
 * stage, its bounded work and any refusal by name; while the client is on Minecraft's level-loading screen during the
 * crossing, the same lines are drawn on it, so the wait says what it is waiting for. Every line comes from the
 * server's own progress record ({@code voidcraft:planet_transition}); nothing here predicts an outcome.
 * {@code PLANET-CLIENT} log lines record what was received, for the live harness.
 */
public final class PlanetTransitionClient {
    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/planet-client");
    private static final int CYAN = 0x6FE3FF;
    private static final int AMBER = 0xFFC24D;
    private static final int RED = 0xFF5A5A;
    private static final PlanetTransitionView VIEW = new PlanetTransitionView();

    private PlanetTransitionClient() { }

    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(PlanetTransitionPacket.CHANNEL,
                (client, handler, buffer, sender) -> {
            Progress progress;
            try {
                progress = PlanetTransitionPacket.read(buffer);
            } catch (RuntimeException malformed) {
                LOGGER.warn("Rejected a malformed planet progress record", malformed);
                return;
            }
            client.execute(() -> {
                if (client.getConnection() != handler) { return; }
                LOGGER.info("PLANET-CLIENT request={} phase={} refusal={} queue={} work={}/{} region={} {}{}",
                        progress.request(), progress.phase(), progress.refusal(), progress.queuePosition(),
                        progress.done(), progress.total(), progress.region(), progress.detail(),
                        progress.approach().map(a -> " | APPROACH " + a.status() + " "
                                + PlanetTransitionView.telemetry(a)).orElse(""));
                if (progress.phase() == Phase.QUARANTINED) {
                    VIEW.invalidate();
                }
                VIEW.accept(progress, System.nanoTime());
            });
        });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(VIEW::invalidate));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(VIEW::invalidate));
        HudRenderCallback.EVENT.register(PlanetTransitionClient::renderHud);
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (screen instanceof ReceivingLevelScreen) {
                ScreenEvents.afterRender(screen).register((s, graphics, mouseX, mouseY, delta) -> renderLoading(
                        graphics, width, height));
            }
        });
    }

    /**
     * ADR-0181: the orbit entry being flown, as the Helm console shows it: the headline, the status and the numbers
     * (distance to the capture line, closing rate, speed relative to the body, ETA, the acceleration counted on).
     * Empty unless the server's last record for this crew is an approach.
     *
     * @return the lines to draw
     */
    public static java.util.List<String> helmApproachLines() {
        Optional<Progress> shown = VIEW.shown(System.nanoTime());
        if (shown.isEmpty() || shown.orElseThrow().approach().isEmpty()) { return java.util.List.of(); }
        Progress progress = shown.orElseThrow();
        java.util.List<String> lines = new java.util.ArrayList<>();
        lines.add(PlanetTransitionView.headline(progress));
        PlanetTransitionView.telemetry(progress).ifPresent(lines::add);
        if (!progress.detail().isEmpty()) { lines.add(progress.detail()); }
        return lines;
    }

    /**
     * Draws {@link #helmApproachLines()} centred at {@code y}, on the console's dark glass.
     *
     * @return the height drawn, zero when nothing was
     */
    public static int drawHelmApproach(GuiGraphics graphics, Minecraft minecraft, int centreX, int y) {
        java.util.List<String> lines = helmApproachLines();
        if (lines.isEmpty()) { return 0; }
        int line = minecraft.font.lineHeight + 2;
        int width = 0;
        for (String each : lines) { width = Math.max(width, minecraft.font.width(each)); }
        int left = centreX - width / 2;
        graphics.fill(left - 6, y - 4, left + width + 6, y + line * lines.size() + 2, 0xC0000814);
        graphics.renderOutline(left - 6, y - 4, width + 12, line * lines.size() + 6, 0xFF000000 | CYAN);
        for (int i = 0; i < lines.size(); i++) {
            graphics.drawCenteredString(minecraft.font, lines.get(i), centreX, y + i * line,
                    i == 0 ? 0xFF000000 | CYAN : i == 1 ? 0xFFB8F0D8 : 0xFFD8E8F0);
        }
        return line * lines.size() + 6;
    }

    private static void renderHud(GuiGraphics graphics, float partialTick) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.options.hideGui) { return; }
        Optional<Progress> shown = VIEW.shown(System.nanoTime());
        if (shown.isEmpty()) { return; }
        int width = minecraft.getWindow().getGuiScaledWidth();
        // Out of a warp she cools while her pilot orders the orbit entry: the warp strip is up there too.
        panel(graphics, minecraft, shown.orElseThrow(), width / 2, 28, true);
    }

    private static void renderLoading(GuiGraphics graphics, int width, int height) {
        Optional<Progress> shown = VIEW.shown(System.nanoTime());
        if (shown.isEmpty()) { return; }
        panel(graphics, Minecraft.getInstance(), shown.orElseThrow(), width / 2, height / 2 + 30, false);
    }

    private static void panel(GuiGraphics graphics, Minecraft minecraft, Progress progress, int centreX, int wanted,
            boolean inWorld) {
        String headline = PlanetTransitionView.headline(progress);
        String detail = PlanetTransitionView.detail(progress);
        // ADR-0181: an orbit entry being flown shows its numbers under the headline.
        String numbers = PlanetTransitionView.telemetry(progress).orElse("");
        int colour = progress.phase() == Phase.REFUSED || progress.phase() == Phase.QUARANTINED ? RED
                : progress.phase() == Phase.QUEUED || progress.phase() == Phase.CANCELLED ? AMBER : CYAN;
        int line = minecraft.font.lineHeight;
        int textWidth = Math.max(Math.max(minecraft.font.width(headline), minecraft.font.width(detail)),
                minecraft.font.width(numbers));
        int barWidth = Math.max(textWidth, 120);
        int left = centreX - barWidth / 2;
        boolean bar = progress.total() > 0;
        int extra = numbers.isEmpty() ? 0 : line + 2;
        int height = line * 2 + 6 + extra + (bar ? 6 : 0);
        int y = wanted;
        if (inWorld) {
            int screen = minecraft.getWindow().getGuiScaledWidth();
            var entry = new WarpStripPlace.Box(left - 6, wanted - 4, left + barWidth + 6, wanted + height);
            var picture = new WarpStripPlace.Box(0, 0, ScienceHud.right(), ScienceHud.bottom());
            var alerts = new WarpStripPlace.Box(Math.min(screen, ShipAlertHud.left()), 0, screen,
                    ShipAlertHud.bottom());
            y = WarpStripPlace.orbitTop(entry, picture, alerts, WarpClient.stripDrawn()) + 4;
        }
        int bottom = y + height;
        graphics.fill(left - 6, y - 4, left + barWidth + 6, bottom, 0xB0000814);
        graphics.renderOutline(left - 6, y - 4, barWidth + 12, bottom - y + 4, 0xFF000000 | colour);
        graphics.drawCenteredString(minecraft.font, headline, centreX, y, 0xFF000000 | colour);
        if (!detail.isEmpty()) {
            graphics.drawCenteredString(minecraft.font, detail, centreX, y + line + 2, 0xFFD8E8F0);
        }
        if (!numbers.isEmpty()) {
            graphics.drawCenteredString(minecraft.font, numbers, centreX, y + (line + 2) * 2, 0xFFB8F0D8);
        }
        if (bar) {
            int barY = y + line * 2 + 4 + extra;
            graphics.fill(left, barY, left + barWidth, barY + 3, 0xFF203040);
            graphics.fill(left, barY, left + (int) ((long) barWidth * progress.done() / progress.total()), barY + 3,
                    0xFF000000 | colour);
        }
    }
}
