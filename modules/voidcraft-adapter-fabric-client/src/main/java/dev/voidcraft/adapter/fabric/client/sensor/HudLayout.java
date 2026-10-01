package dev.voidcraft.adapter.fabric.client.sensor;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/**
 * How much of the screen Voidcraft's combat HUD may take (ADR-0094), and the key that changes it.
 *
 * <p>The owner, fighting at GUI scale 4, could not see past the HUD. The contact legend listed five
 * lines a contact across the middle of the view, and it ran under the alert panel in the corner. So:
 *
 * <ul>
 *   <li><b>A density.</b> {@link Density#COMPACT}, the default, draws the plot and one short line a
 *       contact, at most {@link #COMPACT_CONTACTS}. {@link Density#FULL} is the whole legend as before,
 *       and {@link Density#OFF} draws no contact picture at all. The key (H by default) cycles them, and
 *       the game says which it chose. Every word still reaches the Tactical console's plot view, which
 *       always draws in full.</li>
 *   <li><b>A scale.</b> Above GUI scale 2 the HUD is drawn at the size it has at 2
 *       ({@link #scale}): big enough to read on any screen, and a quarter of the area at scale 4.</li>
 * </ul>
 */
public final class HudLayout {

    /** The key's name in the controls screen. */
    public static final String KEY_NAME = "key.voidcraft.hud_density";

    /** The GUI scale the HUD is drawn at, at most. */
    public static final int MAX_HUD_GUI_SCALE = 2;

    /** How many contacts the compact legend lists. */
    public static final int COMPACT_CONTACTS = 4;

    /** What the contact picture shows. */
    public enum Density {
        /** The plot and one line a contact, at most four. */
        COMPACT,
        /** The plot and the whole legend: every disclosed fact, paged. */
        FULL,
        /** No contact picture; alerts still show. */
        OFF;

        Density next() {
            return values()[(ordinal() + 1) % values().length];
        }
    }

    private static Density density = Density.COMPACT;

    private static KeyMapping key;

    private HudLayout() {
    }

    /** Registers the key, defaulting to H, which vanilla binds to nothing. Called once at client start. */
    public static void registerAll() {
        key = KeyBindingHelper.registerKeyBinding(
                new KeyMapping(KEY_NAME, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_H, ContactPlotPaging.CATEGORY));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (key.consumeClick()) {
                density = density.next();
                if (client.player != null) {
                    client.player.displayClientMessage(Component.translatable("voidcraft.hud.density",
                            Component.translatable("voidcraft.hud.density." + density.name().toLowerCase(
                                    java.util.Locale.ROOT))), true);
                }
            }
        });
    }

    /** @return what the contact picture shows now */
    public static Density density() {
        return density;
    }

    /**
     * The box at the top left the contact picture may take at this density, in the screen's GUI pixels, so a screen
     * drawn over the world can keep clear of it (the Helm's flight view, ADR-0099). It allows for the plot, its
     * legend beside it, and four lines under it, shrunk as {@link #push} shrinks them.
     *
     * @param guiScale the game's current GUI scale
     * @return {@code {width, height}}; {@code {0, 0}} when the picture is off
     */
    public static int[] reservedBox(double guiScale) {
        if (density == Density.OFF) {
            return new int[] {0, 0};
        }
        int legendWidth = density == Density.COMPACT ? ContactPlotPanel.COMPACT_WIDTH : ContactPlotPanel.LEGEND_WIDTH;
        int legendLines = density == Density.COMPACT ? COMPACT_CONTACTS + 1 : ContactPlotPanel.MAX_LEGEND_LINES + 1;
        int width = 6 + ContactPlotPanel.LEGEND_X + legendWidth;
        int height = 6 + Math.max(ContactPlotPanel.PLOT_HEIGHT, legendLines * ContactPlotPanel.LINE)
                + 4 * ContactPlotPanel.LINE;
        float factor = scale(guiScale);
        return new int[] {(int) Math.ceil(width * factor), (int) Math.ceil(height * factor)};
    }

    /**
     * How much the HUD is shrunk under the game's GUI scale: 1 up to {@link #MAX_HUD_GUI_SCALE}, and
     * {@code 2 / scale} above it, so it is drawn at the size it has at scale 2.
     *
     * @param guiScale the game's current GUI scale
     * @return the factor, in (0, 1]
     */
    public static float scale(double guiScale) {
        return guiScale > MAX_HUD_GUI_SCALE ? (float) (MAX_HUD_GUI_SCALE / guiScale) : 1.0f;
    }

    /**
     * Starts drawing at the HUD's scale: pushes a pose the caller must pop.
     *
     * @param graphics this frame's graphics
     * @return the factor applied, so the caller can size against the scaled screen
     */
    public static float push(GuiGraphics graphics) {
        float factor = scale(Minecraft.getInstance().getWindow().getGuiScale());
        graphics.pose().pushPose();
        graphics.pose().scale(factor, factor, 1.0f);
        return factor;
    }
}
