package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsoleAccent;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.tactical.TacticalBanksView;
import dev.voidcraft.client.tactical.TacticalReading;
import java.util.List;
import java.util.Objects;
import net.minecraft.network.chat.Component;

/**
 * Where the Tactical console's Banks page (Issue #272, ADR-0071) puts what
 * {@code TacticalBanksPresentation} decided, over the same region the plot view uses
 * ({@link TacticalConsolePanel#plotRegion}).
 *
 * <p>The page answers a gunner's questions in the order a gunner asks them. First the target: what is
 * designated and how good the lock is, across the top. Then the whole-ship keys — fire everything
 * bearing, launch every tube bearing, point defense on or off — as the largest buttons on the panel,
 * with the server's answer to the last bank fire on the row under them. Then the banks, one row each:
 * the class glyph, the bank's name, how many of its mounts are ready and how many bear, one status word
 * — READY, NOT BEARING, COOLING, RELOADING, NO POWER, OVERHEATED, OFFLINE — and the bank's own FIRE key,
 * greyed when the status word says nothing would fire. Beside them, the mount list: every mount the
 * readiness report carried, bearing ones first, a page at a time, each with its own key.
 *
 * <p>Every row and key has a fixed place, so nothing moves when a value changes, and no line wraps:
 * text that does not fit its column is cut short, and {@code TacticalBanksPanelTest} proves the widest
 * words fit, that no key overlaps another or any text, and that every key lies inside the panel.
 */
public final class TacticalBanksPanel {

    /** The height of the page's large keys: the whole-ship keys and each bank's FIRE. */
    public static final int BIG_BUTTON_HEIGHT = 16;

    /** Bank rows a page shows. */
    public static final int BANK_ROWS = 8;

    /** Mount rows a page shows. */
    public static final int MOUNT_ROWS = 8;

    static final int ROW = TacticalConsolePanel.ROW;
    static final int HEAD = TacticalConsolePanel.HEAD;
    static final int GAP = 4;

    /** The bank pane's left edge and width; the mount pane follows it. */
    static final int BANKS_X = TacticalConsolePanel.plotRegion().x();
    static final int BANKS_WIDTH = 296;
    static final int MOUNTS_X = BANKS_X + BANKS_WIDTH + 8;
    static final int MOUNTS_WIDTH = TacticalConsolePanel.WIDTH - TacticalConsolePanel.PAD - MOUNTS_X;

    /** Bank columns, relative to the bank pane: glyph, name, ready, bearing, status; FIRE follows. */
    static final int[] BANK_COLUMNS = {0, 10, 100, 150, 180};
    static final int BANK_FIRE_X = 268;
    static final int BANK_FIRE_WIDTH = BANKS_WIDTH - BANK_FIRE_X;

    /** Mount columns, relative to the mount pane: name, status; FIRE follows. */
    static final int[] MOUNT_COLUMNS = {0, 60};
    static final int MOUNT_FIRE_X = 132;
    static final int MOUNT_FIRE_WIDTH = 28;

    static final int HEADER_Y = TacticalConsolePanel.plotRegion().y();
    static final int GLOBAL_Y = HEADER_Y + 2 * ROW + 2;
    static final int SALVO_Y = GLOBAL_Y + BIG_BUTTON_HEIGHT + 3;
    static final int TABLE_Y = SALVO_Y + ROW + 3;
    static final int ROWS_Y = TABLE_Y + HEAD;

    private TacticalBanksPanel() {
    }

    // --------------------------------------------------------------------------------- slots

    /** @return FIRE ALL, first on the whole-ship row */
    public static TacticalConsolePanel.Slot fireAllBearingSlot() {
        return new TacticalConsolePanel.Slot(BANKS_X, GLOBAL_Y, 64);
    }

    /** @return PHASERS, beside it (ADR-0090) */
    public static TacticalConsolePanel.Slot phasersSlot() {
        return new TacticalConsolePanel.Slot(BANKS_X + 68, GLOBAL_Y, 64);
    }

    /** @return TORPEDOES, beside that */
    public static TacticalConsolePanel.Slot torpedoSalvoSlot() {
        return new TacticalConsolePanel.Slot(BANKS_X + 136, GLOBAL_Y, 68);
    }

    /** @return every point-defense mount to automatic */
    public static TacticalConsolePanel.Slot pointDefenseAutoSlot() {
        return new TacticalConsolePanel.Slot(BANKS_X + 208, GLOBAL_Y, 44);
    }

    /** @return every point-defense mount off */
    public static TacticalConsolePanel.Slot pointDefenseOffSlot() {
        return new TacticalConsolePanel.Slot(BANKS_X + 256, GLOBAL_Y, BANKS_WIDTH - 256);
    }

    /**
     * PURSUE &amp; DESTROY, or DISENGAGE while a pursuit runs (ADR-0106): on the whole-ship row, across the mount pane,
     * under the target it chases.
     *
     * @return its slot
     */
    public static TacticalConsolePanel.Slot pursueSlot() {
        return new TacticalConsolePanel.Slot(MOUNTS_X, GLOBAL_Y, MOUNTS_WIDTH - NULLSTAR_WIDTH - GAP);
    }

    /** The NULLSTAR key's width: its label drawn whole (ADR-0151). */
    static final int NULLSTAR_WIDTH = 52;

    /**
     * NULLSTAR (ADR-0151): the one key that launches the ship's Nullstar launchers, at the end of the whole-ship row.
     * FIRE ALL and the bank keys never launch a Nullstar: its mounts belong to no bank.
     *
     * @return its slot
     */
    public static TacticalConsolePanel.Slot nullstarSlot() {
        return new TacticalConsolePanel.Slot(MOUNTS_X + MOUNTS_WIDTH - NULLSTAR_WIDTH, GLOBAL_Y, NULLSTAR_WIDTH);
    }

    /** The opt-in sits below the bank list, separate from the manual launch key. */
    public static TacticalConsolePanel.Slot nullstarAutoSlot() {
        return new TacticalConsolePanel.Slot(BANKS_X, ROWS_Y + BANK_ROWS * BIG_BUTTON_HEIGHT + 2, 98);
    }

    /** The BARRAGE key's width: its label drawn whole (Issue #716). */
    static final int BARRAGE_WIDTH = 56;

    /**
     * BARRAGE (Issue #716): the one key that fires a Capital Barrage, beside the transport-window key under the mount
     * list, well clear of FIRE ALL and ENGAGE ALL, neither of which ever fires one.
     *
     * @return its slot
     */
    public static TacticalConsolePanel.Slot barrageSlot() {
        return new TacticalConsolePanel.Slot(MOUNTS_X + WINDOWS_WIDTH + GAP,
                ROWS_Y + MOUNT_ROWS * BIG_BUTTON_HEIGHT + 2,
                BARRAGE_WIDTH);
    }

    /**
     * @param row the bank row on the page, from 0
     * @return that row's FIRE key
     */
    public static TacticalConsolePanel.Slot bankFireSlot(int row) {
        requireRow(row, BANK_ROWS);
        return new TacticalConsolePanel.Slot(BANKS_X + BANK_FIRE_X, ROWS_Y + row * BIG_BUTTON_HEIGHT, BANK_FIRE_WIDTH);
    }

    /**
     * @param row the mount row on the page, from 0
     * @return that row's FIRE key
     */
    public static TacticalConsolePanel.Slot mountFireSlot(int row) {
        requireRow(row, MOUNT_ROWS);
        return new TacticalConsolePanel.Slot(MOUNTS_X + MOUNT_FIRE_X, ROWS_Y + row * BIG_BUTTON_HEIGHT,
                MOUNT_FIRE_WIDTH);
    }

    /**
     * The WINDOWS key (ADR-0152 Amendment 16): between the mount rows and the command bar, at the mount pane's left
     * edge. It opens the Windows page, whose BANKS key in the same place comes back.
     *
     * @return its slot
     */
    public static TacticalConsolePanel.Slot windowsSlot() {
        return new TacticalConsolePanel.Slot(MOUNTS_X, ROWS_Y + MOUNT_ROWS * BIG_BUTTON_HEIGHT + 2, WINDOWS_WIDTH);
    }

    /** The WINDOWS key's width: {@code WINDOWS} and {@code BANKS} drawn whole. */
    public static final int WINDOWS_WIDTH = 60;

    /** @return the key that turns the bank table to its next page, on the table's heading row */
    public static TacticalConsolePanel.Slot bankPageSlot() {
        return new TacticalConsolePanel.Slot(BANKS_X + BANK_FIRE_X - 16, TABLE_Y, BANK_FIRE_WIDTH + 16);
    }

    /** @return the key that turns the mount list to its next page, on its heading row */
    public static TacticalConsolePanel.Slot mountPageSlot() {
        return new TacticalConsolePanel.Slot(MOUNTS_X + MOUNT_FIRE_X - 16, TABLE_Y, MOUNT_FIRE_WIDTH + 16);
    }

    /**
     * How many pages a list of rows takes.
     *
     * @param rows the rows
     * @param perPage rows a page shows
     * @return at least one
     */
    public static int pages(int rows, int perPage) {
        return Math.max(1, (rows + perPage - 1) / perPage);
    }

    // -------------------------------------------------------------------------------- render

    /**
     * Draws the page's text; its keys are the screen's widgets, at this class's slots.
     *
     * @param surface what to draw onto
     * @param left the panel's left edge
     * @param top the panel's top edge
     * @param view the decided page
     * @param bankPage the bank table's page, from 0
     * @param mountPage the mount list's page, from 0
     * @param config the viewer's accessibility settings
     */
    public static void render(
            TacticalConsolePanel.Surface surface,
            int left,
            int top,
            TacticalBanksView view,
            int bankPage,
            int mountPage,
            AccessibilityConfig config) {
        Objects.requireNonNull(surface, "surface");
        Objects.requireNonNull(view, "view");
        Objects.requireNonNull(config, "config");
        drawHeader(surface, left, top, view, config);
        drawSalvo(surface, left, top, view.salvo(), config);
        drawBanks(surface, left, top, view, bankPage, config);
        drawMounts(surface, left, top, view, mountPage, config);
    }

    /** The target, two lines to a row: what is designated and the lock, then where it is and why. */
    private static void drawHeader(
            TacticalConsolePanel.Surface surface, int left, int top, TacticalBanksView view,
            AccessibilityConfig config) {
        Component heading = Component.translatable("voidcraft.tactical.banks.target");
        int x = left + BANKS_X;
        surface.text(ConsoleTypography.LABEL, heading, x, top + HEADER_Y + 1, ConsoleAccent.TACTICAL.headingArgb());
        int valueX = x + surface.width(heading) + GAP;
        int limit = left + TacticalConsolePanel.WIDTH - TacticalConsolePanel.PAD;
        int half = (limit - valueX) / 2;
        List<ConsoleText> lines = view.target();
        for (int index = 0; index < Math.min(4, lines.size()); index++) {
            int column = index % 2;
            int row = index / 2;
            ConsoleState state = index == 0 ? view.targetState() : ConsoleState.NORMAL;
            TacticalReading reading = TacticalReading.known(lines.get(index), state);
            int cellX = valueX + column * half;
            // A line with no partner on its row has the whole row: the no-target line is the long one.
            boolean alone = column == 0 && index + 1 >= lines.size();
            int room = alone ? limit - cellX : half - GAP;
            Component value = surface.clip(TacticalConsolePanel.valueOf(reading, config), room);
            surface.text(ConsoleTypography.VALUE, value, cellX, top + HEADER_Y + 1 + row * ROW,
                    ConsolePalette.stateArgb(state, config));
        }
    }

    /** The server's answer to the seat's last bank fire, on one row under the whole-ship keys. */
    private static void drawSalvo(
            TacticalConsolePanel.Surface surface, int left, int top, TacticalReading salvo,
            AccessibilityConfig config) {
        Component label = Component.translatable("voidcraft.tactical.banks.salvo.label");
        int x = left + BANKS_X;
        surface.text(ConsoleTypography.LABEL, label, x, top + SALVO_Y, ConsoleAccent.TACTICAL.headingArgb());
        int valueX = x + surface.width(label) + GAP;
        int limit = left + TacticalConsolePanel.WIDTH - TacticalConsolePanel.PAD;
        Component value = surface.clip(TacticalConsolePanel.valueOf(salvo, config), limit - valueX);
        surface.text(ConsoleTypography.VALUE, value, valueX, top + SALVO_Y,
                ConsolePalette.stateArgb(salvo.state(), config));
    }

    private static void drawBanks(
            TacticalConsolePanel.Surface surface, int left, int top, TacticalBanksView view, int page,
            AccessibilityConfig config) {
        int x = left + BANKS_X;
        Component title = Component.translatable("voidcraft.tactical.banks.title");
        surface.text(ConsoleTypography.LABEL, title, x, top + TABLE_Y + 2, ConsoleAccent.TACTICAL.headingArgb());
        String[] headings = {null, null, "voidcraft.tactical.banks.heading.ready",
            "voidcraft.tactical.banks.heading.bearing", "voidcraft.tactical.banks.heading.status"};
        for (int column = 2; column < headings.length; column++) {
            surface.text(ConsoleTypography.UNIT, Component.translatable(headings[column]), x + BANK_COLUMNS[column],
                    top + TABLE_Y + 2, ConsolePalette.textArgb(ConsoleTypography.UNIT));
        }
        if (view.banks().isEmpty()) {
            Component none = surface.clip(TacticalConsolePanel.componentOf(view.banksEmpty()), BANK_FIRE_X - 2);
            surface.text(ConsoleTypography.VALUE, none, x, top + ROWS_Y + 4,
                    ConsolePalette.stateArgb(ConsoleState.DISABLED, config));
            return;
        }
        int first = page * BANK_ROWS;
        for (int row = 0; row < BANK_ROWS && first + row < view.banks().size(); row++) {
            TacticalBanksView.BankRow bank = view.banks().get(first + row);
            int y = top + ROWS_Y + row * BIG_BUTTON_HEIGHT + 4;
            ConsoleState glyphState = bank.fire().enabled() ? ConsoleState.SELECTED : ConsoleState.DISABLED;
            surface.text(ConsoleTypography.VALUE, TacticalConsolePanel.componentOf(bank.glyph()), x + BANK_COLUMNS[0],
                    y, ConsolePalette.stateArgb(glyphState, config));
            surface.text(ConsoleTypography.LABEL, surface.clip(TacticalConsolePanel.componentOf(bank.name()),
                    BANK_COLUMNS[2] - BANK_COLUMNS[1] - 2), x + BANK_COLUMNS[1], y,
                    ConsolePalette.textArgb(ConsoleTypography.LABEL));
            cell(surface, bank.ready(), x + BANK_COLUMNS[2], y, BANK_COLUMNS[3] - BANK_COLUMNS[2] - 2, config);
            cell(surface, bank.bearing(), x + BANK_COLUMNS[3], y, BANK_COLUMNS[4] - BANK_COLUMNS[3] - 2, config);
            cell(surface, bank.status(), x + BANK_COLUMNS[4], y, BANK_FIRE_X - BANK_COLUMNS[4] - 2, config);
        }
    }

    private static void drawMounts(
            TacticalConsolePanel.Surface surface, int left, int top, TacticalBanksView view, int page,
            AccessibilityConfig config) {
        int x = left + MOUNTS_X;
        Component title = Component.translatable("voidcraft.tactical.banks.heading.mounts");
        surface.text(ConsoleTypography.LABEL, title, x, top + TABLE_Y + 2, ConsoleAccent.TACTICAL.headingArgb());
        if (view.omittedMounts() > 0) {
            Component more = Component.translatable("voidcraft.tactical.banks.more", view.omittedMounts());
            surface.text(ConsoleTypography.UNIT, more, x + surface.width(title) + GAP, top + TABLE_Y + 2,
                    ConsolePalette.textArgb(ConsoleTypography.UNIT));
        }
        int first = page * MOUNT_ROWS;
        for (int row = 0; row < MOUNT_ROWS && first + row < view.mounts().size(); row++) {
            TacticalBanksView.MountRow mount = view.mounts().get(first + row);
            int y = top + ROWS_Y + row * BIG_BUTTON_HEIGHT + 4;
            ConsoleState nameState = mount.bearing() ? ConsoleState.SELECTED : ConsoleState.NORMAL;
            surface.text(ConsoleTypography.LABEL, surface.clip(TacticalConsolePanel.componentOf(mount.name()),
                    MOUNT_COLUMNS[1] - 2), x, y, ConsolePalette.stateArgb(nameState, config));
            cell(surface, mount.status(), x + MOUNT_COLUMNS[1], y, MOUNT_FIRE_X - MOUNT_COLUMNS[1] - 2, config);
        }
    }

    private static void cell(TacticalConsolePanel.Surface surface, TacticalReading reading, int x, int y, int width,
            AccessibilityConfig config) {
        Component value = surface.clip(TacticalConsolePanel.valueOf(reading, config), width);
        surface.text(ConsoleTypography.VALUE, value, x, y, ConsolePalette.stateArgb(reading.state(), config));
    }

    private static void requireRow(int row, int rows) {
        Objects.checkIndex(row, rows);
    }
}
