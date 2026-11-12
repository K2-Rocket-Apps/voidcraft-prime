package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.client.bridge.ConsoleAccent;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.tactical.TacticalReading;
import dev.voidcraft.client.tactical.TacticalTractorView;
import java.util.List;
import java.util.Objects;
import net.minecraft.network.chat.Component;

/**
 * Where the Tactical console's Tractor page (Issue #276, tractor T4; ADR-0073, ADR-0081) puts what
 * {@code TacticalTractorPresentation} decided, over the same region the plot and the Banks page use
 * ({@link TacticalConsolePanel#plotRegion}).
 *
 * <p>Across the top, the target and the lock on it, and what the engage keys will aim at. Then one
 * block per emitter the report carried, T1 and T2: its class glyph and name, one state word, what it
 * holds (as this seat knows it) and the beam's length; its strain, strength, power and heat; the reason
 * it last refused or let go; and its ten keys — Hold, Pull, Push, Release, a step weaker or stronger, and
 * (ADR-0081) Tow, Dock, and a tow length step shorter or longer.
 * A hull with more emitters says how many more under the second block, and how many of them hold a hull.
 *
 * <p>Every row and key has a fixed place, so nothing moves when a value changes, and no line wraps.
 * {@code TacticalTractorPanelTest} proves the widest words fit, that no key overlaps another, any text or
 * any key that stays live beside the page, and that every key lies inside the page.
 */
public final class TacticalTractorPanel {

    /** The height of the page's keys, as the Banks page's. */
    public static final int KEY_HEIGHT = TacticalBanksPanel.BIG_BUTTON_HEIGHT;

    /** Two emitter blocks per page, including when Operations receives six rows in its report. */
    public static final int EMITTERS = TacticalReadinessProjection.MAXIMUM_TACTICAL_TRACTORS;

    static final int ROW = TacticalConsolePanel.ROW;
    static final int GAP = 4;
    static final int X = TacticalConsolePanel.plotRegion().x();
    static final int WIDTH = TacticalConsolePanel.plotRegion().width();

    static final int HEADER_Y = TacticalConsolePanel.plotRegion().y();
    static final int AIM_Y = HEADER_Y + 2 * ROW + 2;
    static final int BLOCKS_Y = AIM_Y + ROW + 6;

    /** One emitter's block: three lines, then its keys, then a gap before the next. */
    static final int KEYS_DY = 3 * ROW + 1;
    static final int BLOCK_HEIGHT = KEYS_DY + KEY_HEIGHT + 8;
    static final int MORE_Y = BLOCKS_Y + EMITTERS * BLOCK_HEIGHT;

    /** The first line's columns, relative to the page: glyph, name, state, what it holds, range. */
    static final int[] LINE_ONE = {0, 10, 76, 150, 300};
    /** The second line's columns: strain, strength, power, heat. */
    static final int[] LINE_TWO = {10, 96, 190, 280};
    /** The keys' left edges and widths, in {@link TacticalTractorView.KeyKind} order. */
    static final int[] KEY_X = {10, 56, 102, 148, 206, 246, 292, 332, 382, 422};
    static final int[] KEY_WIDTH = {42, 42, 42, 54, 36, 36, 36, 40, 36, 36};

    /**
     * The Operations console's master row (ADR-0119 Amendment 1), under the page line and its Next Emitters key:
     * a label, then one key per master mode, each ordering every emitter aboard at once.
     */
    public static final int MASTER_Y = MORE_Y + TacticalConsolePanel.BUTTON_HEIGHT + 4;
    /** How many master keys the row has. */
    public static final int MASTER_KEYS = 6;
    /** Where the first master key starts, relative to the page, leaving room for the row's label. */
    public static final int MASTER_KEY_X = 96;
    static final int MASTER_KEY_WIDTH = 54;

    private TacticalTractorPanel() {
    }

    // --------------------------------------------------------------------------------- slots

    /**
     * One emitter's key.
     *
     * @param emitter the emitter block on the page, from 0 (T1)
     * @param kind which key
     * @return its slot
     */
    public static TacticalConsolePanel.Slot keySlot(int emitter, TacticalTractorView.KeyKind kind) {
        Objects.checkIndex(emitter, EMITTERS);
        Objects.requireNonNull(kind, "kind");
        return new TacticalConsolePanel.Slot(X + KEY_X[kind.ordinal()],
                BLOCKS_Y + emitter * BLOCK_HEIGHT + KEYS_DY, KEY_WIDTH[kind.ordinal()]);
    }

    /**
     * One of the Operations console's master keys.
     *
     * @param index the key, from 0 (Hold), in {@code OperationsMasterButtons.MODES} order
     * @return its slot
     */
    public static TacticalConsolePanel.Slot masterKeySlot(int index) {
        Objects.checkIndex(index, MASTER_KEYS);
        return new TacticalConsolePanel.Slot(X + MASTER_KEY_X + index * (MASTER_KEY_WIDTH + GAP), MASTER_Y,
                MASTER_KEY_WIDTH);
    }

    // -------------------------------------------------------------------------------- render

    /**
     * Draws the page's text; its keys are the screen's widgets, at this class's slots.
     *
     * @param surface what to draw onto
     * @param left the panel's left edge
     * @param top the panel's top edge
     * @param view the decided page
     * @param config the viewer's accessibility settings
     */
    public static void render(
            TacticalConsolePanel.Surface surface, int left, int top, TacticalTractorView view,
            AccessibilityConfig config) {
        Objects.requireNonNull(surface, "surface");
        Objects.requireNonNull(view, "view");
        Objects.requireNonNull(config, "config");
        drawHeader(surface, left, top, view, config);
        int x = left + X;
        int limit = left + X + WIDTH;
        Component aimLabel = Component.translatable("voidcraft.tactical.tractor.aim.label");
        surface.text(ConsoleTypography.LABEL, aimLabel, x, top + AIM_Y, ConsoleAccent.TACTICAL.headingArgb());
        int aimX = x + surface.width(aimLabel) + GAP;
        cell(surface, view.aim(), aimX, top + AIM_Y, limit - aimX, config);
        if (view.emitters().isEmpty()) {
            Component title = Component.translatable("voidcraft.tactical.tractor.title");
            surface.text(ConsoleTypography.LABEL, title, x, top + BLOCKS_Y, ConsoleAccent.TACTICAL.headingArgb());
            Component none = surface.clip(TacticalConsolePanel.componentOf(view.emittersEmpty()), WIDTH);
            surface.text(ConsoleTypography.VALUE, none, x, top + BLOCKS_Y + ROW + 2,
                    ConsolePalette.stateArgb(ConsoleState.DISABLED, config));
            return;
        }
        for (int index = 0; index < Math.min(EMITTERS, view.emitters().size()); index++) {
            drawEmitter(surface, left, top + BLOCKS_Y + index * BLOCK_HEIGHT, view.emitters().get(index), config);
        }
        if (view.omitted() > 0) {
            Component more = surface.clip(view.omittedHolding() > 0
                    ? Component.translatable("voidcraft.tactical.tractor.more.holding", view.omitted(),
                            view.omittedHolding())
                    : Component.translatable("voidcraft.tactical.tractor.more", view.omitted()), WIDTH);
            int colour = view.omittedHolding() > 0
                    ? ConsolePalette.stateArgb(ConsoleState.SELECTED, config)
                    : ConsolePalette.textArgb(ConsoleTypography.UNIT);
            surface.text(ConsoleTypography.UNIT, more, x, top + MORE_Y, colour);
        }
    }

    /** The target, two lines to a row, as the Banks page draws it. */
    private static void drawHeader(
            TacticalConsolePanel.Surface surface, int left, int top, TacticalTractorView view,
            AccessibilityConfig config) {
        Component heading = Component.translatable("voidcraft.tactical.tractor.target");
        int x = left + X;
        surface.text(ConsoleTypography.LABEL, heading, x, top + HEADER_Y + 1, ConsoleAccent.TACTICAL.headingArgb());
        int valueX = x + surface.width(heading) + GAP;
        int limit = left + X + WIDTH;
        int half = (limit - valueX) / 2;
        List<ConsoleText> lines = view.target();
        for (int index = 0; index < Math.min(4, lines.size()); index++) {
            int column = index % 2;
            int row = index / 2;
            ConsoleState state = index == 0 ? view.targetState() : ConsoleState.NORMAL;
            TacticalReading reading = TacticalReading.known(lines.get(index), state);
            int cellX = valueX + column * half;
            boolean alone = column == 0 && index + 1 >= lines.size();
            int room = alone ? limit - cellX : half - GAP;
            Component value = surface.clip(TacticalConsolePanel.valueOf(reading, config), room);
            surface.text(ConsoleTypography.VALUE, value, cellX, top + HEADER_Y + 1 + row * ROW,
                    ConsolePalette.stateArgb(state, config));
        }
    }

    private static void drawEmitter(
            TacticalConsolePanel.Surface surface, int left, int y, TacticalTractorView.EmitterRow emitter,
            AccessibilityConfig config) {
        int x = left + X;
        int limit = left + X + WIDTH;
        ConsoleState glyphState = emitter.state().state() == ConsoleState.SELECTED
                ? ConsoleState.SELECTED : ConsoleState.NORMAL;
        surface.text(ConsoleTypography.VALUE, TacticalConsolePanel.componentOf(emitter.glyph()), x + LINE_ONE[0], y,
                ConsolePalette.stateArgb(glyphState, config));
        surface.text(ConsoleTypography.LABEL, surface.clip(TacticalConsolePanel.componentOf(emitter.name()),
                LINE_ONE[2] - LINE_ONE[1] - 2), x + LINE_ONE[1], y, ConsolePalette.textArgb(ConsoleTypography.LABEL));
        cell(surface, emitter.state(), x + LINE_ONE[2], y, LINE_ONE[3] - LINE_ONE[2] - 2, config);
        cell(surface, emitter.held(), x + LINE_ONE[3], y, LINE_ONE[4] - LINE_ONE[3] - 2, config);
        cell(surface, emitter.range(), x + LINE_ONE[4], y, limit - (x + LINE_ONE[4]), config);
        int two = y + ROW;
        cell(surface, emitter.strain(), x + LINE_TWO[0], two, LINE_TWO[1] - LINE_TWO[0] - 2, config);
        cell(surface, emitter.strength(), x + LINE_TWO[1], two, LINE_TWO[2] - LINE_TWO[1] - 2, config);
        cell(surface, emitter.power(), x + LINE_TWO[2], two, LINE_TWO[3] - LINE_TWO[2] - 2, config);
        cell(surface, emitter.heat(), x + LINE_TWO[3], two, limit - (x + LINE_TWO[3]), config);
        cell(surface, emitter.last(), x + LINE_TWO[0], y + 2 * ROW, limit - (x + LINE_TWO[0]), config);
    }

    private static void cell(TacticalConsolePanel.Surface surface, TacticalReading reading, int x, int y, int width,
            AccessibilityConfig config) {
        Component value = surface.clip(TacticalConsolePanel.valueOf(reading, config), width);
        surface.text(ConsoleTypography.VALUE, value, x, y, ConsolePalette.stateArgb(reading.state(), config));
    }
}
