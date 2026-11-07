package dev.voidcraft.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The Engineering console used to be 350 pixels tall with fixed-width buttons: at GUI scale 4 its
 * Dorsal and Ventral rows fell off the screen and "Flush Coolant" and "Target −" were cut to
 * "Flush Coola" and "get −". These pin the replacement layout's promises with no game running.
 */
class EngineeringConsoleLayoutTest {

    /** Minecraft's default font is about six pixels a character, the widest glyphs a little more. */
    private static int width(String label) {
        return label.length() * 6;
    }

    private static final List<String> ENGLISH = List.of(
            "SCRAM", "Shutdown", "Restart", "Flush Coolant", "Target −", "Target +", "Auto");

    private static EngineeringConsoleLayout layout(List<String> labels, String low, String high) {
        List<Integer> widths = new ArrayList<>();
        labels.forEach(label -> widths.add(width(label)));
        return EngineeringConsoleLayout.of(widths, width(low), width(high), 6, width("STANDBY"));
    }

    @Test
    @DisplayName("the whole panel fits the smallest GUI a client can be scaled to, 427 by 240")
    void fitsTheSmallestGui() {
        EngineeringConsoleLayout layout = layout(ENGLISH, "Low", "High");
        assertTrue(layout.width() <= 427, "width " + layout.width());
        assertTrue(layout.height() <= EngineeringConsoleLayout.MAX_HEIGHT, "height " + layout.height());
        assertTrue(layout.height() <= 240, "height " + layout.height());
    }

    @Test
    @DisplayName("every button is wide enough for its own label, so none is cut")
    void noLabelIsClipped() {
        EngineeringConsoleLayout layout = layout(ENGLISH, "Low", "High");
        for (int i = 0; i < ENGLISH.size(); i++) {
            EngineeringConsoleLayout.Rect button = layout.reactorButtons().get(i);
            assertTrue(button.width() >= width(ENGLISH.get(i)) + 2 * EngineeringConsoleLayout.LABEL_PADDING,
                    ENGLISH.get(i) + " gets " + button.width() + " px");
        }
        for (EngineeringConsoleLayout.AllocationRow row : layout.allocationRows()) {
            assertTrue(row.low().width() >= width("Low") + 2 * EngineeringConsoleLayout.LABEL_PADDING);
            assertTrue(row.high().width() >= width("High") + 2 * EngineeringConsoleLayout.LABEL_PADDING);
            assertTrue(row.labelWidth() >= width("Starboard"), "the longest region name fits beside its buttons");
        }
    }

    @Test
    @DisplayName("reactor buttons stay inside their column and never overlap each other or the readouts")
    void reactorButtonsStayInTheirColumn() {
        EngineeringConsoleLayout layout = layout(ENGLISH, "Low", "High");
        List<EngineeringConsoleLayout.Rect> buttons = layout.reactorButtons();
        for (int i = 0; i < buttons.size(); i++) {
            EngineeringConsoleLayout.Rect a = buttons.get(i);
            assertTrue(a.x() >= EngineeringConsoleLayout.LEFT_X, "button " + i);
            assertTrue(a.right() <= EngineeringConsoleLayout.LEFT_X + EngineeringConsoleLayout.LEFT_WIDTH,
                    "button " + i + " ends at " + a.right());
            assertTrue(a.y() >= EngineeringConsoleLayout.BUTTONS_Y, "below the readouts");
            assertTrue(a.bottom() <= layout.height(), "inside the panel");
            for (int j = i + 1; j < buttons.size(); j++) {
                assertFalse(a.overlaps(buttons.get(j)), i + " overlaps " + j);
            }
        }
    }

    @Test
    @DisplayName("all six allocation rows are inside the panel, in the right column, one under another")
    void allocationRowsAreAllOnThePanel() {
        EngineeringConsoleLayout layout = layout(ENGLISH, "Low", "High");
        assertEquals(6, layout.allocationRows().size());
        int previousBottom = 0;
        for (EngineeringConsoleLayout.AllocationRow row : layout.allocationRows()) {
            assertTrue(row.low().x() >= EngineeringConsoleLayout.RIGHT_X);
            assertTrue(row.high().right() <= layout.width() - ConsoleSpacing.PANEL_PADDING);
            assertFalse(row.low().overlaps(row.high()));
            assertTrue(row.high().bottom() <= layout.height(), "the Ventral row is on the panel too");
            assertTrue(row.low().y() >= previousBottom);
            previousBottom = row.low().bottom();
        }
    }

    @Test
    @DisplayName("longer translated labels flow onto more rows rather than being squeezed or cut")
    void longLabelsFlowOntoMoreRows() {
        List<String> german = List.of("NOTABSCHALTUNG", "Herunterfahren", "Neustart", "Kühlmittel spülen",
                "Ziel −", "Ziel +", "Automatik");
        EngineeringConsoleLayout layout = layout(german, "Niedrig", "Hoch");
        for (int i = 0; i < german.size(); i++) {
            EngineeringConsoleLayout.Rect button = layout.reactorButtons().get(i);
            assertTrue(button.width() >= width(german.get(i)) + 2 * EngineeringConsoleLayout.LABEL_PADDING
                    || button.width() == EngineeringConsoleLayout.LEFT_WIDTH, german.get(i));
            assertTrue(button.right() <= EngineeringConsoleLayout.LEFT_X + EngineeringConsoleLayout.LEFT_WIDTH);
        }
        assertTrue(layout.height() <= 240, "still on a 240-pixel screen: " + layout.height());
    }

    @Test
    @DisplayName("the TRANSPORTERS key is on the panel, in the right column, under the allocation rows")
    void transportersKeyIsOnThePanel() {
        EngineeringConsoleLayout layout = layout(ENGLISH, "Low", "High");
        EngineeringConsoleLayout.Rect key = layout.transportersKey();
        assertTrue(key.x() >= EngineeringConsoleLayout.RIGHT_X);
        assertTrue(key.right() <= layout.width() - ConsoleSpacing.PANEL_PADDING);
        assertTrue(key.bottom() <= layout.height() - ConsoleSpacing.PANEL_PADDING, "key ends at " + key.bottom());
        EngineeringConsoleLayout.AllocationRow last = layout.allocationRows().get(5);
        assertTrue(key.y() >= last.top() + EngineeringConsoleLayout.ALLOCATION_ROW_HEIGHT, "below the Ventral row");
        assertTrue(key.width() >= width("STANDBY") + 2 * EngineeringConsoleLayout.LABEL_PADDING);
    }
}
