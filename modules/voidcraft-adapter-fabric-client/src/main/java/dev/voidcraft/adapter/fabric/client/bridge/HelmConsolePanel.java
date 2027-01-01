package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.adapter.fabric.bridge.HelmNavKeys;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.AlertPalette;
import dev.voidcraft.client.bridge.ConsoleAccent;
import dev.voidcraft.client.bridge.ConsoleBar;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleSpacing;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.gamepad.Focus;
import dev.voidcraft.client.helm.HelmConsoleView;
import dev.voidcraft.client.helm.HelmNavView;
import dev.voidcraft.client.helm.ShipAttitude;
import dev.voidcraft.contract.station.ControlLeaseProjection;
import dev.voidcraft.model.power.PowerDistribution;
import dev.voidcraft.model.power.PowerFamily;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import net.minecraft.network.chat.Component;

/**
 * Everything the Helm console draws, as one call that needs no menu, no player, and no client —
 * only a {@link HelmConsoleView} and a {@link Surface} to draw it on — and every key's place.
 *
 * <p><b>Issue #283 layout.</b> Two columns in Tactical's 476×266 footprint, which fits a 1080p
 * screen at the default GUI scale. The left column is every reading, always drawn in the same
 * place: the flight instruments Issue #166 designed, plus altitude and vertical speed, the throttle
 * lever, the autopilot and Helm target, and (Issue #276) whether she is towing or held. The right
 * column holds the keys, on two pages the pilot switches between without a server round trip —
 * FLIGHT (the maneuver grid) and NAV (the waypoint keypad, the autopilot modes and the Helm target)
 * — above a throttle row and the emergency stop, which are on both pages because both are needed
 * whichever page is up.
 *
 * <p><b>Nothing overlaps.</b> The achieved-thrust and throttle bars sit on their own label's row,
 * to its right, rather than under it: under it, the bar's lower edge met the next row's capitals and
 * the Assists line read as drawn over the bar (the owner's report). {@code HelmConsolePanelTest}
 * audits every text line, bar and key against the others and against the panel with the client's
 * own font widths.
 */
public final class HelmConsolePanel {

    /** The panel's footprint: Tactical's, the largest that fits a 1080p screen at GUI scale 4. */
    public static final int PANEL_WIDTH = 476;
    public static final int PANEL_HEIGHT = 266;

    static final int PAD = ConsoleSpacing.COMPACT_PADDING;
    static final int ROW = ConsoleSpacing.COMPACT_ROW_HEIGHT;
    static final int COLUMN_GUTTER = 8;
    /** Each column's width. */
    public static final int COLUMN_WIDTH = (PANEL_WIDTH - 2 * PAD - COLUMN_GUTTER) / 2;
    /** The left (readings) column's offset from the panel's left edge. */
    public static final int LEFT_X = PAD;
    /** The right (keys) column's offset from the panel's left edge. */
    public static final int RIGHT_X = PAD + COLUMN_WIDTH + COLUMN_GUTTER;
    static final int HEADING_Y = PAD;
    static final int ROWS_TOP = HEADING_Y + ConsoleSpacing.HEADING_ROW_HEIGHT + 4;
    static final int SECTION_GAP = 6;
    /** Between the course rows and the flight instruments under them. */
    static final int INSTRUMENT_GAP = 6;
    /** Where a row's bar starts, from the column's left edge: clear of its label. */
    static final int BAR_OFFSET = 120;
    /** The throttle's row among the readings: its bar is the throttle slider (task #35). */
    static final int THROTTLE_ROW = 6;
    /** The slider thumb's width. */
    static final int THUMB_WIDTH = 3;

    /** A key's height, and the step from one row of keys to the next. */
    public static final int BUTTON_HEIGHT = 16;
    public static final int BUTTON_PITCH = 20;
    static final int GAP = 4;
    /** The page tabs. */
    public static final int TAB_HEIGHT = 14;
    public static final int TAB_WIDTH = 60;
    static final int PAGE_TOP = PAD + TAB_HEIGHT + 6;
    /** The emergency stop, across the whole keys column at the bottom. */
    static final int ESTOP_Y = PANEL_HEIGHT - PAD - BUTTON_HEIGHT;
    /** The throttle keys, above it. */
    static final int THROTTLE_KEYS_Y = ESTOP_Y - BUTTON_PITCH;
    /** The NAV page's waypoint display, above its keypad. */
    static final int KEYPAD_DISPLAY_Y = PAGE_TOP;
    static final int KEYPAD_TOP = KEYPAD_DISPLAY_Y + 4 * ROW + 2;
    static final int AUTOPILOT_KEYS_Y = KEYPAD_TOP + 4 * BUTTON_PITCH + 2;
    static final int TARGET_KEYS_Y = AUTOPILOT_KEYS_Y + BUTTON_PITCH;
    static final int CHAT_HINT_Y = TARGET_KEYS_Y + BUTTON_PITCH + 2;
    /** The FLIGHT page's power distribution (task #35, ADR-0098): its heading and BALANCE key, under attitude. */
    static final int POWER_TOP = PAGE_TOP + 4 * BUTTON_PITCH + 8;
    /** Its three rows, one per family: engines, shields, weapons. */
    static final int POWER_ROWS_TOP = POWER_TOP + BUTTON_PITCH + 2;
    static final int POWER_ROW_PITCH = 18;
    static final int POWER_PIP_HEIGHT = 12;
    /** Room for a row's name before its pips, and for its factor after them. */
    static final int POWER_LABEL_WIDTH = 34;
    static final int POWER_FACTOR_WIDTH = 40;
    static final int POWER_PIP_GAP = 2;
    static final int POWER_BALANCE_WIDTH = 70;
    /** How much wider than BALANCE the FINE HOVER key is, for its longer label. */
    static final int FINE_HOVER_EXTRA = 10;

    private HelmConsolePanel() {
    }

    /** The two pages of keys. */
    public enum Page {
        /** The maneuver grid. */
        FLIGHT,
        /** The waypoint keypad, autopilot modes and Helm target. */
        NAV
    }

    /**
     * One rectangle on the panel, relative to its top-left corner.
     *
     * @param x the left edge
     * @param y the top edge
     * @param width the width
     * @param height the height
     */
    public record Slot(int x, int y, int width, int height) {

        /** @return the right edge */
        public int right() {
            return x + width;
        }

        /** @return the bottom edge */
        public int bottom() {
            return y + height;
        }

        /**
         * @param other another slot
         * @return whether the two share any pixel
         */
        public boolean overlaps(Slot other) {
            return x < other.right() && other.x < right() && y < other.bottom() && other.y < bottom();
        }
    }

    /**
     * One key: the label it wears, the menu-button id it sends, and where it sits.
     *
     * @param translationKey the label's lang key
     * @param buttonId what a press sends
     * @param slot where it is
     */
    public record Placed(String translationKey, int buttonId, Slot slot) {
    }

    /**
     * Where a page tab sits.
     *
     * @param page the page
     * @return its slot
     */
    public static Slot tab(Page page) {
        return new Slot(RIGHT_X + page.ordinal() * (TAB_WIDTH + GAP), PAD, TAB_WIDTH, TAB_HEIGHT);
    }

    /**
     * The VIEW key beside the page tabs (task #34, ADR-0099): it puts the panel away for the flight view, as the
     * flight-view key does. It is this screen's own and sends nothing.
     *
     * @return its slot, relative to the panel's top-left corner
     */
    public static Slot viewTab() {
        return new Slot(RIGHT_X + Page.values().length * (TAB_WIDTH + GAP), PAD, TAB_WIDTH, TAB_HEIGHT);
    }

    /**
     * The NAV page's STAR MAP key (Issue #42, ADR-0169 D7), under the keypad's chat hint: it opens the Helm's star map
     * over the console. It is this screen's own and sends no menu button.
     *
     * @return its slot, relative to the panel's top-left corner
     */
    public static Slot starMapKey() {
        return new Slot(RIGHT_X, CHAT_HINT_Y + ROW + 1, COLUMN_WIDTH, BUTTON_HEIGHT);
    }

    /**
     * The keys drawn on one page, besides the common ones.
     *
     * @param page the page
     * @return the keys
     */
    public static List<Placed> pageKeys(Page page) {
        return page == Page.FLIGHT ? flightKeys() : navKeys();
    }

    /**
     * The keys on both pages: the throttle row and the emergency stop.
     *
     * @return the keys
     */
    public static List<Placed> commonKeys() {
        List<Placed> keys = new ArrayList<>();
        int width4 = columns(4);
        List<HelmNavKeys.Key> throttle = List.of(HelmNavKeys.THROTTLE_DOWN_TEN, HelmNavKeys.THROTTLE_DOWN_ONE,
                HelmNavKeys.THROTTLE_UP_ONE, HelmNavKeys.THROTTLE_UP_TEN);
        for (int index = 0; index < throttle.size(); index++) {
            keys.add(new Placed(throttle.get(index).translationKey(), throttle.get(index).buttonId(),
                    new Slot(RIGHT_X + index * (width4 + GAP), THROTTLE_KEYS_Y, width4, BUTTON_HEIGHT)));
        }
        keys.add(new Placed(HelmManeuvers.EMERGENCY_STOP.translationKey(), HelmManeuvers.EMERGENCY_STOP.buttonId(),
                new Slot(RIGHT_X, ESTOP_Y, COLUMN_WIDTH, BUTTON_HEIGHT)));
        return List.copyOf(keys);
    }

    private static List<Placed> flightKeys() {
        List<Placed> keys = new ArrayList<>();
        int width3 = columns(3);
        HelmManeuvers.Key[][] grid = {
            {HelmManeuvers.PORT, HelmManeuvers.FORWARD, HelmManeuvers.STARBOARD},
            {HelmManeuvers.YAW_LEFT, HelmManeuvers.BACK, HelmManeuvers.YAW_RIGHT},
            {HelmManeuvers.UP, HelmManeuvers.ALL_STOP, HelmManeuvers.DOWN},
        };
        for (int row = 0; row < grid.length; row++) {
            for (int column = 0; column < grid[row].length; column++) {
                HelmManeuvers.Key key = grid[row][column];
                keys.add(new Placed(key.translationKey(), key.buttonId(), new Slot(
                        RIGHT_X + column * (width3 + GAP), PAGE_TOP + row * BUTTON_PITCH, width3, BUTTON_HEIGHT)));
            }
        }
        int width4 = columns(4);
        List<HelmManeuvers.Key> attitude = List.of(HelmManeuvers.PITCH_UP, HelmManeuvers.PITCH_DOWN,
                HelmManeuvers.ROLL_LEFT, HelmManeuvers.ROLL_RIGHT);
        for (int index = 0; index < attitude.size(); index++) {
            keys.add(new Placed(attitude.get(index).translationKey(), attitude.get(index).buttonId(), new Slot(
                    RIGHT_X + index * (width4 + GAP), PAGE_TOP + 3 * BUTTON_PITCH, width4, BUTTON_HEIGHT)));
        }
        keys.add(new Placed("voidcraft.helm.power.balance", HelmNavKeys.POWER_BALANCE, new Slot(
                RIGHT_X + COLUMN_WIDTH - POWER_BALANCE_WIDTH, POWER_TOP, POWER_BALANCE_WIDTH, BUTTON_HEIGHT)));
        // ADR-0064 Amendment 1: beside BALANCE, under the attitude keys, on the page whose Up and Down it changes.
        keys.add(new Placed(HelmNavKeys.FINE_HOVER.translationKey(), HelmNavKeys.FINE_HOVER.buttonId(), new Slot(
                RIGHT_X + COLUMN_WIDTH - 2 * POWER_BALANCE_WIDTH - GAP - FINE_HOVER_EXTRA, POWER_TOP,
                POWER_BALANCE_WIDTH + FINE_HOVER_EXTRA, BUTTON_HEIGHT)));
        return List.copyOf(keys);
    }

    private static List<Placed> navKeys() {
        List<Placed> keys = new ArrayList<>();
        int width5 = columns(5);
        List<HelmNavKeys.Key> digits = HelmNavKeys.digits();
        HelmNavKeys.Key[][] pad = {
            {HelmNavKeys.AXIS_X, HelmNavKeys.AXIS_Y, HelmNavKeys.AXIS_Z, HelmNavKeys.SIGN, HelmNavKeys.BACKSPACE},
            {digits.get(7), digits.get(8), digits.get(9), digits.get(0), HelmNavKeys.CLEAR},
            {digits.get(4), digits.get(5), digits.get(6)},
            {digits.get(1), digits.get(2), digits.get(3)},
        };
        for (int row = 0; row < pad.length; row++) {
            for (int column = 0; column < pad[row].length; column++) {
                HelmNavKeys.Key key = pad[row][column];
                keys.add(new Placed(key.translationKey(), key.buttonId(), new Slot(
                        RIGHT_X + column * (width5 + GAP), KEYPAD_TOP + row * BUTTON_PITCH, width5, BUTTON_HEIGHT)));
            }
        }
        int wide = 2 * width5 + GAP;
        keys.add(new Placed(HelmNavKeys.MARK.translationKey(), HelmNavKeys.MARK.buttonId(), new Slot(
                RIGHT_X + 3 * (width5 + GAP), KEYPAD_TOP + 2 * BUTTON_PITCH, wide, BUTTON_HEIGHT)));
        keys.add(new Placed(HelmNavKeys.GO.translationKey(), HelmNavKeys.GO.buttonId(), new Slot(
                RIGHT_X + 3 * (width5 + GAP), KEYPAD_TOP + 3 * BUTTON_PITCH, wide, BUTTON_HEIGHT)));
        List<HelmNavKeys.Key> modes = List.of(HelmNavKeys.HOLD, HelmNavKeys.APPROACH, HelmNavKeys.FOLLOW,
                HelmNavKeys.CRUISE, HelmNavKeys.OFF);
        // Five keys in the width of five, each as wide as its label needs: APPROACH is the longest word on
        // the page and HOLD the shortest, so the row gives one what the other does not use (ADR-0091).
        int[] extra = {-9, 11, 2, -2, -2};
        int x = RIGHT_X;
        for (int index = 0; index < modes.size(); index++) {
            int width = width5 + extra[index];
            keys.add(new Placed(modes.get(index).translationKey(), modes.get(index).buttonId(),
                    new Slot(x, AUTOPILOT_KEYS_Y, width, BUTTON_HEIGHT)));
            x += width + GAP;
        }
        int width2 = columns(2);
        keys.add(new Placed(HelmNavKeys.NEXT_TARGET.translationKey(), HelmNavKeys.NEXT_TARGET.buttonId(),
                new Slot(RIGHT_X, TARGET_KEYS_Y, width2, BUTTON_HEIGHT)));
        keys.add(new Placed(HelmNavKeys.CLEAR_TARGET.translationKey(), HelmNavKeys.CLEAR_TARGET.buttonId(),
                new Slot(RIGHT_X + width2 + GAP, TARGET_KEYS_Y, width2, BUTTON_HEIGHT)));
        return List.copyOf(keys);
    }

    private static int columns(int count) {
        return (COLUMN_WIDTH - (count - 1) * GAP) / count;
    }

    /**
     * Draws the whole console: panel chrome, heading, every reading, and the page's own text.
     *
     * @param surface where to draw
     * @param left the panel's left edge
     * @param top the panel's top edge
     * @param heading the console's own title, already localized
     * @param view what to show
     * @param page which page of keys is up
     * @param config the viewer's accessibility settings
     */
    public static void render(
            Surface surface, int left, int top, Component heading, HelmConsoleView view, Page page,
            AccessibilityConfig config) {
        render(surface, left, top, heading, view, page, config, OptionalInt.empty(), PowerDistribution.BALANCED);
    }

    /**
     * Draws the panel, with the throttle bar showing where a drag along it would set the lever.
     *
     * @param surface where to draw
     * @param left the panel's left edge
     * @param top the panel's top edge
     * @param heading the console's title
     * @param view what to show
     * @param page which page of keys is up
     * @param config the accessibility switches
     * @param throttlePreview a slider drag in progress, in thousandths; empty when none
     * @param power the Helm's power distribution, drawn on the FLIGHT page
     */
    public static void render(
            Surface surface, int left, int top, Component heading, HelmConsoleView view, Page page,
            AccessibilityConfig config, OptionalInt throttlePreview, PowerDistribution power) {
        Objects.requireNonNull(surface, "surface");
        Objects.requireNonNull(heading, "heading");
        Objects.requireNonNull(view, "view");
        Objects.requireNonNull(page, "page");
        Objects.requireNonNull(config, "config");
        surface.panel(left, top, PANEL_WIDTH, PANEL_HEIGHT, ConsoleAccent.HELM.borderArgb(), view.shipAlertOrdinal());
        int x = left + LEFT_X;
        line(surface, ConsoleTypography.HEADING, heading, x, top + HEADING_Y, ConsoleAccent.HELM.headingArgb());

        if (!view.present()) {
            line(surface, ConsoleTypography.VALUE, Component.translatable("voidcraft.viewport.no_signal"),
                    x, top + ROWS_TOP, ConsolePalette.stateArgb(ConsoleState.DISABLED, config));
            return;
        }

        // The readings in five groups, each on a band of its own: who holds her and how the stick is answered,
        // where she is going, what the engines give, what helps or hinders them, and the course.
        int accent = ConsoleAccent.HELM.borderArgb();
        int[] groupRows = {3, 3, 3, 4};
        int groupTop = top + ROWS_TOP;
        for (int rows : groupRows) {
            surface.group(x, groupTop - 1, COLUMN_WIDTH, rows * ROW, accent);
            groupTop += rows * ROW;
        }
        surface.group(x, groupTop + SECTION_GAP - 1, COLUMN_WIDTH, 5 * ROW, accent);
        // Under the course: her heading on a compass tape and her pitch and roll on an attitude ball.
        int instrumentsTop = groupTop + SECTION_GAP + 5 * ROW + INSTRUMENT_GAP;
        surface.instruments(x, instrumentsTop, COLUMN_WIDTH, top + PANEL_HEIGHT - PAD - instrumentsTop,
                view.attitude(), accent);

        HelmNavView nav = view.nav();
        int y = top + ROWS_TOP;
        drawControl(surface, x, y, view);
        y += ROW;
        drawStatus(surface, x, y, view, config);
        y += ROW;
        drawFault(surface, x, y, view, config);
        y += ROW;
        drawSpeed(surface, x, y, view);
        y += ROW;
        labelled(surface, ConsoleTypography.VALUE, "voidcraft.helm.altitude", componentOf(nav.altitudeText()), x, y,
                ConsolePalette.textArgb(ConsoleTypography.VALUE), true);
        y += ROW;
        drawAttitude(surface, x, y, view, config);
        y += ROW;
        drawThrottle(surface, x, y, nav, config, throttlePreview);
        y += ROW;
        drawThrustCommanded(surface, x, y, view);
        y += ROW;
        drawThrustAchieved(surface, x, y, view, config);
        y += ROW;
        drawAssists(surface, x, y, view);
        y += ROW;
        drawExclusions(surface, x, y, view, config);
        y += ROW;
        drawDegraded(surface, x, y, view, config);
        y += ROW;
        drawShipCondition(surface, x, y, view, config);
        y += ROW + SECTION_GAP;
        labelled(surface, ConsoleTypography.VALUE, "voidcraft.helm.autopilot", componentOf(nav.autopilotText()), x, y,
                ConsolePalette.stateArgb(nav.autopilotState(), config), false);
        y += ROW;
        labelled(surface, ConsoleTypography.LABEL, "voidcraft.helm.destination", componentOf(nav.destinationText()),
                x, y, ConsolePalette.textArgb(ConsoleTypography.LABEL), true);
        y += ROW;
        labelled(surface, ConsoleTypography.LABEL, "voidcraft.helm.route", componentOf(nav.routeText()), x, y,
                ConsolePalette.textArgb(ConsoleTypography.LABEL), true);
        y += ROW;
        labelled(surface, ConsoleTypography.VALUE, "voidcraft.helm.target", componentOf(nav.targetText()), x, y,
                ConsolePalette.stateArgb(nav.targetState(), config), false);
        y += ROW;
        labelled(surface, ConsoleTypography.VALUE, "voidcraft.helm.tow", componentOf(nav.towText()), x, y,
                ConsolePalette.stateArgb(nav.towState(), config), false);

        if (page == Page.NAV) {
            drawKeypad(surface, left + RIGHT_X, top, nav, config);
        } else {
            drawPower(surface, left, top, power, config);
        }
    }

    /**
     * Where each left-column reading row starts, relative to the panel's top, which the layout
     * audit checks every drawn reading against.
     *
     * @return the rows' top edges, in drawing order
     */
    static List<Integer> readingRows() {
        List<Integer> rows = new ArrayList<>();
        int y = ROWS_TOP;
        for (int row = 0; row < 13; row++) {
            rows.add(y);
            y += ROW;
        }
        y += SECTION_GAP;
        for (int row = 0; row < 5; row++) {
            rows.add(y);
            y += ROW;
        }
        return List.copyOf(rows);
    }

    private static void drawKeypad(Surface surface, int x, int top, HelmNavView nav, AccessibilityConfig config) {
        line(surface, ConsoleTypography.LABEL, Component.translatable("voidcraft.helm.keypad.heading"), x,
                top + KEYPAD_DISPLAY_Y, ConsolePalette.textArgb(ConsoleTypography.LABEL));
        for (int axis = 0; axis < 3; axis++) {
            int color = axis == nav.keypadSelected()
                    ? ConsolePalette.stateArgb(ConsoleState.SELECTED, config)
                    : ConsolePalette.textArgb(ConsoleTypography.VALUE);
            line(surface, ConsoleTypography.VALUE, componentOf(nav.keypadLines().get(axis)), x,
                    top + KEYPAD_DISPLAY_Y + (axis + 1) * ROW, color);
        }
        line(surface, ConsoleTypography.UNIT, Component.translatable("voidcraft.helm.keypad.chat_hint"), x,
                top + CHAT_HINT_Y, ConsolePalette.textArgb(ConsoleTypography.UNIT));
    }

    private static void drawControl(Surface surface, int x, int y, HelmConsoleView view) {
        labelled(surface, ConsoleTypography.VALUE, "voidcraft.helm.token",
                controlValue(view.control(), view.tokenHeld()),
                x, y, ConsolePalette.textArgb(ConsoleTypography.VALUE), false);
    }

    private static void drawStatus(Surface surface, int x, int y, HelmConsoleView view, AccessibilityConfig config) {
        labelled(surface, ConsoleTypography.VALUE, "voidcraft.helm.status", componentOf(view.statusText()), x, y,
                ConsolePalette.stateArgb(view.statusState(), config), false);
    }

    /**
     * Why the last solve could not run, on its own row: in parentheses after the status (ADR-0051)
     * the shortest reason already ran past a 228-pixel column.
     */
    private static void drawFault(Surface surface, int x, int y, HelmConsoleView view, AccessibilityConfig config) {
        Component value = view.allocatorFaultText().map(HelmConsolePanel::componentOf)
                .orElseGet(() -> Component.translatable("voidcraft.helm.direction.none"));
        int color = view.allocatorFaultText().isPresent()
                ? ConsolePalette.stateArgb(ConsoleState.CRITICAL, config)
                : ConsolePalette.textArgb(ConsoleTypography.LABEL);
        labelled(surface, ConsoleTypography.LABEL, "voidcraft.helm.fault", value, x, y, color, false);
    }

    private static Component controlValue(Optional<ControlLeaseProjection> control, boolean tokenHeld) {
        if (control.isEmpty() || !control.get().present()) {
            return Component.translatable(tokenHeld ? "voidcraft.helm.token.held" : "voidcraft.helm.token.free");
        }
        ControlLeaseProjection lease = control.get();
        if (!lease.held()) {
            return Component.translatable("voidcraft.helm.token.free");
        }
        return lease.holderName()
                .map(name -> Component.translatable("voidcraft.helm.control.held_by", name))
                .orElseGet(() -> Component.translatable("voidcraft.helm.token.held"));
    }

    private static void drawSpeed(Surface surface, int x, int y, HelmConsoleView view) {
        Component value = Component.translatable("voidcraft.helm.speed_line",
                oneDecimal(view.speedMetresPerSecond()), componentOf(view.speedDirection()));
        labelled(surface, ConsoleTypography.VALUE, "voidcraft.helm.speed", value, x, y,
                ConsolePalette.textArgb(ConsoleTypography.VALUE), true);
    }

    private static void drawAttitude(Surface surface, int x, int y, HelmConsoleView view, AccessibilityConfig config) {
        Component value = view.attitude().map(HelmConsolePanel::attitudeLine)
                .orElseGet(() -> Component.translatable("voidcraft.helm.attitude.unavailable"));
        int color = view.attitude().isPresent()
                ? ConsolePalette.textArgb(ConsoleTypography.LABEL)
                : ConsolePalette.stateArgb(ConsoleState.STALE, config);
        labelled(surface, ConsoleTypography.LABEL, "voidcraft.helm.attitude", value, x, y, color, true);
    }

    static Component attitudeLine(ShipAttitude attitude) {
        return Component.translatable("voidcraft.helm.attitude_line",
                compassDegrees(attitude.headingDegrees()), Math.round(attitude.pitchDegrees()),
                Math.round(attitude.rollDegrees()));
    }

    /**
     * A heading as a compass reads it, in whole degrees: 359.6 is 0, never 360.
     *
     * @param degrees a heading in {@code [0, 360)}
     * @return {@code [0, 359]}
     */
    static long compassDegrees(double degrees) {
        return Math.round(degrees) % 360;
    }

    /**
     * The throttle row: the lever as a percentage, and its bar as a slider (task #35). While a drag is in
     * progress the bar and the reading show where the release will set it, marked with an arrow.
     */
    private static void drawThrottle(Surface surface, int x, int y, HelmNavView nav, AccessibilityConfig config,
            OptionalInt preview) {
        int permille = preview.orElse(nav.throttlePermille());
        Component value = preview.isPresent()
                ? Component.translatable("voidcraft.helm.throttle.dragging", permille / 10)
                : componentOf(nav.throttleText());
        labelled(surface, ConsoleTypography.VALUE, "voidcraft.helm.throttle", value, x, y,
                ConsolePalette.textArgb(ConsoleTypography.VALUE), false, BAR_OFFSET - GAP);
        bar(surface, x, y, permille, ConsolePalette.stateArgb(ConsoleState.SELECTED, config));
        Slot slider = throttleSlider();
        int thumbX = x - LEFT_X + slider.x()
                + ConsoleBar.filledWidth(slider.width() - THUMB_WIDTH, permille);
        surface.rect(thumbX, y + 1, THUMB_WIDTH, ROW - 2, ConsolePalette.textArgb(ConsoleTypography.VALUE));
    }

    /**
     * One power family's row of pips on the FLIGHT page, relative to the panel's top-left corner.
     *
     * @param family the family
     * @return the row: its name, its pips and its factor
     */
    public static Slot powerRow(PowerFamily family) {
        return new Slot(RIGHT_X, POWER_ROWS_TOP + family.ordinal() * POWER_ROW_PITCH, COLUMN_WIDTH, POWER_PIP_HEIGHT);
    }

    /**
     * One pip of a family's row: the first is pip 1, the last {@link PowerDistribution#MAX_PIPS}.
     *
     * @param family the family
     * @param pip which pip, 1 to 8
     * @return its slot
     */
    public static Slot powerPip(PowerFamily family, int pip) {
        Slot row = powerRow(family);
        int width = (COLUMN_WIDTH - POWER_LABEL_WIDTH - POWER_FACTOR_WIDTH - (PowerDistribution.MAX_PIPS - 1)
                * POWER_PIP_GAP) / PowerDistribution.MAX_PIPS;
        int x = row.x() + POWER_LABEL_WIDTH + (pip - 1) * (width + POWER_PIP_GAP);
        return new Slot(x, row.y(), width, row.height());
    }

    /**
     * What a click on the power rows asks for: the family whose pip it landed on, set to that many pips.
     *
     * @param xInPanel the click's x, relative to the panel's left edge
     * @param yInPanel the click's y, relative to the panel's top edge
     * @return the family and pips, at least {@link PowerDistribution#MIN_PIPS}; empty off every pip
     */
    public static Optional<HelmNavKeys.PowerSetting> powerAt(double xInPanel, double yInPanel) {
        for (PowerFamily family : PowerFamily.values()) {
            for (int pip = 1; pip <= PowerDistribution.MAX_PIPS; pip++) {
                Slot slot = powerPip(family, pip);
                if (xInPanel >= slot.x() && xInPanel < slot.right() + POWER_PIP_GAP && yInPanel >= slot.y()
                        && yInPanel < slot.bottom()) {
                    return Optional.of(new HelmNavKeys.PowerSetting(family, Math.max(PowerDistribution.MIN_PIPS, pip)));
                }
            }
        }
        return Optional.empty();
    }

    /** A power family's row name, each a whole key so the lang audit finds it. */
    private static String powerKey(PowerFamily family) {
        return switch (family) {
            case ENGINES -> "voidcraft.helm.power.engines";
            case SHIELDS -> "voidcraft.helm.power.shields";
            case WEAPONS -> "voidcraft.helm.power.weapons";
        };
    }

    /** The power section: a heading, and each family's pips, its share lit, and its factor (ADR-0098). */
    private static void drawPower(Surface surface, int left, int top, PowerDistribution power,
            AccessibilityConfig config) {
        line(surface, ConsoleTypography.LABEL, Component.translatable("voidcraft.helm.power.heading"),
                left + RIGHT_X, top + POWER_TOP + 4, ConsolePalette.textArgb(ConsoleTypography.LABEL));
        for (PowerFamily family : PowerFamily.values()) {
            Slot row = powerRow(family);
            int pips = power.pips(family);
            Component name = Component.translatable(powerKey(family));
            surface.text(ConsoleTypography.VALUE, name, left + row.x(), top + row.y() + 2,
                    ConsolePalette.textArgb(ConsoleTypography.VALUE));
            int lit = ConsolePalette.stateArgb(pips > PowerDistribution.BALANCED_PIPS ? ConsoleState.SELECTED
                    : pips < PowerDistribution.BALANCED_PIPS ? ConsoleState.WARNING : ConsoleState.NORMAL, config);
            for (int pip = 1; pip <= PowerDistribution.MAX_PIPS; pip++) {
                Slot slot = powerPip(family, pip);
                surface.pip(left + slot.x(), top + slot.y(), slot.width(), slot.height(), pip <= pips, lit);
            }
            Component factor = Component.translatable("voidcraft.helm.power.factor",
                    String.format(Locale.ROOT, "%.2f", power.factor(family)));
            surface.text(ConsoleTypography.VALUE, surface.clip(factor, POWER_FACTOR_WIDTH - 4),
                    left + row.right() - POWER_FACTOR_WIDTH + 4, top + row.y() + 2,
                    ConsolePalette.textArgb(ConsoleTypography.VALUE));
        }
    }

    /**
     * The throttle slider: the throttle bar's length, the throttle row's height, relative to the panel's top-left
     * corner. A press or drag inside it sets the lever.
     *
     * @return its slot
     */
    public static Slot throttleSlider() {
        return new Slot(LEFT_X + BAR_OFFSET, readingRows().get(THROTTLE_ROW), COLUMN_WIDTH - BAR_OFFSET, ROW);
    }

    /** Include each setting once. The first and second power pips both request the minimum allocation. */
    public static void instrumentControls(List<Focus> targets, int left, int top, Page page) {
        Slot slider = throttleSlider();
        for (int step = 0; step <= 20; ++step) {
            int x = slider.x() + Math.round(step * (slider.width() - 1) / 20f);
            targets.add(new Focus(left + x - 1, top + slider.y(), 3, slider.height()));
        }
        if (page == Page.FLIGHT) {
            for (PowerFamily family : PowerFamily.values()) {
                for (int i = PowerDistribution.MIN_PIPS; i <= PowerDistribution.MAX_PIPS; ++i) {
                    Slot pip = powerPip(family, i);
                    targets.add(new Focus(left + pip.x(), top + pip.y(), pip.width(), pip.height()));
                }
            }
        }
    }

    /**
     * The lever a point along the slider sets: its share of the slider's length, to the nearest 5 %.
     *
     * @param xInPanel the point's x, relative to the panel's left edge
     * @return the setting in thousandths, 0 to 1000
     */
    public static int throttleAt(double xInPanel) {
        Slot slider = throttleSlider();
        double share = (xInPanel - slider.x()) / (slider.width() - 1);
        int permille = (int) Math.round(Math.max(0.0, Math.min(1.0, share)) * 1000.0);
        return Math.round(permille / 50f) * 50;
    }

    private static void drawThrustCommanded(Surface surface, int x, int y, HelmConsoleView view) {
        Component value = Component.translatable("voidcraft.helm.thrust_line",
                componentOf(view.thrustText()), componentOf(view.thrustDirection()));
        labelled(surface, ConsoleTypography.LABEL, "voidcraft.helm.thrust", value, x, y,
                ConsolePalette.textArgb(ConsoleTypography.LABEL), true);
    }

    private static void drawThrustAchieved(
            Surface surface, int x, int y, HelmConsoleView view, AccessibilityConfig config) {
        int fillPermille = view.thrustAchievedPermille();
        ConsoleState state = ConsoleBar.stateFor(1000 - fillPermille, 150, 400);
        Component value = Component.translatable("voidcraft.console.permille_percent", fillPermille / 10);
        if (config.colorSafePalette() && state != ConsoleState.NORMAL) {
            value = value.copy().append(" ").append(Component.translatable(ConsolePalette.cueKey(state)));
        }
        labelled(surface, ConsoleTypography.LABEL, "voidcraft.helm.thrust_achieved", value, x, y,
                ConsolePalette.textArgb(ConsoleTypography.LABEL), false, BAR_OFFSET - GAP);
        bar(surface, x, y, fillPermille, ConsolePalette.stateArgb(state, config));
    }

    /** A bar on its label's own row, to the right of it: it cannot touch the next row. */
    private static void bar(Surface surface, int x, int y, int fillPermille, int fillArgb) {
        int barX = x + BAR_OFFSET;
        int barWidth = COLUMN_WIDTH - BAR_OFFSET;
        int barY = y + (ROW - ConsoleSpacing.BAR_HEIGHT) / 2 - 1;
        surface.bar(barX, barY, barWidth, ConsoleSpacing.BAR_HEIGHT, ConsoleBar.filledWidth(barWidth, fillPermille),
                fillArgb);
    }

    private static void drawAssists(Surface surface, int x, int y, HelmConsoleView view) {
        java.util.List<ConsoleText> labels = view.assistLabels();
        Component value = Component.translatable("voidcraft.helm.assists.none");
        if (!labels.isEmpty()) {
            net.minecraft.network.chat.MutableComponent joined = componentOf(labels.get(0)).copy();
            for (int index = 1; index < labels.size(); index++) {
                joined.append(" ").append(componentOf(labels.get(index)));
            }
            value = joined;
        }
        labelled(surface, ConsoleTypography.LABEL, "voidcraft.helm.assists", value, x, y,
                ConsolePalette.textArgb(ConsoleTypography.LABEL), false);
    }

    private static void drawExclusions(
            Surface surface, int x, int y, HelmConsoleView view, AccessibilityConfig config) {
        Component value;
        int color;
        if (view.exclusions().isEmpty()) {
            value = Component.translatable("voidcraft.helm.exclusion.none");
            color = ConsolePalette.textArgb(ConsoleTypography.LABEL);
        } else {
            value = null;
            for (HelmConsoleView.ExclusionRow row : view.exclusions()) {
                Component one = Component.translatable("voidcraft.helm.exclusion_row",
                        row.count(), componentOf(row.label()));
                value = value == null ? one : value.copy().append(", ").append(one);
            }
            color = ConsolePalette.stateArgb(ConsoleState.WARNING, config);
        }
        labelled(surface, ConsoleTypography.LABEL, "voidcraft.helm.excluded", value, x, y, color, false);
    }

    private static void drawDegraded(Surface surface, int x, int y, HelmConsoleView view, AccessibilityConfig config) {
        int color = view.degradedCount() > 0
                ? ConsolePalette.stateArgb(ConsoleState.WARNING, config)
                : ConsolePalette.textArgb(ConsoleTypography.LABEL);
        line(surface, ConsoleTypography.LABEL, Component.translatable("voidcraft.console.label_value",
                Component.translatable("voidcraft.helm.degraded"), view.degradedCount()), x, y, color);
    }

    private static void drawShipCondition(
            Surface surface, int x, int y, HelmConsoleView view, AccessibilityConfig config) {
        labelled(surface, ConsoleTypography.LABEL, "voidcraft.bridge.ship_condition",
                componentOf(view.shipConditionText()), x, y, AlertPalette.levelArgb(view.shipAlertOrdinal(), config),
                false);
    }

    private static void labelled(Surface surface, ConsoleTypography role, String labelKey, Component value,
            int x, int y, int color, boolean plain) {
        labelled(surface, role, labelKey, value, x, y, color, plain, COLUMN_WIDTH);
    }

    private static void labelled(Surface surface, ConsoleTypography role, String labelKey, Component value,
            int x, int y, int color, boolean plain, int width) {
        Component text = Component.translatable(
                plain ? "voidcraft.console.label_value_plain" : "voidcraft.console.label_value",
                Component.translatable(labelKey), value);
        surface.text(role, surface.clip(text, width), x, y, color);
    }

    private static void line(Surface surface, ConsoleTypography role, Component text, int x, int y, int color) {
        surface.text(role, surface.clip(text, COLUMN_WIDTH), x, y, color);
    }

    private static String oneDecimal(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    /**
     * A {@link ConsoleText} as a real {@code Component}, resolving nested arguments in turn.
     *
     * @param text the text
     * @return the component
     */
    static Component componentOf(ConsoleText text) {
        Object[] args = text.args().stream()
                .map(arg -> arg instanceof ConsoleText nested ? componentOf(nested) : arg)
                .toArray();
        return Component.translatable(text.key(), args);
    }

    /** What {@link #render} draws onto: a real {@code GuiGraphics}, or a fake for tests. */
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
         * Draws one filled rectangle: the one primitive a bar's track and fill are both built from.
         *
         * @param x the left edge
         * @param y the top edge
         * @param width the width
         * @param height the height
         * @param colorArgb the colour
         */
        void rect(int x, int y, int width, int height, int colorArgb);

        /**
         * Draws one bar: its track, and its fill from the left edge. Two {@link #rect}s unless the surface
         * draws bars its own way.
         *
         * @param x the left edge
         * @param y the top edge
         * @param width the track's width
         * @param height the height
         * @param filledWidth how much of it is filled
         * @param fillArgb the fill's colour
         */
        default void bar(int x, int y, int width, int height, int filledWidth, int fillArgb) {
            rect(x, y, width, height, ConsolePalette.BAR_TRACK);
            rect(x, y, filledWidth, height, fillArgb);
        }

        /**
         * Draws one pip of a row, lit or dark. One {@link #rect} unless the surface draws pips its own way.
         *
         * @param x the left edge
         * @param y the top edge
         * @param width the width
         * @param height the height
         * @param lit whether it is lit
         * @param litArgb its colour when lit
         */
        default void pip(int x, int y, int width, int height, boolean lit, int litArgb) {
            rect(x, y, width, height, lit ? litArgb : ConsolePalette.BAR_TRACK);
        }

        /**
         * Draws the band a group of readings stands on. Nothing unless the surface draws groups.
         *
         * @param x the left edge
         * @param y the top edge
         * @param width the width
         * @param height the height
         * @param accentArgb the console's accent
         */
        default void group(int x, int y, int width, int height, int accentArgb) {
        }

        /**
         * Draws the flight instruments: a heading tape and an attitude ball from her attitude, empty when there
         * is none. Nothing unless the surface draws instruments.
         *
         * @param x the left edge
         * @param y the top edge
         * @param width the width
         * @param height the height
         * @param attitude her attitude, when known
         * @param accentArgb the console's accent
         */
        default void instruments(int x, int y, int width, int height, Optional<ShipAttitude> attitude,
                int accentArgb) {
        }

        /**
         * How wide a line draws.
         *
         * @param text the line
         * @return its width in GUI pixels
         */
        int width(Component text);

        /**
         * A line cut to a width, ending in an ellipsis when it had to be cut.
         *
         * @param text the line
         * @param maxWidth the width it may take
         * @return the line, fitted
         */
        Component clip(Component text, int maxWidth);
    }
}
