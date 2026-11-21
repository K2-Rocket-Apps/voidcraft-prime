package dev.voidcraft.adapter.fabric.client.shield;

import dev.voidcraft.adapter.fabric.client.sensor.HudLayout;
import dev.voidcraft.client.shield.ShieldImpactEffects;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.Locale;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * Interior shield feedback for the crew of a ship that is being hit: a screen flash, a bounded
 * shake, and a text status, all for the ship the viewer is actually standing on.
 *
 * <p>Every one of the three is gated by {@link dev.voidcraft.client.bridge.AccessibilityConfig}
 * upstream, in {@link ShieldImpactEffects}: a reduced-motion or reduced-shake viewer gets a shake
 * magnitude of zero here and nothing moves, and a reduced-flash viewer gets the damped steady
 * value rather than a pulse. This class applies what it is given; it does not re-decide the rules,
 * which is what keeps one accessibility answer for the whole feature.
 *
 * <p><b>Shake is applied to this overlay, not to the world camera.</b> That is a deliberate,
 * documented limit: moving the world camera in 1.20.1 has no public Fabric or vanilla API and
 * would need a mixin into {@code Camera}, which this change does not add. The bridge, window, and
 * viewscreen surfaces the issue names are HUD and screen surfaces, and they shake for real.
 */
public final class ShieldImpactHud {

    /** Largest HUD displacement, in scaled GUI pixels, at full shake. */
    private static final double MAX_SHAKE_PIXELS = 5.0;

    /** How much of the screen the flash tint may cover, as an alpha ceiling. */
    private static final int MAX_FLASH_ALPHA = 0x54;

    private ShieldImpactHud() {
    }

    /** Registers the HUD overlay. Called once at client start. */
    public static void registerAll() {
        HudRenderCallback.EVENT.register(ShieldImpactHud::render);
    }

    private static void render(GuiGraphics graphics, float tickDelta) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.options.hideGui || ShieldImpactClientState.idle()) {
            return;
        }
        if (dev.voidcraft.adapter.fabric.client.bridge.TacticalHoloScreen.showsView(client.screen)) {
            // The holographic Tactical console's View page draws its own hit flash and sets this status line in its
            // own layout, through status(), so neither crosses its reticle (Issue #505).
            return;
        }
        Optional<ShieldImpactEffects.BridgeFeedback> feedback = feedback(client);
        if (feedback.isEmpty()) {
            return;
        }
        ShieldImpactEffects.BridgeFeedback live = feedback.get();
        int width = graphics.guiWidth();
        int height = graphics.guiHeight();

        if (live.flashIntensity() > 0.0) {
            int alpha = (int) Math.round(MAX_FLASH_ALPHA * live.flashIntensity());
            int tint = (alpha << 24) | (live.colorArgb() & 0x00FFFFFF);
            // Edge bands rather than a full-screen wash: the crew must still be able to see the
            // bridge they are supposed to be reacting on.
            int band = Math.max(4, height / 24);
            graphics.fill(0, 0, width, band, tint);
            graphics.fill(0, height - band, width, height, tint);
            graphics.fill(0, band, band, height - band, tint);
            graphics.fill(width - band, band, width, height - band, tint);
        }

        graphics.pose().pushPose();
        if (live.shakeMagnitude() > 0.0) {
            // Deterministic, so a replay of the same ticks shakes identically, matching ADR-0021's
            // "no randomness anywhere" rule for everything derived from committed state.
            double phase = (ShieldImpactClientState.tick() + tickDelta) * 1.7;
            double amplitude = MAX_SHAKE_PIXELS * live.shakeMagnitude();
            graphics.pose().translate(
                    (float) (Math.sin(phase) * amplitude),
                    (float) (Math.cos(phase * 1.31) * amplitude * 0.6),
                    0.0f);
        }
        Component status = statusOf(live);
        // ADR-0094: the line at the size it has at GUI scale 2 at most, centred under the crosshair.
        float factor = HudLayout.scale(client.getWindow().getGuiScale());
        graphics.pose().scale(factor, factor, 1.0f);
        int textWidth = client.font.width(status);
        graphics.drawString(
                client.font,
                status,
                (int) ((width / factor - textWidth) / 2),
                (int) ((height / 2 + 18) / factor),
                live.colorArgb() | 0xFF000000,
                true);
        graphics.pose().popPose();
    }

    /**
     * The text status this overlay would draw now, for a surface that steps it aside and sets it in its own layout:
     * the same words, colour and accessibility answer, so the text alternative to the flash is never lost.
     *
     * @return the status line and its colour, or empty when the viewer's ship is not being hit
     */
    public static Optional<Status> status() {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || ShieldImpactClientState.idle()) {
            return Optional.empty();
        }
        return feedback(client).map(live -> new Status(statusOf(live), live.colorArgb() & 0xFFFFFF));
    }

    /** A hit's status line and its colour. */
    public record Status(Component text, int rgb) {
    }

    private static Optional<ShieldImpactEffects.BridgeFeedback> feedback(Minecraft client) {
        Optional<Long> aboard = ShieldImpactClientState.aboard(client.player);
        if (aboard.isEmpty()) {
            return Optional.empty();
        }
        return ShieldImpactClientState.effects().bridgeFeedback(aboard.get(), ShieldImpactClientState.tick());
    }

    private static Component statusOf(ShieldImpactEffects.BridgeFeedback live) {
        return Component.translatable(live.statusKey())
                .append(Component.literal(" — "))
                .append(Component.translatable(regionKey(live.region())));
    }

    private static String regionKey(ShieldRegion region) {
        return "voidcraft.shields.region." + region.name().toLowerCase(Locale.ROOT);
    }
}
