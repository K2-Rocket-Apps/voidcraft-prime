package dev.voidcraft.client.bridge;

/**
 * Where the Science console puts its keys: the three sensor-mode buttons and, right of them, the array
 * selection keys (Issue #272, ADR-0071). Pure, so {@code ConsoleSelectorLayoutTest} can prove they fit
 * the panel and never overlap without a running client.
 */
public final class ScienceConsoleLayout {

    /** The panel's width: as wide as the smallest GUI a 1.20.1 client scales to (427) comfortably holds. */
    public static final int WIDTH = 340;

    /** The top of the mode-button row: under the heading and the Sensors label. */
    public static final int MODE_ROW_Y = 8 + 22 + ConsoleSpacing.ROW_HEIGHT;

    /** The mode buttons' height. */
    public static final int BUTTON_HEIGHT = 20;

    /** One mode button's width, narrowed from 80 so the selection keys share the row. */
    public static final int MODE_BUTTON_WIDTH = 76;

    /** The gap between mode buttons. */
    public static final int MODE_BUTTON_GAP = 4;

    /** The array selection keys, right-aligned on the mode-button row. */
    public static final ConsoleSelectorLayout SELECTOR = ConsoleSelectorLayout.endingAt(
            WIDTH - ConsoleSpacing.PANEL_PADDING, MODE_ROW_Y, BUTTON_HEIGHT);

    /** Retain five contact rows for the target card on a 240-pixel GUI, up to seven on taller screens. */
    public static int contactRows(int height) {
        return Math.max(5, Math.min(7, 5 + (height - 240) / ConsoleSpacing.ROW_HEIGHT));
    }

    /** Six regional scan choices and automatic selection share one row above MARK. */
    public static EngineeringConsoleLayout.Rect focusButton(int index, int rowY) {
        if (index < 0 || index >= 7) {
            throw new IllegalArgumentException("there are seven focus keys");
        }
        int width = (WIDTH - 2 * ConsoleSpacing.PANEL_PADDING - 6 * MODE_BUTTON_GAP) / 7;
        return new EngineeringConsoleLayout.Rect(
                ConsoleSpacing.PANEL_PADDING + index * (width + MODE_BUTTON_GAP), rowY, width, BUTTON_HEIGHT);
    }

    private ScienceConsoleLayout() {
    }

    /**
     * One sensor-mode button.
     *
     * @param index 0 passive, 1 active, 2 focused
     * @return its rectangle, panel-relative
     */
    public static EngineeringConsoleLayout.Rect modeButton(int index) {
        if (index < 0 || index > 2) {
            throw new IllegalArgumentException("there are three sensor modes");
        }
        return new EngineeringConsoleLayout.Rect(
                ConsoleSpacing.PANEL_PADDING + index * (MODE_BUTTON_WIDTH + MODE_BUTTON_GAP), MODE_ROW_Y,
                MODE_BUTTON_WIDTH, BUTTON_HEIGHT);
    }

    /**
     * One of the two MARK keys under the contacts (plan 3.1): MARK FOR TACTICAL, then CLEAR MARK, each half the row.
     *
     * @param index 0 mark the next part, 1 clear the mark
     * @param rowY the row's top, panel-relative
     * @return its rectangle, panel-relative
     */
    public static EngineeringConsoleLayout.Rect markButton(int index, int rowY) {
        if (index < 0 || index > 1) {
            throw new IllegalArgumentException("there are two mark keys");
        }
        int width = (WIDTH - 2 * ConsoleSpacing.PANEL_PADDING - MODE_BUTTON_GAP) / 2;
        return new EngineeringConsoleLayout.Rect(
                ConsoleSpacing.PANEL_PADDING + index * (width + MODE_BUTTON_GAP), rowY, width, BUTTON_HEIGHT);
    }
}
