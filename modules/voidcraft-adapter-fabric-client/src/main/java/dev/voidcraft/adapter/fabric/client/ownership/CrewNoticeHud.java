package dev.voidcraft.adapter.fabric.client.ownership;

import java.util.ArrayDeque;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One line for a crew notice. It waits while any screen is open, so it never covers a console or takes the mouse.
 */
public final class CrewNoticeHud {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/ownership");
    private static final long SHOW_NANOS = 4_000_000_000L;
    private static final ArrayDeque<String> WAITING = new ArrayDeque<>();
    private static String showing;
    private static long until;

    private CrewNoticeHud() {
    }

    /** Registers the line; once. */
    public static void registerAll() {
        HudRenderCallback.EVENT.register(CrewNoticeHud::render);
    }

    /** Drops a queued or showing line when this client leaves a server. */
    public static void clear() {
        WAITING.clear();
        showing = null;
        until = 0L;
    }

    /**
     * @param text what the server said
     */
    public static void offer(String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null) {
            WAITING.addLast(text);
            return;
        }
        show(minecraft, text);
    }

    private static void render(GuiGraphics graphics, float partialTick) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null) {
            if (showing != null) {
                WAITING.addFirst(showing);
                showing = null;
            }
            return;
        }
        long now = System.nanoTime();
        if (showing != null && now >= until) {
            showing = null;
        }
        if (showing == null && !WAITING.isEmpty()) {
            show(minecraft, WAITING.removeFirst());
        }
        if (showing == null || minecraft.options.hideGui) {
            return;
        }
        Component line = Component.literal(showing);
        int width = minecraft.getWindow().getGuiScaledWidth();
        int textWidth = minecraft.font.width(line);
        int x = (width - textWidth) / 2;
        int y = minecraft.getWindow().getGuiScaledHeight() / 5;
        graphics.fill(x - 6, y - 4, x + textWidth + 6, y + minecraft.font.lineHeight + 3, 0xC0101820);
        graphics.drawString(minecraft.font, line, x, y, 0xFFE7F6FF, true);
    }

    private static void show(Minecraft minecraft, String text) {
        showing = text;
        until = System.nanoTime() + SHOW_NANOS;
        LOG.info("crew toast {} {}", minecraft.getUser().getName(), text);
    }
}
