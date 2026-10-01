package dev.voidcraft.client.hangar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The hangar console's panel (ADR-0076) with no game running: every label and line fits, no button
 * overlaps another or the text above it, and the whole panel fits the smallest scaled GUI.
 */
class HangarPanelLayoutTest {

    /** Minecraft's default font is about six pixels a character, the widest glyphs a little more. */
    private static int width(String text) {
        return text.length() * 6;
    }

    private static final List<String> SHUTTLE_ACTIONS = List.of("Launch", "Launch & Board", "Recover");

    /** The longest line the server composes, and one cut to the panel's 64-character limit. */
    private static final List<String> LINES = List.of(
            "Carrier ship#123456: 0.4 m/s",
            "Exterior door: CLOSED (12 of 12 leaves)",
            "Shuttle out as ship#123457, 1234 m from the mouth",
            "Craft out on this server: 8 of 8",
            "Fly her in, stop, leave her Helm, RECOVER",
            "x".repeat(64));

    private static HangarPanelLayout layout(List<String> lines, List<String> actions) {
        return HangarPanelLayout.of(width("Shuttle Bay"), lines.stream().map(HangarPanelLayoutTest::width).toList(),
                actions.stream().map(HangarPanelLayoutTest::width).toList());
    }

    @Test
    @DisplayName("a full shuttle panel fits the smallest GUI a client can be scaled to, 427 by 240")
    void fitsTheSmallestGui() {
        HangarPanelLayout layout = layout(LINES, SHUTTLE_ACTIONS);
        assertTrue(layout.width() <= 427, "width " + layout.width());
        assertTrue(layout.height() <= HangarPanelLayout.MAX_HEIGHT, "height " + layout.height());
    }

    @Test
    @DisplayName("every status line, even one cut to 64 characters, fits between the paddings")
    void noLineIsClipped() {
        HangarPanelLayout layout = layout(LINES, SHUTTLE_ACTIONS);
        for (String line : LINES) {
            assertTrue(width(line) <= layout.textWidth(), line + " needs " + width(line) + " of " + layout.textWidth());
        }
    }

    @Test
    @DisplayName("every button is wide enough for its own label, inside the panel, and apart from the others")
    void buttonsFitAndNeverOverlap() {
        HangarPanelLayout layout = layout(LINES, SHUTTLE_ACTIONS);
        assertEquals(SHUTTLE_ACTIONS.size(), layout.buttons().size());
        int lastLine = layout.lineYs().get(layout.lineYs().size() - 1) + HangarPanelLayout.LINE_HEIGHT;
        for (int i = 0; i < layout.buttons().size(); i++) {
            HangarPanelLayout.Rect button = layout.buttons().get(i);
            assertTrue(button.width() >= width(SHUTTLE_ACTIONS.get(i)) + 2 * HangarPanelLayout.LABEL_PADDING,
                    SHUTTLE_ACTIONS.get(i) + " gets " + button.width() + " px");
            assertTrue(button.x() >= HangarPanelLayout.PADDING && button.right() <= layout.width()
                    - HangarPanelLayout.PADDING, "button " + i + " inside the paddings");
            assertTrue(button.y() >= lastLine, "button " + i + " below the text");
            assertTrue(button.bottom() <= layout.height(), "button " + i + " inside the panel");
            for (int j = i + 1; j < layout.buttons().size(); j++) {
                assertFalse(button.overlaps(layout.buttons().get(j)), i + " overlaps " + j);
            }
        }
    }

    @Test
    @DisplayName("text rows run top to bottom without sharing a row: title, state, then each line")
    void textRowsAreInOrder() {
        HangarPanelLayout layout = layout(LINES, SHUTTLE_ACTIONS);
        assertTrue(layout.stateY() >= layout.titleY() + HangarPanelLayout.LINE_HEIGHT);
        int previous = layout.stateY();
        for (int y : layout.lineYs()) {
            assertTrue(y >= previous + HangarPanelLayout.LINE_HEIGHT, "row at " + y + " after " + previous);
            previous = y;
        }
    }

    @Test
    @DisplayName("a pod bay's one button and a short panel keep the minimum width")
    void aPodPanelIsSmallButWhole() {
        HangarPanelLayout layout = layout(List.of("Exterior door: open"), List.of("Launch Pod"));
        assertEquals(HangarPanelLayout.MIN_WIDTH, layout.width());
        assertEquals(1, layout.buttons().size());
        assertTrue(layout.buttons().get(0).bottom() <= layout.height());
    }

    @Test
    @DisplayName("more lines or buttons than a panel lays out are refused, not squeezed")
    void tooMuchIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> layout(List.of("a", "b", "c", "d", "e", "f", "g"),
                SHUTTLE_ACTIONS));
        assertThrows(IllegalArgumentException.class, () -> layout(LINES, List.of("a", "b", "c", "d", "e")));
    }
}
