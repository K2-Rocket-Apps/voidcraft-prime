package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsoleAccent;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.hud.OverlayKeys;
import dev.voidcraft.client.lock.LockIndicatorLayout;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.tactical.TacticalReading;
import dev.voidcraft.client.tactical.TargetPageModel;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The Target page's read-out column (ADR-0134 Amendment 1), beside the projector: the three numbers an operator
 * fights by in large type (the lock, the range, the closing rate), the target's shields, hull and damage in one line
 * each, and under a rule the full read-out every Tactical surface shows, smaller and dimmer.
 *
 * <p>It draws {@link TargetPageModel} and decides nothing: every value is a disclosed field or a function of one, and
 * an unknown one is drawn as UNKNOWN with its reason.
 */
final class TargetPagePanel {

    /** A small label row. */
    private static final int LABEL_ROW = 10;

    /** A large value: the font at twice its size. */
    private static final int BIG_ROW = 17;

    /** A small value row. */
    private static final int ROW = 10;

    private TargetPagePanel() {
    }

    /**
     * @param graphics the screen's graphics
     * @param font the client's font
     * @param x the column's left edge
     * @param y its top
     * @param width its width
     * @param bottom its bottom
     * @param model the page's values
     * @param locks this seat's locks, for the rows under the read-out
     * @param tick the client's tick, for the lock rows
     * @param accessibility the viewer's settings
     */
    static void render(GuiGraphics graphics, Font font, int x, int y, int width, int bottom, TargetPageModel model,
            LockTracker locks, long tick, AccessibilityConfig accessibility) {
        TargetPageModel.Readings readings = model.readings();
        int heading = ConsoleAccent.TACTICAL.headingArgb();
        if (model.status().target().isPresent() && model.status().targetHeld()) {
            Component label = TacticalConsolePanel.componentOf(
                    ConsoleText.of(OverlayKeys.TAG_LABEL_SELECTED, model.status().target().get().value()));
            ConsoleChrome.text(graphics, font, ConsoleTypography.HEADING, label, x, y, heading);
            int after = x + font.width(label) + 6;
            small(graphics, font, readings.relation(), after, y, x + width - after, accessibility);
        } else {
            // No target, or one the report no longer holds: the read-out's own first line says which.
            Component first = TacticalConsolePanel.componentOf(model.status().lines().get(0));
            ConsoleChrome.text(graphics, font, ConsoleTypography.HEADING, ConsoleChrome.fit(font, first, width), x, y,
                    heading);
        }
        y += ROW + 4;
        boolean contact = model.contact().isPresent();
        if (model.status().target().isPresent()) {
            // The lock: one large word, its progress or quality to the right of its label, and the bar under it.
            if (readings.lockDetail().isPresent()) {
                TacticalReading detail = readings.lockDetail().get();
                Component text = TacticalConsolePanel.componentOf(detail.text());
                graphics.drawString(font, text, x + width - font.width(text), y, colour(detail, accessibility), false);
            }
            y = big(graphics, font, TargetPageModel.Keys.LABEL_LOCK, readings.lock(), x, y, width, accessibility);
            int fill = readings.lockBarPermille().orElse(0) * (width - 4) / 1000;
            HoloChrome.bar(graphics, x + 2, y, width - 4, 3, fill, colour(readings.lock(), accessibility));
            y += 8;
        }
        if (contact) {
            int halfWidth = (width - 6) / 2;
            int rangeBottom = big(graphics, font, TargetPageModel.Keys.LABEL_RANGE, readings.range(), x, y, halfWidth,
                    accessibility);
            int closingBottom = big(graphics, font, readings.closingLabelKey(), readings.closing(), x + halfWidth + 6,
                    y, halfWidth, accessibility);
            y = Math.max(rangeBottom, closingBottom) + 4;
            y = line(graphics, font, TargetPageModel.Keys.LABEL_SHIELDS, readings.shield().reading(), x, y, width,
                    accessibility);
            if (readings.shield().faces().isPresent()) {
                TacticalReading faces = readings.shield().faces().get();
                if (faces instanceof TacticalReading.Known) {
                    small(graphics, font, faces, x + 6, y, width - 6, accessibility);
                    y += ROW;
                }
            }
            y = line(graphics, font, TargetPageModel.Keys.LABEL_HULL, readings.hull().reading(), x, y, width,
                    accessibility);
            y = damage(graphics, font, readings.damage(), x, y, width, accessibility);
        }
        // The full read-out, secondary: under a rule, small and dim, then this seat's locks while they fit whole.
        y += 3;
        HoloChrome.rule(graphics, x, y, width, heading & 0xFFFFFF);
        y += 4;
        int dim = ConsolePalette.textArgb(ConsoleTypography.UNIT);
        for (ConsoleText text : model.status().lines()) {
            if (y + ROW > bottom) {
                return;
            }
            graphics.drawString(font, ConsoleChrome.fit(font, TacticalConsolePanel.componentOf(text), width), x, y,
                    dim, false);
            y += ROW;
        }
        y += 2;
        int index = 0;
        TacticalConsoleSurface surface = new TacticalConsoleSurface(graphics, font);
        for (; index < locks.size(); index++) {
            LockTracker.Track track = locks.track(index);
            int room = bottom - y - (index + 1 < locks.size() ? ROW : 0);
            if (LockIndicatorLayout.rowHeight(track.readout()) > room) {
                break;
            }
            y += surface.lockRow(x, y, track, tick, accessibility);
        }
        if (index < locks.size() && y + ROW <= bottom) {
            graphics.drawString(font, Component.translatable(TacticalConsolePanel.MORE_ROWS_KEY, locks.size() - index),
                    x, y, dim, false);
        }
    }

    /** A small label over a large value; the value drops to the ordinary size when it would not fit. */
    private static int big(GuiGraphics graphics, Font font, String labelKey, TacticalReading reading, int x, int y,
            int width, AccessibilityConfig accessibility) {
        graphics.drawString(font, Component.translatable(labelKey), x, y, ConsolePalette.textArgb(
                ConsoleTypography.LABEL), false);
        y += LABEL_ROW;
        Component value = TacticalConsolePanel.componentOf(reading.text());
        int argb = colour(reading, accessibility);
        if (font.width(value) * 2 <= width) {
            graphics.pose().pushPose();
            graphics.pose().translate(x, y, 0.0f);
            graphics.pose().scale(2.0f, 2.0f, 1.0f);
            HoloChrome.glowText(graphics, font, value, 0, 0, argb);
            graphics.pose().popPose();
        } else {
            graphics.drawString(font, ConsoleChrome.fit(font, value, width), x, y + 4, argb, false);
        }
        return y + BIG_ROW;
    }

    /** A label and its value on one row. */
    private static int line(GuiGraphics graphics, Font font, String labelKey, TacticalReading reading, int x, int y,
            int width, AccessibilityConfig accessibility) {
        Component label = Component.translatable(labelKey);
        graphics.drawString(font, label, x, y, ConsolePalette.textArgb(ConsoleTypography.LABEL), false);
        int after = x + Math.max(font.width(label) + 6, 46);
        small(graphics, font, reading, after, y, x + width - after, accessibility);
        return y + ROW;
    }

    /**
     * What the scan resolved of the target's damage: the known counts on one row, or, when none is known, one
     * UNKNOWN with its reason rather than three.
     */
    private static int damage(GuiGraphics graphics, Font font, TargetPageModel.Damage damage, int x, int y,
            int width, AccessibilityConfig accessibility) {
        if (!damage.anyKnown()) {
            return line(graphics, font, TargetPageModel.Keys.LABEL_DAMAGE, damage.weakPoints(), x, y, width,
                    accessibility);
        }
        List<TacticalReading> known = new ArrayList<>();
        for (TacticalReading reading : List.of(damage.weakPoints(), damage.mounts(), damage.subsystems())) {
            if (reading instanceof TacticalReading.Known) {
                known.add(reading);
            }
        }
        Component label = Component.translatable(TargetPageModel.Keys.LABEL_DAMAGE);
        graphics.drawString(font, label, x, y, ConsolePalette.textArgb(ConsoleTypography.LABEL), false);
        int after = x + Math.max(font.width(label) + 6, 46);
        for (TacticalReading reading : known) {
            small(graphics, font, reading, after, y, x + width - after, accessibility);
            y += ROW;
        }
        return y;
    }

    private static void small(GuiGraphics graphics, Font font, TacticalReading reading, int x, int y, int width,
            AccessibilityConfig accessibility) {
        graphics.drawString(font, ConsoleChrome.fit(font, TacticalConsolePanel.valueOf(reading, accessibility),
                Math.max(0, width)), x, y, colour(reading, accessibility), false);
    }

    private static int colour(TacticalReading reading, AccessibilityConfig accessibility) {
        return reading.state() == ConsoleState.NORMAL
                ? ConsolePalette.textArgb(ConsoleTypography.VALUE)
                : ConsolePalette.stateArgb(reading.state(), accessibility);
    }
}
