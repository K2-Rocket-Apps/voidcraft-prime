package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.sensor.LockIndicator;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsoleAccent;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleSpacing;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.lock.LockIndicatorLayout;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.tactical.ConsoleText;
import dev.voidcraft.client.tactical.TacticalConsoleView;
import dev.voidcraft.client.tactical.TacticalReading;
import dev.voidcraft.client.tactical.TacticalSection;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.network.chat.Component;

/**
 * Everything the Tactical console draws, as one call that needs no menu, no player, and no
 * {@code GuiGraphics}.
 *
 * <p><b>Issue #162's layout.</b> The console answers an operator's questions in the order they ask
 * them. The ship's condition and the Tactical slice of its alerts run across the top, because what
 * is going wrong must never be below the fold. The left column is the target — what am I shooting
 * at, how well do I know it, do I hold a lock, what are its shields, and what is jamming me — with
 * the designation controls under it. The right column is the ship — what can I shoot with, what
 * ordnance is left, what is my point defense doing, and what is protecting me — with each section's
 * command beside its heading. Every section has a fixed box, so nothing moves when a value changes
 * and nothing ever needs scrolling: a section with more rows than its box draws what fits and says
 * how many it could not show.
 *
 * <p>The whole panel fits {@link #WIDTH} by {@link #HEIGHT} scaled pixels, which is inside the
 * 480 by 270 GUI a 1080p display auto-selects.
 *
 * <p>What is drawn is decided entirely by {@code TacticalConsolePresentation}; this class only
 * places it. Colour comes from {@link ConsolePalette} and the shared {@link ConsoleAccent}, and no
 * colour is declared here. When the viewer asks for text alternatives, every value whose state is
 * not {@link ConsoleState#NORMAL} carries its state's cue in front of it, so a state is never
 * conveyed by hue alone.
 *
 * <p>The designated contact's lock is drawn by the one shared {@link LockIndicator}, through
 * {@link Surface#lockRow}, from the same {@link LockTracker} the corner HUD reads — Issue #163's
 * rule that the two surfaces cannot disagree about a lock.
 */
public final class TacticalConsolePanel {

    /** The panel's width in scaled pixels. */
    public static final int WIDTH = 470;

    /** The panel's height in scaled pixels. */
    public static final int HEIGHT = 240;

    /** The key for the line a console with no ship shows. */
    public static final String NO_SIGNAL_KEY = "voidcraft.viewport.no_signal";

    /** The key for a section's overflow count. */
    public static final String MORE_ROWS_KEY = "voidcraft.console.more_rows";

    static final int PAD = ConsoleSpacing.COMPACT_PADDING;
    static final int ROW = ConsoleSpacing.COMPACT_ROW_HEIGHT;
    static final int HEAD = ConsoleSpacing.HEADING_ROW_HEIGHT;
    static final int SECTION_GAP = 4;
    static final int COLUMN_GUTTER = 8;
    static final int COLUMN_WIDTH = (WIDTH - 2 * PAD - COLUMN_GUTTER) / 2;
    static final int LEFT_X = PAD;
    static final int RIGHT_X = PAD + COLUMN_WIDTH + COLUMN_GUTTER;
    static final int TITLE_Y = PAD;
    static final int ALERT_LINE_Y = TITLE_Y + HEAD;
    static final int COLUMNS_TOP = ALERT_LINE_Y + ROW + SECTION_GAP;
    static final int CELL_GAP = 8;
    static final int WRAP_INDENT = 8;

    /** The height a small inline command button takes: one heading row. */
    public static final int BUTTON_HEIGHT = HEAD;

    /** One own-shield region's row, tall enough for its two overcharge buttons. */
    static final int REGION_ROW = 12;

    /** Width of one overcharge preset button. */
    public static final int REGION_BUTTON_WIDTH = 16;

    /** Room the lock indicator needs: its ring row and two detail lines. */
    static final int LOCK_CONTENT = LockIndicatorLayout.ROW_HEIGHT + 2 * LockIndicatorLayout.DETAIL_HEIGHT;

    /** Every section's fixed box, in the order it is drawn. */
    static final List<Box> BOXES = boxes();

    private TacticalConsolePanel() {
    }

    /**
     * What the panel draws onto.
     *
     * <p>Four calls: its own chrome, a line of text, the width a line of text would take, and a lock
     * row — which it does not draw itself, because {@link LockIndicator} does.
     */
    public interface Surface {

        /**
         * Draws the panel's background and its accent border.
         *
         * @param left the panel's left edge
         * @param top the panel's top edge
         * @param width the panel's width
         * @param height the panel's height
         * @param accentArgb the console's steady accent colour
         * @param shipAlertOrdinal the ship's alert level, which the border follows
         */
        void panel(int left, int top, int width, int height, int accentArgb, int shipAlertOrdinal);

        /**
         * Draws one line of text.
         *
         * @param role what the line is for, which decides its shadow
         * @param text the line
         * @param x the left edge
         * @param y the top edge
         * @param colorArgb the colour
         */
        void text(ConsoleTypography role, Component text, int x, int y, int colorArgb);

        /**
         * How wide a line of text would be drawn.
         *
         * @param text the line
         * @return its width in scaled pixels
         */
        int width(Component text);

        /**
         * Draws one lock row with the shared lock indicator.
         *
         * @param x the row's left edge
         * @param y the row's top edge
         * @param track the lock to draw
         * @param clientTick the client tick, for the pulse
         * @param config the viewer's accessibility settings
         * @return the height the row used
         */
        int lockRow(int x, int y, LockTracker.Track track, long clientTick, AccessibilityConfig config);
    }

    /**
     * One section's fixed place on the panel.
     *
     * @param id the section
     * @param x the left edge, relative to the panel
     * @param y the heading's top edge, relative to the panel
     * @param width the content width
     * @param contentHeight the height below the heading the section may use
     * @param rowHeight the pitch of its rows
     */
    record Box(TacticalSection.Id id, int x, int y, int width, int contentHeight, int rowHeight) {

        int contentTop() {
            return y + HEAD;
        }

        int bottom() {
            return contentTop() + contentHeight;
        }

        int rows() {
            return contentHeight / rowHeight;
        }
    }

    /**
     * A command button's place, relative to the panel's top-left corner.
     *
     * @param x the left edge
     * @param y the top edge
     * @param width the width
     */
    public record Slot(int x, int y, int width) {
    }

    private static List<Box> boxes() {
        int left = COLUMNS_TOP;
        Box target = new Box(TacticalSection.Id.TARGET, LEFT_X, left, COLUMN_WIDTH, 5 * ROW, ROW);
        Box lock = new Box(TacticalSection.Id.LOCK, LEFT_X, target.bottom() + SECTION_GAP, COLUMN_WIDTH,
                LOCK_CONTENT, ROW);
        Box targetShields = new Box(TacticalSection.Id.TARGET_SHIELDS, LEFT_X, lock.bottom() + SECTION_GAP,
                COLUMN_WIDTH, 2 * ROW, ROW);
        Box ewar = new Box(TacticalSection.Id.EWAR, LEFT_X, targetShields.bottom() + SECTION_GAP,
                COLUMN_WIDTH, ROW, ROW);
        int right = COLUMNS_TOP;
        Box weapons = new Box(TacticalSection.Id.WEAPONS, RIGHT_X, right, COLUMN_WIDTH, 3 * ROW, ROW);
        Box ordnance = new Box(TacticalSection.Id.ORDNANCE, RIGHT_X, weapons.bottom() + SECTION_GAP,
                COLUMN_WIDTH, 2 * ROW, ROW);
        Box pointDefense = new Box(TacticalSection.Id.POINT_DEFENSE, RIGHT_X, ordnance.bottom() + SECTION_GAP,
                COLUMN_WIDTH, 2 * ROW, ROW);
        Box ownShields = new Box(TacticalSection.Id.OWN_SHIELDS, RIGHT_X, pointDefense.bottom() + SECTION_GAP,
                COLUMN_WIDTH - regionButtonsWidth(), ShieldRegion.values().length * REGION_ROW, REGION_ROW);
        return List.of(target, lock, targetShields, ewar, weapons, ordnance, pointDefense, ownShields);
    }

    static Box box(TacticalSection.Id id) {
        return BOXES.stream().filter(box -> box.id() == id).findFirst()
                .orElseThrow(() -> new IllegalArgumentException(id.name()));
    }

    private static int regionButtonsWidth() {
        return 2 * REGION_BUTTON_WIDTH + 2;
    }

    // --------------------------------------------------------------------------- command slots

    /** @return the primary weapon's fire button, beside the Weapons heading */
    public static Slot fireSlot() {
        return headingSlot(TacticalSection.Id.WEAPONS, 44);
    }

    /** @return the primary launcher's launch button, beside the Ordnance heading */
    public static Slot launchSlot() {
        return headingSlot(TacticalSection.Id.ORDNANCE, 44);
    }

    /**
     * @param index 0 for off, 1 for auto, 2 for manual
     * @return one point-defense mode button, beside the Point Defense heading
     */
    public static Slot pointDefenseSlot(int index) {
        Box box = box(TacticalSection.Id.POINT_DEFENSE);
        int width = 30;
        int x = RIGHT_X + COLUMN_WIDTH - 3 * width - 4 + index * (width + 2);
        return new Slot(x, box.y(), width);
    }

    /**
     * @param region the shield region
     * @param boost false for the nominal preset, true for the boost preset
     * @return that region's overcharge preset button, at the end of its row
     */
    public static Slot overchargeSlot(ShieldRegion region, boolean boost) {
        Box box = box(TacticalSection.Id.OWN_SHIELDS);
        int x = RIGHT_X + COLUMN_WIDTH - regionButtonsWidth() + (boost ? REGION_BUTTON_WIDTH + 2 : 0);
        return new Slot(x, box.contentTop() + region.ordinal() * REGION_ROW, REGION_BUTTON_WIDTH);
    }

    /** @return the next-target designation button, under the left column */
    public static Slot designateSlot() {
        return new Slot(LEFT_X, designationRowY(), 80);
    }

    /** @return the release-target button, beside it */
    public static Slot releaseSlot() {
        return new Slot(LEFT_X + 84, designationRowY(), 60);
    }

    private static int designationRowY() {
        return box(TacticalSection.Id.EWAR).bottom() + SECTION_GAP;
    }

    private static Slot headingSlot(TacticalSection.Id id, int width) {
        Box box = box(id);
        return new Slot(box.x() + COLUMN_WIDTH - width, box.y(), width);
    }

    // ---------------------------------------------------------------------------------- render

    /**
     * Draws the whole panel.
     *
     * @param surface what to draw onto
     * @param left the panel's left edge
     * @param top the panel's top edge
     * @param title the panel's heading
     * @param present whether this console is bound to a ship at all
     * @param shipAlertOrdinal the ship's alert level, for the border
     * @param view everything the console shows, already decided
     * @param locks this seat's lock tracker, which the designated lock is drawn from
     * @param clientTick the client tick the animation runs on
     * @param config the viewer's accessibility settings
     */
    public static void render(
            Surface surface,
            int left,
            int top,
            Component title,
            boolean present,
            int shipAlertOrdinal,
            TacticalConsoleView view,
            LockTracker locks,
            long clientTick,
            AccessibilityConfig config) {
        Objects.requireNonNull(surface, "surface");
        Objects.requireNonNull(view, "view");
        Objects.requireNonNull(locks, "locks");
        Objects.requireNonNull(config, "config");
        surface.panel(left, top, WIDTH, HEIGHT, ConsoleAccent.TACTICAL.borderArgb(), present ? shipAlertOrdinal : 0);
        surface.text(ConsoleTypography.HEADING, title, left + LEFT_X, top + TITLE_Y,
                ConsoleAccent.TACTICAL.headingArgb());
        if (!present) {
            surface.text(ConsoleTypography.VALUE, Component.translatable(NO_SIGNAL_KEY),
                    left + LEFT_X, top + COLUMNS_TOP, ConsolePalette.stateArgb(ConsoleState.DISABLED, config));
            return;
        }
        drawAlerts(surface, left, top, surface.width(title), view.section(TacticalSection.Id.ALERTS), config);
        for (Box box : BOXES) {
            TacticalSection section = view.section(box.id());
            surface.text(ConsoleTypography.LABEL, Component.translatable(section.id().titleKey()),
                    left + box.x(), top + box.y() + 2, ConsoleAccent.TACTICAL.headingArgb());
            if (box.id() == TacticalSection.Id.LOCK) {
                drawLock(surface, left, top, box, section, view, locks, clientTick, config);
            } else {
                drawLines(surface, left + box.x(), top + box.contentTop(), box, section.lines(),
                        section.hidden(), config);
            }
        }
    }

    /**
     * The alert band: the ship's condition on the title row, and the Tactical alerts under it,
     * flowing across the full width.
     */
    private static void drawAlerts(
            Surface surface, int left, int top, int titleWidth, TacticalSection alerts, AccessibilityConfig config) {
        List<TacticalSection.Line> lines = alerts.lines();
        int conditionX = left + LEFT_X + titleWidth + 2 * CELL_GAP;
        drawCell(surface, conditionX, top + TITLE_Y, lines.get(0).cells().get(0), config);
        int x = left + LEFT_X;
        int limit = left + WIDTH - PAD;
        int y = top + ALERT_LINE_Y;
        int shown = 0;
        for (int index = 1; index < lines.size(); index++) {
            TacticalSection.Cell cell = lines.get(index).cells().get(0);
            int width = cellWidth(surface, cell, config);
            int remaining = lines.size() - 1 - index;
            int reserve = remaining > 0 ? moreWidth(surface, remaining) + CELL_GAP : 0;
            if (x + width + reserve > limit) {
                break;
            }
            drawCell(surface, x, y, cell, config);
            x += width + CELL_GAP;
            shown++;
        }
        int hidden = lines.size() - 1 - shown;
        if (hidden > 0) {
            surface.text(ConsoleTypography.UNIT, Component.translatable(MORE_ROWS_KEY, hidden), x, y,
                    ConsolePalette.textArgb(ConsoleTypography.UNIT));
        }
    }

    /**
     * The lock section: the designated lock drawn by the shared indicator when the seat holds one,
     * and the section's own lines otherwise; any count of other locks goes on the last row.
     */
    private static void drawLock(
            Surface surface,
            int left,
            int top,
            Box box,
            TacticalSection section,
            TacticalConsoleView view,
            LockTracker locks,
            long clientTick,
            AccessibilityConfig config) {
        Optional<LockTracker.Track> track = view.targetLock().flatMap(lock -> trackOf(locks, lock.contact()));
        List<TacticalSection.Line> lines = section.lines();
        TacticalSection.Line last = lines.get(lines.size() - 1);
        boolean othersLine = last.cells().get(0).label().key().equals("voidcraft.tactical.lock.others");
        if (track.isEmpty()) {
            drawLines(surface, left + box.x(), top + box.contentTop(), box, lines, section.hidden(), config);
            return;
        }
        surface.lockRow(left + box.x(), top + box.contentTop(), track.get(), clientTick, config);
        if (othersLine) {
            drawCell(surface, left + box.x(), top + box.bottom() - ROW, last.cells().get(0), config);
        }
    }

    private static Optional<LockTracker.Track> trackOf(LockTracker locks, ContactToken contact) {
        for (int index = 0; index < locks.size(); index++) {
            if (locks.track(index).readout().contact().equals(contact)) {
                return Optional.of(locks.track(index));
            }
        }
        return Optional.empty();
    }

    /**
     * Draws as many whole lines as the box holds, wrapping a line's cells onto following rows when
     * they do not fit side by side, and reports what did not fit rather than dropping it in silence.
     */
    private static void drawLines(
            Surface surface,
            int x,
            int y,
            Box box,
            List<TacticalSection.Line> lines,
            int alreadyHidden,
            AccessibilityConfig config) {
        int rows = box.rows();
        List<List<List<TacticalSection.Cell>>> wrapped = new ArrayList<>();
        int needed = 0;
        for (TacticalSection.Line line : lines) {
            List<List<TacticalSection.Cell>> split = wrap(surface, box.width(), line.cells(), config);
            wrapped.add(split);
            needed += split.size();
        }
        // Everything fits: draw it all. Otherwise keep the last row for the count of what did not.
        int budget = needed <= rows && alreadyHidden == 0 ? rows : rows - 1;
        int used = 0;
        int drawn = 0;
        for (List<List<TacticalSection.Cell>> split : wrapped) {
            if (used + split.size() > budget) {
                break;
            }
            for (int row = 0; row < split.size(); row++) {
                int cellX = x + (row == 0 ? 0 : WRAP_INDENT);
                for (TacticalSection.Cell cell : split.get(row)) {
                    cellX += drawCell(surface, cellX, y + used * box.rowHeight(), cell, config) + CELL_GAP;
                }
                used++;
            }
            drawn++;
        }
        int hidden = lines.size() - drawn + alreadyHidden;
        if (hidden > 0 && used < rows) {
            surface.text(ConsoleTypography.UNIT, Component.translatable(MORE_ROWS_KEY, hidden),
                    x, y + used * box.rowHeight(), ConsolePalette.textArgb(ConsoleTypography.UNIT));
        }
    }

    /** Splits one line's cells into rows no wider than the box, never splitting a cell. */
    static List<List<TacticalSection.Cell>> wrap(
            Surface surface, int width, List<TacticalSection.Cell> cells, AccessibilityConfig config) {
        List<List<TacticalSection.Cell>> rows = new ArrayList<>();
        List<TacticalSection.Cell> current = new ArrayList<>();
        int used = 0;
        for (TacticalSection.Cell cell : cells) {
            int cellWidth = cellWidth(surface, cell, config);
            int indent = rows.isEmpty() ? 0 : WRAP_INDENT;
            int needed = current.isEmpty() ? indent + cellWidth : used + CELL_GAP + cellWidth;
            if (!current.isEmpty() && needed > width) {
                rows.add(current);
                current = new ArrayList<>();
                used = WRAP_INDENT + cellWidth;
            } else {
                used = needed;
            }
            current.add(cell);
        }
        rows.add(current);
        return rows;
    }

    /** Draws one label and its value; returns the width used. */
    static int drawCell(Surface surface, int x, int y, TacticalSection.Cell cell, AccessibilityConfig config) {
        Component label = componentOf(cell.label());
        surface.text(ConsoleTypography.LABEL, label, x, y, ConsolePalette.textArgb(ConsoleTypography.LABEL));
        int valueX = x + surface.width(label) + ConsoleSpacing.GUTTER;
        Component value = valueOf(cell.value(), config);
        surface.text(ConsoleTypography.VALUE, value, valueX, y, ConsolePalette.stateArgb(cell.value().state(), config));
        return valueX + surface.width(value) - x;
    }

    static int cellWidth(Surface surface, TacticalSection.Cell cell, AccessibilityConfig config) {
        return surface.width(componentOf(cell.label())) + ConsoleSpacing.GUTTER
                + surface.width(valueOf(cell.value(), config));
    }

    private static int moreWidth(Surface surface, int hidden) {
        return surface.width(Component.translatable(MORE_ROWS_KEY, hidden));
    }

    /**
     * A value as drawn: with its state's cue in front when the viewer asked for text alternatives and
     * the state is anything but normal, so no state is carried by colour alone.
     */
    static Component valueOf(TacticalReading reading, AccessibilityConfig config) {
        Component value = componentOf(reading.text());
        if (config.textAlternatives() && reading.state() != ConsoleState.NORMAL) {
            return Component.translatable(ConsolePalette.cueKey(reading.state())).copy().append(" ").append(value);
        }
        return value;
    }

    /**
     * The one conversion from a decided {@link ConsoleText} to something a surface draws: a
     * translatable component whose nested texts are translated in turn.
     */
    static Component componentOf(ConsoleText text) {
        Object[] args = new Object[text.args().size()];
        for (int index = 0; index < args.length; index++) {
            Object arg = text.args().get(index);
            args[index] = arg instanceof ConsoleText nested ? componentOf(nested) : arg;
        }
        return Component.translatable(text.key(), args);
    }
}
