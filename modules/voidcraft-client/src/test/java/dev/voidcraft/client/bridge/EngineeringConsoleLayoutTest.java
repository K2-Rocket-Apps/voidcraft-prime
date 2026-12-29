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
        return layout(widths, width(low), width(high), 0, 240);
    }

    private static EngineeringConsoleLayout layout(List<Integer> widths, int low, int high, int notes, int screen) {
        return EngineeringConsoleLayout.of(widths, low, high, 6, width("STANDBY"), width("POWER"), width("WARP"),
                notes, screen);
    }

    /** Every key on the panel, whichever part of the screen puts it there. */
    private static List<EngineeringConsoleLayout.Rect> keys(EngineeringConsoleLayout layout) {
        List<EngineeringConsoleLayout.Rect> keys = new ArrayList<>(layout.reactorButtons());
        layout.allocationRows().forEach(row -> keys.addAll(List.of(row.low(), row.high())));
        keys.addAll(List.of(layout.transportersKey(), layout.powerKey(), layout.warpKey(),
                layout.selector().previous(), layout.selector().next(), layout.selector().applyAll()));
        return keys;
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

    @Test
    @DisplayName("no two keys on the console share a pixel, and every one is on the panel")
    void noKeyLiesOnAnother() {
        // WARP and POWER once lay on the reactor picker: a press on POWER chose another reactor.
        EngineeringConsoleLayout layout = layout(ENGLISH, "Low", "High");
        List<EngineeringConsoleLayout.Rect> keys = keys(layout);
        for (int i = 0; i < keys.size(); i++) {
            assertTrue(keys.get(i).x() >= 0 && keys.get(i).right() <= layout.width(), "key " + i + " is on the panel");
            assertTrue(keys.get(i).y() >= 0 && keys.get(i).bottom() <= layout.height(),
                    "key " + i + " is on the panel");
            for (int j = i + 1; j < keys.size(); j++) {
                assertFalse(keys.get(i).overlaps(keys.get(j)), i + " overlaps " + j);
            }
        }
    }

    @Test
    @DisplayName("the title and the reactor picker's label have room beside their keys")
    void titleRowHasRoomForItsWords() {
        EngineeringConsoleLayout layout = layout(ENGLISH, "Low", "High");
        assertTrue(layout.titleWidth() >= width("Engineering"), "title gets " + layout.titleWidth());
        int label = layout.selector().left() - EngineeringConsoleLayout.RIGHT_X - 4;
        assertTrue(label >= width("Reactor 10/12"), "picker label gets " + label);
    }

    @Test
    @DisplayName("notes get the lines the screen has room for, under every key and inside the panel")
    void notesFitUnderTheKeys() {
        List<Integer> widths = ENGLISH.stream().map(EngineeringConsoleLayoutTest::width).toList();
        for (int screen : new int[] {240, 270, 300, 450}) {
            for (int notes = 0; notes <= 8; notes++) {
                EngineeringConsoleLayout layout = layout(widths, width("Low"), width("High"), notes, screen);
                String at = notes + " notes on " + screen + ": ";
                assertTrue(layout.height() <= screen, at + layout.height());
                assertTrue(layout.noteLines() <= notes, at + layout.noteLines());
                assertTrue(layout.noteLines() >= Math.min(notes, 2), at + "the two worst always show");
                int bottom = layout.notesY() + layout.noteLines() * EngineeringConsoleLayout.NOTE_PITCH;
                assertTrue(layout.noteLines() == 0 || bottom <= layout.height() - ConsoleSpacing.PANEL_PADDING, at);
                for (EngineeringConsoleLayout.Rect key : keys(layout)) {
                    assertTrue(key.bottom() <= layout.notesY(), at + "a key ends at " + key.bottom());
                }
            }
        }
        assertEquals(8, layout(widths, width("Low"), width("High"), 8, 300).noteLines(), "all of them where they fit");
    }

    @Test
    @DisplayName("with less room than notes the most severe are kept, in their own order")
    void theWorstNotesAreKept() {
        assertEquals(List.of(1, 3), EngineeringConsoleLayout.notesShown(List.of(0, 3, 1, 2, 1), 2));
        assertEquals(List.of(0, 1), EngineeringConsoleLayout.notesShown(List.of(0, 0, 0), 2), "the earlier of equals");
        assertEquals(List.of(0, 1, 2), EngineeringConsoleLayout.notesShown(List.of(0, 2, 1), 9));
        assertEquals(List.of(), EngineeringConsoleLayout.notesShown(List.of(3), 0));
    }
}
