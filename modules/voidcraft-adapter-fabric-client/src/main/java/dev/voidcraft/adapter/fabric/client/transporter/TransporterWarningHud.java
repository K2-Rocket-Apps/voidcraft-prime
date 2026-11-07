package dev.voidcraft.adapter.fabric.client.transporter;

import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The banner an involuntary transport's target sees (ADR-0156 D5, plan section 11.4): "TRANSPORTER LOCK — YOU ARE BEING
 * BEAMED" with a countdown to the commit, from the server's warning. It counts down on its own between packets, pulses
 * unless motion is reduced, and goes the moment the server says the warning is over (or after the commit's time with
 * nothing heard). It shows only what the server sent: not who, not from where.
 */
public final class TransporterWarningHud {

    private static final int RED = 0xFF4D5E;
    private static volatile long commitAtNanos;

    private TransporterWarningHud() {
    }

    /** Registers the banner; once. */
    public static void registerAll() {
        HudRenderCallback.EVENT.register(TransporterWarningHud::render);
    }

    /**
     * @param ticks ticks until the commit, 0 to clear
     */
    public static void warn(int ticks) {
        commitAtNanos = ticks <= 0 ? 0L : System.nanoTime() + ticks * 50_000_000L;
    }

    private static void render(GuiGraphics graphics, float partialTick) {
        long until = commitAtNanos;
        if (until == 0L) {
            return;
        }
        long left = until - System.nanoTime();
        if (left < -1_000_000_000L) {
            commitAtNanos = 0L;
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.options.hideGui) {
            return;
        }
        double seconds = Math.max(0.0, left / 1.0e9);
        boolean reduced = AccessibilityHolder.get().motionReduced();
        double pulse = reduced ? 1.0 : 0.65 + 0.35 * Math.abs(Math.sin(System.nanoTime() / 1.0e9 * Math.PI * 4));
        Component line = Component.translatable("hud.voidcraft.transporter.involuntary_warning",
                String.format(java.util.Locale.ROOT, "%.1f", seconds));
        int width = minecraft.getWindow().getGuiScaledWidth();
        int textWidth = minecraft.font.width(line);
        int x = (width - textWidth) / 2;
        int y = minecraft.getWindow().getGuiScaledHeight() / 4;
        int alpha = (int) Math.round(0xC0 * pulse);
        graphics.fill(x - 8, y - 6, x + textWidth + 8, y + minecraft.font.lineHeight + 4, alpha << 24 | 0x200008);
        graphics.renderOutline(x - 8, y - 6, textWidth + 16, minecraft.font.lineHeight + 10,
                HoloChrome.argb(0xFF, RED));
        graphics.drawString(minecraft.font, line, x, y, 0xFF000000 | RED, true);
    }
}
