package dev.voidcraft.adapter.fabric.client.alert;

import dev.voidcraft.client.alert.ShipAlertPresentation;
import java.util.Objects;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.FormattedCharSequence;

/**
 * Draws one {@link ShipAlertPresentation.Frame}: the combat HUD and every console's alert strip call
 * this, so both surfaces speak the same visual language and neither decides a colour, pulse,
 * movement or text alternative of its own — {@link ShipAlertPresentation} did.
 */
public final class ShipAlertDrawing {

    /** One text row's height, in GUI pixels. */
    public static final int ROW_HEIGHT = 11;

    private static final int BACKGROUND = 0xB0101418;

    private ShipAlertDrawing() {
    }

    /**
     * Draws a frame into a box and returns how tall it was.
     *
     * @param graphics the surface
     * @param font the font
     * @param frame what to draw
     * @param x the left edge
     * @param y the top edge
     * @param width the box width
     * @param background whether to fill a backing panel first
     * @return the height drawn
     */
    public static int draw(
            GuiGraphics graphics, Font font, ShipAlertPresentation.Frame frame, int x, int y, int width,
            boolean background) {
        Objects.requireNonNull(frame, "frame");
        int lines = 1 + frame.rows().size() + (frame.hidden() > 0 ? 1 : 0);
        int height = lines * ROW_HEIGHT + 4;
        if (background) {
            graphics.fill(x, y, x + width, y + height, BACKGROUND);
        }
        int textX = x + 3;
        int textWidth = width - 6;
        int line = y + 2;
        Component header = Component.translatable(
                "voidcraft.ship_alert.header", Component.translatable(frame.shipLevelKey()));
        graphics.drawString(font, fit(font, header, textWidth), textX, line,
                dim(frame.shipLevelArgb(), frame.headerIntensity()), true);
        line += ROW_HEIGHT;
        for (ShipAlertPresentation.Row row : frame.rows()) {
            graphics.drawString(font, rowLine(font, row, textWidth - row.slidePixels()),
                    textX + row.slidePixels(), line, row.colorArgb() | 0xFF000000, true);
            line += ROW_HEIGHT;
        }
        if (frame.hidden() > 0) {
            graphics.drawString(font, fit(font,
                    Component.translatable("voidcraft.ship_alert.more", frame.hidden()), textWidth),
                    textX, line, 0xFFB8C0C8, true);
        }
        return height;
    }

    /** @return the box width at which no row of the frame is cut, GUI pixels */
    static int widest(Font font, ShipAlertPresentation.Frame frame) {
        int widest = 0;
        for (ShipAlertPresentation.Row row : frame.rows()) {
            widest = Math.max(widest, font.width(rowText(row)) + row.slidePixels());
        }
        return widest + 6;
    }

    /**
     * One row's text: the severity word when the text alternative is on, the alert, its count, and
     * its subject when this observer may see one.
     *
     * @param row the row
     * @return the component
     */
    public static Component rowText(ShipAlertPresentation.Row row) {
        return head(row).append(tail(row)).append(subject(row));
    }

    /**
     * One row fitted to a width, shedding the least important part first.
     *
     * <p>The subject goes first, then the alert's own name is shortened; the severity word and the
     * count never are. A plain right-hand ellipsis cut exactly the wrong thing — a narrow HUD read
     * "POINT DEFENSE ENGAGING …" and lost the "×3" that is the whole point of aggregating — which the
     * Issue #161 capture harness caught with the client's own font.
     *
     * @param font the font
     * @param row the row
     * @param width the room
     * @return the fitted line
     */
    static FormattedCharSequence rowLine(Font font, ShipAlertPresentation.Row row, int width) {
        Component full = rowText(row);
        if (font.width(full) <= width) {
            return full.getVisualOrderText();
        }
        MutableComponent head = head(row);
        Component tail = tail(row);
        int kept = font.width(head) + font.width(tail);
        if (kept < width) {
            return Language.getInstance().getVisualOrder(FormattedText.composite(
                    head, tail, clip(font, subject(row), width - kept)));
        }
        return Language.getInstance().getVisualOrder(FormattedText.composite(
                clip(font, head, width - font.width(tail)), tail));
    }

    private static MutableComponent head(ShipAlertPresentation.Row row) {
        MutableComponent text = Component.empty();
        if (row.spellLevel()) {
            text.append(Component.translatable("voidcraft.ship_alert.level_tag",
                    Component.translatable(row.levelKey())));
            text.append(" ");
        }
        return text.append(Component.translatable(row.kindKey()));
    }

    private static Component tail(ShipAlertPresentation.Row row) {
        return row.count() > 1
                ? Component.literal(" ").append(Component.translatable("voidcraft.ship_alert.count", row.count()))
                : Component.empty();
    }

    private static Component subject(ShipAlertPresentation.Row row) {
        return row.subject()
                .<Component>map(label -> Component.literal(" — ").append(
                        Component.translatable(label.key(), label.args().toArray())))
                .orElse(Component.empty());
    }

    private static FormattedText clip(Font font, Component text, int width) {
        String ellipsis = "…";
        if (width <= font.width(ellipsis)) {
            return FormattedText.EMPTY;
        }
        return FormattedText.composite(
                font.substrByWidth(text, width - font.width(ellipsis)), FormattedText.of(ellipsis));
    }

    private static FormattedCharSequence fit(Font font, Component text, int width) {
        if (font.width(text) <= width) {
            return text.getVisualOrderText();
        }
        String ellipsis = "…";
        return Language.getInstance().getVisualOrder(FormattedText.composite(
                font.substrByWidth(text, Math.max(0, width - font.width(ellipsis))), FormattedText.of(ellipsis)));
    }

    private static int dim(int argb, double intensity) {
        int red = (int) Math.round(((argb >> 16) & 0xFF) * intensity);
        int green = (int) Math.round(((argb >> 8) & 0xFF) * intensity);
        int blue = (int) Math.round((argb & 0xFF) * intensity);
        return 0xFF000000 | (red << 16) | (green << 8) | blue;
    }
}
