package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.sensor.LockIndicator;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsoleAccent;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleSpacing;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.lock.LockIndicatorLayout;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.tactical.FireFeedbackPresentation;
import dev.voidcraft.client.tactical.TacticalConsoleView;
import dev.voidcraft.client.tactical.TacticalPage;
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
 * ordnance is left, what is my point defense doing, and what is protecting me. Every section has a
 * fixed box, so nothing moves when a value changes and nothing ever needs scrolling: a list with
 * more rows than its box draws what fits and says how many it could not show.
 *
 * <p>The whole panel fits {@link #WIDTH} by {@link #HEIGHT} scaled pixels, which is inside the
 * 480 by 270 GUI a 1080p display auto-selects. No line ever wraps: each is one row, and text that
 * does not fit its place is cut short with an ellipsis, so a row never moves another and a button
 * beside a row always commands that row. Weapons, ordnance and own shields are tables whose column
 * headings share the section's heading row; the commands for them sit on one bar under the right
 * column. The ship's shield colour (ADR-0063 D13) is a whole-ship setting rather than a row of any
 * section, so its control sits at the right end of the title row, where the ship's condition also
 * reads, and the condition is cut short before it rather than under it.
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
    public static final int WIDTH = 476;

    /** The panel's height in scaled pixels. */
    public static final int HEIGHT = 266;

    /** The key for the line a console with no ship shows. */
    public static final String NO_SIGNAL_KEY = "voidcraft.viewport.no_signal";

    /** The key for a section's overflow count. */
    public static final String MORE_ROWS_KEY = "voidcraft.console.more_rows";

    /** The key for the count of other locks, drawn on the lock section's heading row. */
    public static final String OTHER_LOCKS_KEY = "voidcraft.tactical.lock.others_heading";

    /** The presentation's label for that count, which the panel moves to the heading row. */
    static final String OTHER_LOCKS_LABEL = "voidcraft.tactical.lock.others";

    static final int PAD = ConsoleSpacing.COMPACT_PADDING;
    static final int ROW = ConsoleSpacing.COMPACT_ROW_HEIGHT;
    static final int HEAD = ConsoleSpacing.HEADING_ROW_HEIGHT;
    static final int SECTION_GAP = 3;
    static final int COLUMN_GUTTER = 8;
    static final int COLUMN_WIDTH = (WIDTH - 2 * PAD - COLUMN_GUTTER) / 2;
    static final int LEFT_X = PAD;
    static final int RIGHT_X = PAD + COLUMN_WIDTH + COLUMN_GUTTER;
    static final int TITLE_Y = PAD;
    static final int ALERT_LINE_Y = TITLE_Y + HEAD;
    static final int COLUMNS_TOP = ALERT_LINE_Y + ROW + SECTION_GAP;
    static final int CELL_GAP = 8;

    /** The height a small inline command button takes: one heading row. */
    public static final int BUTTON_HEIGHT = HEAD;

    /** One own-shield region's row, tall enough for its two overcharge buttons. */
    static final int REGION_ROW = 12;

    /** Width of one overcharge preset button. */
    public static final int REGION_BUTTON_WIDTH = 16;

    /**
     * Width of the shield colour control: room for its widest label, {@code Shields: UNKNOWN ▸}, with
     * the button's own margins, even measured at a full six pixels a character.
     */
    public static final int SHIELD_COLOUR_BUTTON_WIDTH = 86;

    /** Room the lock indicator needs: its ring row and two detail lines. */
    static final int LOCK_CONTENT = LockIndicatorLayout.ROW_HEIGHT + 2 * LockIndicatorLayout.DETAIL_HEIGHT;

    /** Mount tables: the row's name, its status, then one column per further reading. */
    static final int[] MOUNT_COLUMNS = {0, 44, 112, 176};

    /** Own-shield table: region, charge, feed, overcharge target; the preset buttons follow. */
    static final int[] REGION_COLUMNS = {0, 44, 90, 146};

    /** Weapon rows the weapons table shows before it counts the rest as {@code +N more}. */
    static final int WEAPON_ROWS = 3;

    /** The gap between the weapons table and the firing-feedback line under it. */
    static final int FEEDBACK_GAP = 1;

    /** Every section's fixed box, in the order it is drawn. */
    static final List<Box> BOXES = boxes();

    private TacticalConsolePanel() {
    }

    /**
     * What the panel draws onto.
     *
     * <p>Five calls: its own chrome, a line of text, the width a line of text would take, the same
     * text cut to a width, and a lock row — which it does not draw itself, because
     * {@link LockIndicator} does.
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
         * Draws what a section stands on: its band, and a rule under its heading. Nothing unless the surface
         * draws sections.
         *
         * @param x the section's left edge
         * @param y its top edge, where its heading row starts
         * @param width its width
         * @param height its height, heading row included
         * @param accentArgb the console's accent
         */
        default void section(int x, int y, int width, int height, int accentArgb) {
        }

        /**
         * How wide a line of text would be drawn.
         *
         * @param text the line
         * @return its width in scaled pixels
         */
        int width(Component text);

        /**
         * The text cut to fit a width, ending in an ellipsis when anything was cut.
         *
         * @param text the line
         * @param maxWidth the width it must fit
         * @return the text unchanged when it fits, otherwise a shortened copy no wider than
         *     {@code maxWidth}
         */
        Component clip(Component text, int maxWidth);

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
     * <p>A box with {@code columns} is a table: each line is one row, its first cell's label names
     * the row, its first cell's value is the row's status, and every further cell's value sits under
     * a column headed, on the heading row, by that cell's label. A box without columns is a list of
     * lines, each one row, its cells side by side. Either way a line is one row and never wraps —
     * text that does not fit its space is cut short — so a row is always where its box says it is,
     * and a button beside a row always commands that row.
     *
     * @param id the section
     * @param x the left edge, relative to the panel
     * @param y the heading's top edge, relative to the panel
     * @param width the content width
     * @param rows how many rows the content holds
     * @param rowHeight the pitch of its rows
     * @param columns table column offsets, empty for a list
     */
    record Box(TacticalSection.Id id, int x, int y, int width, int rows, int rowHeight, int[] columns) {

        int contentTop() {
            return y + HEAD;
        }

        int bottom() {
            return contentTop() + rows * rowHeight;
        }

        boolean table() {
            return columns.length > 0;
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
        int[] list = {};
        Box target = new Box(TacticalSection.Id.TARGET, LEFT_X, COLUMNS_TOP, COLUMN_WIDTH, 6, ROW, list);
        Box lock = new Box(TacticalSection.Id.LOCK, LEFT_X, target.bottom() + SECTION_GAP, COLUMN_WIDTH,
                LOCK_CONTENT / ROW + 1, ROW, list);
        Box targetShields = new Box(TacticalSection.Id.TARGET_SHIELDS, LEFT_X, lock.bottom() + SECTION_GAP,
                COLUMN_WIDTH, 4, ROW, list);
        Box ewar = new Box(TacticalSection.Id.EWAR, LEFT_X, targetShields.bottom() + SECTION_GAP,
                COLUMN_WIDTH, 1, ROW, list);
        // Three weapon rows, not four: the fourth row's height is the firing-feedback line under the
        // table (ADR-0067), which a gunner needs on every press and a fourth mount only on some hulls.
        Box weapons = new Box(TacticalSection.Id.WEAPONS, RIGHT_X, COLUMNS_TOP, COLUMN_WIDTH, WEAPON_ROWS, ROW,
                MOUNT_COLUMNS);
        Box ordnance = new Box(TacticalSection.Id.ORDNANCE, RIGHT_X, weapons.bottom() + FEEDBACK_GAP + ROW
                + SECTION_GAP, COLUMN_WIDTH, 2, ROW, MOUNT_COLUMNS);
        Box pointDefense = new Box(TacticalSection.Id.POINT_DEFENSE, RIGHT_X, ordnance.bottom() + SECTION_GAP,
                COLUMN_WIDTH, 2, ROW, list);
        Box ownShields = new Box(TacticalSection.Id.OWN_SHIELDS, RIGHT_X, pointDefense.bottom() + SECTION_GAP,
                COLUMN_WIDTH - regionButtonsWidth() - 2, ShieldRegion.values().length, REGION_ROW, REGION_COLUMNS);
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

    /*
     * The command bar fills the right column exactly: 46 + 13 + 18 + 56 + 13 + 20 + 26 + 22 wide with a
     * two-pixel gap between keys is 228, the column's width. Each key is as wide as its widest label
     * needs in Minecraft's own font plus the button's two-pixel inset either side (the sixteenth fire key's
     * label is 42 pixels, the launch key's 52, point defence's automatic mode 22; a Unifont glyph such as
     * the cycle key's arrow is at most 9): a label wider than that scrolls inside its button, which is how
     * the launch key lost its first letter at 50 pixels wide. TacticalConsolePanelTest measures every label
     * against its key with the glyph widths of the shipped ascii.png.
     */

    /** @return the selected weapon's fire button ({@code Fire W1}), first on the right column's command bar */
    public static Slot fireSlot() {
        return new Slot(RIGHT_X, commandBarY(), 46);
    }

    /** @return the button that selects the next weapon for the fire button, beside it */
    public static Slot weaponCycleSlot() {
        return new Slot(RIGHT_X + 48, commandBarY(), 13);
    }

    /** @return the button that fires every ready weapon, beside that */
    public static Slot fireAllSlot() {
        return new Slot(RIGHT_X + 63, commandBarY(), 18);
    }

    /** @return the selected launcher's launch button ({@code Launch L1}) */
    public static Slot launchSlot() {
        return new Slot(RIGHT_X + 83, commandBarY(), 56);
    }

    /** @return the button that selects the next launcher for the launch button, beside it */
    public static Slot launcherCycleSlot() {
        return new Slot(RIGHT_X + 141, commandBarY(), 13);
    }

    /**
     * @param index 0 for off, 1 for auto, 2 for manual
     * @return one point-defense mode button, after the launch controls
     */
    public static Slot pointDefenseSlot(int index) {
        int[] offsets = {156, 178, 206};
        int[] widths = {20, 26, 22};
        return new Slot(RIGHT_X + offsets[index], commandBarY(), widths[index]);
    }

    /**
     * Where the firing-feedback line is drawn: one row under the weapons table, across the column.
     *
     * @return its place, relative to the panel; {@code width} is the line's full width
     */
    public static Slot feedbackSlot() {
        return new Slot(RIGHT_X, box(TacticalSection.Id.WEAPONS).bottom() + FEEDBACK_GAP, COLUMN_WIDTH);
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

    /**
     * The shield colour control (ADR-0063 D13): the right end of the title row. The title row is one
     * heading row tall, the same height as every command button, and nothing else is drawn there
     * but the title and the ship's condition, which {@link #render} stops short of this slot.
     *
     * @return the shield colour button's slot
     */
    public static Slot shieldColourSlot() {
        return new Slot(WIDTH - PAD - SHIELD_COLOUR_BUTTON_WIDTH, TITLE_Y, SHIELD_COLOUR_BUTTON_WIDTH);
    }

    /** One page tab's width on the title row (ADR-0119): the widest page name, drawn whole. */
    public static final int TAB_WIDTH = 46;

    /**
     * One page's tab (ADR-0119), in {@code TacticalPage} order, at the right end of the alert band under the
     * title row, whose alerts stop short of the first tab. The tabs replace the one view selector that stepped
     * through the pages, so any page is one press.
     *
     * @param index the page's place among {@link TacticalPage#TABBED}, which is its ordinal
     * @return its slot, relative to the panel's top-left corner
     */
    public static Slot tabSlot(int index) {
        int count = TacticalPage.TABBED.size();
        return new Slot(WIDTH - PAD - (count - index) * (TAB_WIDTH + 2) + 2, ALERT_LINE_Y, TAB_WIDTH);
    }

    /** The ENGAGE ALL key's width: its longer label drawn whole in the client's own font (ADR-0087). */
    public static final int ENGAGE_BUTTON_WIDTH = 72;

    /**
     * ENGAGE ALL, or DISENGAGE while it runs (ADR-0087): on the title row, just left of the shield colour
     * control, so it is on every page and above the plot. The ship's condition stops short of it.
     *
     * @return the ENGAGE ALL key's slot
     */
    public static Slot engageSlot() {
        return new Slot(shieldColourSlot().x() - CELL_GAP / 2 - ENGAGE_BUTTON_WIDTH, TITLE_Y, ENGAGE_BUTTON_WIDTH);
    }

    /** The shield ON/OFF key's width: its longer label, {@code SHD OFF}, drawn whole in the client's own font. */
    public static final int SHIELD_POWER_BUTTON_WIDTH = 44;

    /**
     * The shield ON/OFF key: at the right end of the Own shields heading row, beside the overcharge keys it
     * belongs with. The title row has no room left for it, since the ship's condition needs the rest.
     *
     * @return the shield ON/OFF key's slot
     */
    public static Slot shieldPowerSlot() {
        return new Slot(RIGHT_X + COLUMN_WIDTH - SHIELD_POWER_BUTTON_WIDTH,
                box(TacticalSection.Id.OWN_SHIELDS).y(), SHIELD_POWER_BUTTON_WIDTH);
    }


    /**
     * ENGAGE ALL's line at the head of the alert band (ADR-0087): what the automation is doing, or why it
     * last stood down, in words, and the state they are drawn in. Words carry it, never colour alone.
     *
     * @param text the line
     * @param state how it is coloured
     */
    public record EngageLine(Component text, ConsoleState state) {

        public EngageLine {
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(state, "state");
        }
    }

    /** @return the next-target designation button, under the left column */
    public static Slot designateSlot() {
        return new Slot(LEFT_X, designationRowY(), 64);
    }

    /** @return the release-target button, beside it */
    public static Slot releaseSlot() {
        return new Slot(LEFT_X + 68, designationRowY(), 48);
    }

    /**
     * The view selector (Issue #272, ADR-0071): the one key that steps what shows over the section boxes
     * through {@code TacticalPage}'s pages — Sections, Issue #164's tactical plot, the weapon banks — and
     * names the page a press shows next. Every page's name is drawn whole in it, and so is the text cue an
     * engaged tractor beam adds to it (Issue #276, tractor T4), which is why it is the widest key on the row.
     *
     * @return the view selector's slot
     */
    public static Slot plotSlot() {
        return new Slot(LEFT_X + 120, designationRowY(), 70);
    }

    /** @return the button that turns the plot's legend to its next page, shown only in plot view */
    public static Slot plotPageSlot() {
        return new Slot(LEFT_X + 194, designationRowY(), COLUMN_WIDTH - 194);
    }

    /**
     * The button that swaps the whole panel for Issue #216's conformal overlay over the world, and back.
     *
     * <p>It shares {@link #plotPageSlot}'s place on purpose: the page button exists only while the plot
     * view is open, and the view button only while it is closed, so the two are never shown together
     * and the designation row needs no fifth place.
     *
     * @return the view button's slot
     */
    public static Slot viewSlot() {
        return plotPageSlot();
    }

    /**
     * Where the plot view draws: over every section box, from the top of the columns to the bottom of
     * the lowest one, so no section shows through it. The title, the alert band, the designation
     * buttons and the command bar stay where they are and keep working while the crew reads the plot:
     * the buttons are drawn over the view, and the plot's own content ends above every one of them.
     *
     * @return the region, relative to the panel's top-left corner
     */
    public static PlotRegion plotRegion() {
        int bottom = BOXES.stream().mapToInt(Box::bottom).max().orElse(COLUMNS_TOP);
        return new PlotRegion(LEFT_X, COLUMNS_TOP, WIDTH - 2 * PAD, bottom - COLUMNS_TOP);
    }

    /**
     * The plot view's region.
     *
     * @param x the left edge, relative to the panel
     * @param y the top edge, relative to the panel
     * @param width the width
     * @param height the height
     */
    public record PlotRegion(int x, int y, int width, int height) {
    }

    private static int designationRowY() {
        return box(TacticalSection.Id.EWAR).bottom() + SECTION_GAP;
    }

    // ------------------------------------------------------------------------------- the View's foot

    /** One line of the Tactical View's read-out, in GUI pixels. */
    public static final int VIEW_LINE = 11;

    /** The clear gap between the View's command row and the read-out over it. */
    public static final int VIEW_ROW_GAP = 3;

    /** The read-out's backing reaches this far above its first line, and below its last line's cell. */
    static final int VIEW_READOUT_PAD = 3;

    /** The clear space under the View's command row, at the foot of the screen. */
    static final int VIEW_BOTTOM_MARGIN = 4;

    /**
     * The command keys the Tactical View keeps (ADR-0078): the designation row's four — Next target,
     * Release, the zoom in the plot key's place, and the View key itself — and the command bar's fire and
     * launch keys. In the View they share one row, each at its panel column: the designation row ends
     * left of the right column, where the command bar starts, so the two never meet.
     *
     * @return their slots, left to right
     */
    public static List<Slot> viewRowSlots() {
        return List.of(designateSlot(), releaseSlot(), plotSlot(), viewSlot(), fireSlot(), weaponCycleSlot(),
                fireAllSlot(), launchSlot(), launcherCycleSlot());
    }

    /**
     * Where the Tactical View's own controls sit at the foot of the screen (ADR-0078). The panel is hidden,
     * and its keys used to stay at their panel rows while the read-out grew up from the bottom of the
     * screen and ran under them: the first live capture of a lock showed the designation keys across the
     * read-out's first line. Instead the keys the View keeps share one row at the very foot of the screen,
     * and the read-out stands on that row, growing upward as it gains lines. So no read-out line is ever
     * under a key, and the row never moves as lines come and go — Next target and ZOOM each add lines, and
     * a key that jumped from under the pointer would lose the next press. The ship's alert strip stands on
     * the read-out, and every word the overlay draws stays above both.
     *
     * @param guiHeight the scaled screen height
     * @param lines the lines the read-out has
     * @return the layout
     */
    public static ViewFoot viewFoot(int guiHeight, int lines) {
        int rowY = guiHeight - VIEW_BOTTOM_MARGIN - BUTTON_HEIGHT;
        int readoutBottom = rowY - VIEW_ROW_GAP;
        int firstLineY = readoutBottom - VIEW_READOUT_PAD - Math.max(0, lines) * VIEW_LINE;
        return new ViewFoot(rowY, firstLineY - VIEW_READOUT_PAD, firstLineY, readoutBottom);
    }

    /**
     * The Tactical View's foot, in GUI pixels from the top of the screen.
     *
     * @param rowY the command row's top edge; its keys are {@link #BUTTON_HEIGHT} tall
     * @param readoutTop the top edge of the read-out's backing, which the alert strip stands on
     * @param firstLineY the read-out's first line
     * @param readoutBottom the bottom edge of the read-out's backing
     */
    public record ViewFoot(int rowY, int readoutTop, int firstLineY, int readoutBottom) {
    }

    private static int commandBarY() {
        return box(TacticalSection.Id.OWN_SHIELDS).bottom() + SECTION_GAP;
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
        render(surface, left, top, title, present, shipAlertOrdinal, view, locks, clientTick, config, true);
    }

    /**
     * Draws the panel, with or without its section boxes.
     *
     * <p>A page that covers the sections (the plot, Banks, Tractor) draws over {@link #plotRegion},
     * so the boxes under it are not drawn at all. The Banks page's first live run showed the
     * designated lock's row (its name, state and strength) drawn over its bank rows although the
     * page covers that region; nothing a covering page hides is drawn under it now, so nothing of it
     * can show through.
     *
     * @param sections whether to draw the section boxes; false when the page covers them
     * @see #render(Surface, int, int, Component, boolean, int, TacticalConsoleView, LockTracker, long,
     *     AccessibilityConfig)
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
            AccessibilityConfig config,
            boolean sections) {
        render(surface, left, top, title, present, shipAlertOrdinal, view, locks, clientTick, config, sections,
                Optional.empty());
    }

    /**
     * Draws the panel, with ENGAGE ALL's line at the head of the alert band when there is one (ADR-0087).
     *
     * @param engage the line, empty when the ship's automation has never engaged
     * @see #render(Surface, int, int, Component, boolean, int, TacticalConsoleView, LockTracker, long,
     *     AccessibilityConfig, boolean)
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
            AccessibilityConfig config,
            boolean sections,
            Optional<EngageLine> engage) {
        Objects.requireNonNull(surface, "surface");
        Objects.requireNonNull(engage, "engage");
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
        drawAlerts(surface, left, top, surface.width(title), view.section(TacticalSection.Id.ALERTS), engage, config);
        if (!sections) {
            return;
        }
        for (Box box : BOXES) {
            TacticalSection section = view.section(box.id());
            Component heading = Component.translatable(section.id().titleKey());
            surface.section(left + box.x(), top + box.y(), box.width(), box.bottom() - box.y(),
                    ConsoleAccent.TACTICAL.borderArgb());
            surface.text(ConsoleTypography.LABEL, heading, left + box.x(), top + box.y() + 2,
                    ConsoleAccent.TACTICAL.headingArgb());
            if (box.id() == TacticalSection.Id.LOCK) {
                drawLock(surface, left, top, box, section, view, locks, clientTick, config);
            } else if (box.table() && tableShaped(section)) {
                drawTable(surface, left, top, box, surface.width(heading), section, config);
            } else {
                drawList(surface, left + box.x(), top + box.contentTop(), box, section.lines(), section.hidden(),
                        config);
            }
        }
    }

    /** A section reads as a table when its rows carry more than a single reading. */
    private static boolean tableShaped(TacticalSection section) {
        return section.lines().stream().allMatch(line -> line.cells().size() > 1);
    }

    /**
     * The alert band: the ship's condition on the title row, and the Tactical alerts under it,
     * across the full width.
     */
    private static void drawAlerts(Surface surface, int left, int top, int titleWidth, TacticalSection alerts,
            Optional<EngageLine> engage, AccessibilityConfig config) {
        List<TacticalSection.Line> lines = alerts.lines();
        int conditionX = left + LEFT_X + titleWidth + 2 * CELL_GAP;
        // The condition shares the title row with the ENGAGE ALL key and the shield colour control, and
        // ends before the first of them.
        int conditionRoom = left + engageSlot().x() - CELL_GAP - conditionX;
        if (conditionRoom > 0) {
            drawCell(surface, conditionX, top + TITLE_Y, conditionRoom, lines.get(0).cells().get(0), config);
        }
        int x = left + LEFT_X;
        // The page tabs stand at the band's right end (ADR-0119); the alerts stop short of them.
        int limit = left + tabSlot(0).x() - CELL_GAP;
        int y = top + ALERT_LINE_Y;
        if (engage.isPresent()) {
            // ADR-0087: what the automation is doing leads the band, so it is the first thing read.
            EngageLine line = engage.orElseThrow();
            // Cut short at the page tabs: a long end reason must not run under them.
            Component text = surface.clip(line.text(), limit - x);
            surface.text(ConsoleTypography.VALUE, text, x, y, ConsolePalette.stateArgb(line.state(), config));
            x += surface.width(text) + 2 * CELL_GAP;
        }
        int shown = 0;
        for (int index = 1; index < lines.size(); index++) {
            TacticalSection.Cell cell = lines.get(index).cells().get(0);
            int width = cellWidth(surface, cell, config);
            int remaining = lines.size() - 1 - index;
            int reserve = remaining > 0 ? moreWidth(surface, remaining) + CELL_GAP : 0;
            if (x + width + reserve > limit) {
                break;
            }
            drawCell(surface, x, y, width, cell, config);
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
     * and the section's own lines otherwise. Other locks are counted on the heading row, so the
     * count can never land on the indicator's own detail lines.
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
        List<TacticalSection.Line> lines = new ArrayList<>();
        for (TacticalSection.Line line : section.lines()) {
            TacticalSection.Cell first = line.cells().get(0);
            if (first.label().key().equals(OTHER_LOCKS_LABEL)) {
                Component count = componentOf(ConsoleText.of(OTHER_LOCKS_KEY, first.value().text().args().get(0)));
                surface.text(ConsoleTypography.UNIT, count, left + box.x() + box.width() - surface.width(count),
                        top + box.y() + 2, ConsolePalette.textArgb(ConsoleTypography.UNIT));
            } else {
                lines.add(line);
            }
        }
        Optional<LockTracker.Track> track = view.targetLock().flatMap(lock -> trackOf(locks, lock.contact()));
        if (track.isPresent()) {
            surface.lockRow(left + box.x(), top + box.contentTop(), track.get(), clientTick, config);
        } else {
            drawList(surface, left + box.x(), top + box.contentTop(), box, lines, 0, config);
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
     * Draws a list: one line per row, cells side by side, cut short where the box ends. When there
     * are more lines than rows, the last row reports how many were not shown.
     */
    private static void drawList(
            Surface surface,
            int x,
            int y,
            Box box,
            List<TacticalSection.Line> lines,
            int alreadyHidden,
            AccessibilityConfig config) {
        int shown = rowsShown(box, lines.size(), alreadyHidden);
        for (int row = 0; row < shown; row++) {
            int cellX = x;
            int limit = x + box.width();
            for (TacticalSection.Cell cell : lines.get(row).cells()) {
                if (cellX >= limit) {
                    break;
                }
                cellX += drawCell(surface, cellX, y + row * box.rowHeight(), limit - cellX, cell, config) + CELL_GAP;
            }
        }
        drawOverflow(surface, x, y, box, lines.size() - shown + alreadyHidden, shown);
    }

    /**
     * Draws a table: each line one row, the first cell's label and value in the first two columns,
     * each further cell's value in its own column, and each further cell's label as the column's
     * heading, right of the section title.
     */
    private static void drawTable(
            Surface surface,
            int left,
            int top,
            Box box,
            int titleWidth,
            TacticalSection section,
            AccessibilityConfig config) {
        List<TacticalSection.Line> lines = section.lines();
        int x = left + box.x();
        int y = top + box.contentTop();
        List<TacticalSection.Cell> header = lines.get(0).cells();
        for (int cell = 1; cell < header.size() && cell + 1 < box.columns().length; cell++) {
            int columnX = x + box.columns()[cell + 1];
            if (columnX < x + titleWidth + CELL_GAP) {
                continue;
            }
            Component label = componentOf(header.get(cell).label());
            surface.text(ConsoleTypography.UNIT, surface.clip(label, columnWidth(box, cell + 1)), columnX,
                    top + box.y() + 2, ConsolePalette.textArgb(ConsoleTypography.UNIT));
        }
        int shown = rowsShown(box, lines.size(), section.hidden());
        for (int row = 0; row < shown; row++) {
            List<TacticalSection.Cell> cells = lines.get(row).cells();
            int rowY = y + row * box.rowHeight();
            Component name = componentOf(cells.get(0).label());
            surface.text(ConsoleTypography.LABEL, surface.clip(name, columnWidth(box, 0)), x, rowY,
                    ConsolePalette.textArgb(ConsoleTypography.LABEL));
            for (int index = 0; index < cells.size() && index + 1 < box.columns().length; index++) {
                TacticalReading value = cells.get(index).value();
                surface.text(ConsoleTypography.VALUE, surface.clip(valueOf(value, config), columnWidth(box, index + 1)),
                        x + box.columns()[index + 1], rowY, ConsolePalette.stateArgb(value.state(), config));
            }
        }
        drawOverflow(surface, x, y, box, lines.size() - shown + section.hidden(), shown);
    }

    private static int columnWidth(Box box, int column) {
        int end = column + 1 < box.columns().length ? box.columns()[column + 1] : box.width();
        return end - box.columns()[column] - 2;
    }

    /** How many lines fit, keeping the last row for the overflow count when not everything does. */
    private static int rowsShown(Box box, int lines, int alreadyHidden) {
        if (lines <= box.rows() && alreadyHidden == 0) {
            return lines;
        }
        return Math.min(lines, box.rows() - 1);
    }

    private static void drawOverflow(Surface surface, int x, int y, Box box, int hidden, int shown) {
        if (hidden > 0) {
            surface.text(ConsoleTypography.UNIT, Component.translatable(MORE_ROWS_KEY, hidden),
                    x, y + shown * box.rowHeight(), ConsolePalette.textArgb(ConsoleTypography.UNIT));
        }
    }

    /** Draws one label and its value within {@code maxWidth}; returns the width used. */
    static int drawCell(
            Surface surface, int x, int y, int maxWidth, TacticalSection.Cell cell, AccessibilityConfig config) {
        Component label = surface.clip(componentOf(cell.label()), maxWidth);
        surface.text(ConsoleTypography.LABEL, label, x, y, ConsolePalette.textArgb(ConsoleTypography.LABEL));
        int valueX = x + surface.width(label) + ConsoleSpacing.GUTTER;
        int room = x + maxWidth - valueX;
        if (room <= 0) {
            return surface.width(label);
        }
        Component value = surface.clip(valueOf(cell.value(), config), room);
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

    /** The key of the feedback line's label. */
    public static final String FEEDBACK_LABEL_KEY = "voidcraft.fire.label";

    /**
     * Draws the firing-feedback line (ADR-0067): the server's answer to the seat's last fire or
     * launch press, in its outcome's colour, with its age right-aligned. One row, never wrapped: the
     * answer is cut short before the age rather than pushing anything else.
     *
     * @param surface what to draw onto
     * @param left the panel's left edge
     * @param top the panel's top edge
     * @param line the decided line
     * @param config the viewer's accessibility settings
     */
    public static void renderFireFeedback(
            Surface surface, int left, int top, FireFeedbackPresentation.Line line, AccessibilityConfig config) {
        Objects.requireNonNull(surface, "surface");
        Objects.requireNonNull(line, "line");
        Objects.requireNonNull(config, "config");
        Slot slot = feedbackSlot();
        int x = left + slot.x();
        int y = top + slot.y();
        int limit = x + slot.width();
        Component label = Component.translatable(FEEDBACK_LABEL_KEY);
        surface.text(ConsoleTypography.LABEL, label, x, y, ConsoleAccent.TACTICAL.headingArgb());
        int valueX = x + surface.width(label) + ConsoleSpacing.GUTTER;
        if (line.age().isPresent()) {
            Component age = componentOf(line.age().get());
            int ageX = limit - surface.width(age);
            surface.text(ConsoleTypography.UNIT, age, ageX, y, ConsolePalette.textArgb(ConsoleTypography.UNIT));
            limit = ageX - CELL_GAP;
        }
        TacticalReading reading = TacticalReading.known(line.text(), line.state());
        Component value = surface.clip(valueOf(reading, config), Math.max(0, limit - valueX));
        surface.text(ConsoleTypography.VALUE, value, valueX, y, ConsolePalette.stateArgb(line.state(), config));
    }

    /**
     * A value as drawn: with its state's cue in front when the viewer asked for text alternatives and
     * the state is anything but normal, so no state is carried by colour alone.
     */
    public static Component valueOf(TacticalReading reading, AccessibilityConfig config) {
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
    public static Component componentOf(ConsoleText text) {
        Object[] args = new Object[text.args().size()];
        for (int index = 0; index < args.length; index++) {
            Object arg = text.args().get(index);
            args[index] = arg instanceof ConsoleText nested ? componentOf(nested) : arg;
        }
        return Component.translatable(text.key(), args);
    }
}
