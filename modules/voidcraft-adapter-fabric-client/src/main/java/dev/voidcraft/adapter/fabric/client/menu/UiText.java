package dev.voidcraft.adapter.fabric.client.menu;

import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;

/**
 * Text on the Voidcraft menu and Lumen's screens: every line is fitted to the width it is given, cut with an ellipsis
 * when it would not fit, and remembered where it was drawn. The memory serves two readers: the screen, which shows a
 * cut line's whole text as a tooltip, and the real-client evidence harness ({@code verification/lumen-ui/}), which
 * checks with the client's own font that no line was clipped or overlaps another.
 */
public final class UiText {

    /** What ends a line that was cut to fit. */
    public static final String ELLIPSIS = "…";

    /**
     * One line as drawn.
     *
     * @param text what was drawn
     * @param full the whole line, before it was fitted
     * @param x its left edge
     * @param y its top edge
     * @param width its drawn width
     * @param height its height
     * @param maxWidth the width it was given
     */
    public record Run(String text, String full, int x, int y, int width, int height, int maxWidth) {

        /** @return whether it was cut to fit */
        public boolean cut() {
            return !text.equals(full);
        }
    }

    private final Font font;
    private final List<Run> runs = new ArrayList<>();

    /**
     * @param font the client's font
     */
    public UiText(Font font) {
        this.font = font;
    }

    /** Forgets the last frame's lines; called at the start of each frame. */
    public void clear() {
        runs.clear();
    }

    /** @return every line drawn since the frame began */
    public List<Run> runs() {
        return List.copyOf(runs);
    }

    /**
     * Draws one line, fitted.
     *
     * @param graphics the surface
     * @param text the line
     * @param x its left edge
     * @param y its top edge
     * @param maxWidth the widest it may be
     * @param argb its colour
     * @return the line as drawn
     */
    public Run draw(GuiGraphics graphics, String text, int x, int y, int maxWidth, int argb) {
        String fitted = fit(font, text, maxWidth);
        graphics.drawString(font, fitted, x, y, argb, false);
        return record(fitted, text, x, y, maxWidth);
    }

    /**
     * Draws one heading line, fitted, with the consoles' soft halo.
     *
     * @param graphics the surface
     * @param text the line
     * @param x its left edge
     * @param y its top edge
     * @param maxWidth the widest it may be
     * @param argb its colour
     * @return the line as drawn
     */
    public Run glow(GuiGraphics graphics, String text, int x, int y, int maxWidth, int argb) {
        String fitted = fit(font, text, maxWidth);
        HoloChrome.glowText(graphics, font, Component.literal(fitted), x, y, argb);
        return record(fitted, text, x, y, maxWidth);
    }

    /**
     * Remembers a line something else drew, such as a status pill's.
     *
     * @param text what was drawn
     * @param full the whole line
     * @param x its left edge
     * @param y its top edge
     * @param maxWidth the width it was given
     * @return the line
     */
    public Run record(String text, String full, int x, int y, int maxWidth) {
        Run run = new Run(text, full, x, y, font.width(text), font.lineHeight, maxWidth);
        runs.add(run);
        return run;
    }

    /**
     * @param mouseX the pointer's x
     * @param mouseY the pointer's y
     * @return the whole text of a cut line under the pointer
     */
    public Optional<String> cutUnder(double mouseX, double mouseY) {
        for (Run run : runs) {
            if (run.cut() && mouseX >= run.x() && mouseX < run.x() + run.maxWidth() && mouseY >= run.y()
                    && mouseY < run.y() + run.height()) {
                return Optional.of(run.full());
            }
        }
        return Optional.empty();
    }

    /**
     * @param font the font
     * @param text a line
     * @param maxWidth the widest it may be
     * @return the line, or its longest prefix that fits with an ellipsis after it
     */
    public static String fit(Font font, String text, int maxWidth) {
        if (font.width(text) <= maxWidth) {
            return text;
        }
        int room = maxWidth - font.width(ELLIPSIS);
        if (room <= 0) {
            return "";
        }
        return font.plainSubstrByWidth(text, room).stripTrailing() + ELLIPSIS;
    }

    /**
     * Wraps text at word boundaries.
     *
     * @param font the font
     * @param text the text, which may hold line breaks
     * @param width the widest a line may be
     * @return the lines, never empty
     */
    public static List<String> wrap(Font font, String text, int width) {
        List<String> lines = new ArrayList<>();
        for (FormattedText line : font.getSplitter().splitLines(text, Math.max(8, width), Style.EMPTY)) {
            lines.add(line.getString());
        }
        if (lines.isEmpty()) {
            lines.add("");
        }
        return lines;
    }
}
