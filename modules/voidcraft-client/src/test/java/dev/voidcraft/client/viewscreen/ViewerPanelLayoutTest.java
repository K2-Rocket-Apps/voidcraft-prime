package dev.voidcraft.client.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.schematic.SystemsDisplayLayout;
import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The viewer panel's layout audit (ADR-0078 D8), on the two consoles that host it — the viewscreen
 * console and the Captain's Viewer page — at every GUI size from the smallest Minecraft offers
 * (320×240 at the largest GUI scale) to 1080p at scale 1: every key is inside the panel, none overlaps
 * another, the title, the footer, the preview or the ship in the middle of the rose, every key is tall
 * enough to click, and every key's English label fits beside its shortcut digit.
 *
 * <p>Label widths are estimated from the vanilla font's advances (six pixels a capital, four a space,
 * nine an unmapped glyph such as the minus sign), which is what the Issue #162 audit found them to be;
 * the capture harness re-measures them with the client's own font.
 */
class ViewerPanelLayoutTest {

    /** Room kept clear either side of a centred label, so it never runs into the shortcut digit. */
    private static final int LABEL_MARGIN = 9;

    @Test
    @DisplayName("every control has a key")
    void everyControlHasAKey() {
        ViewerPanelLayout layout = ViewerPanelLayout.ofConsole(640, 360);
        assertEquals(ViewerControl.values().length, layout.keys().size());
        for (ViewerControl control : ViewerControl.values()) {
            Rect key = layout.keys().get(control);
            assertEquals(java.util.Optional.of(control),
                    layout.keyAt(key.x() + key.width() / 2.0, key.y() + key.height() / 2.0), control.name());
        }
        assertTrue(layout.keyAt(layout.ship().x() + 1, layout.ship().y() + 1).isEmpty(), "the ship is not a key");
    }

    @Test
    @DisplayName("the viewscreen console lays out cleanly at every GUI size")
    void theConsoleLaysOutCleanly() throws IOException {
        Map<String, String> lang = english();
        int checked = 0;
        for (int width = 320; width <= 1_920; width += width < 700 ? 7 : 41) {
            for (int height = 240; height <= 1_080; height += height < 500 ? 5 : 37) {
                Rect window = ViewerPanelLayout.consoleWindow(width, height);
                String at = "console " + width + "x" + height;
                assertTrue(window.within(new Rect(0, 0, width, height)), at + " window " + window);
                ViewerPanelLayout layout = ViewerPanelLayout.ofConsole(width, height);
                assertTrue(layout.area().within(window), at);
                audit(at, layout, lang);
                checked++;
            }
        }
        assertTrue(checked > 3_000, "swept " + checked);
    }

    @Test
    @DisplayName("the Captain's Viewer page lays out cleanly at every GUI size")
    void theCaptainPageLaysOutCleanly() throws IOException {
        Map<String, String> lang = english();
        for (int width = 320; width <= 1_920; width += width < 700 ? 7 : 41) {
            for (int height = 240; height <= 1_080; height += height < 500 ? 5 : 37) {
                SystemsDisplayLayout display = SystemsDisplayLayout.of(width, height);
                Rect area = ViewerPanelLayout.pageArea(display.viewport());
                ViewerPanelLayout layout =
                        ViewerPanelLayout.of(area.x(), area.y(), area.width(), area.height(), true);
                String at = "captain " + width + "x" + height;
                assertTrue(layout.area().within(display.viewport()), at);
                audit(at, layout, lang);
                assertFalse(display.viewerTab().overlaps(layout.area()), at + " the Viewer tab is not covered");
            }
        }
    }

    @Test
    @DisplayName("on an everyday GUI the console shows a preview of the main viewer beside or above its keys")
    void theConsoleShowsAPreview() {
        int[][] sizes = {{480, 270}, {640, 360}, {683, 384}, {960, 540}, {1_920, 1_080}};
        for (int[] size : sizes) {
            ViewerPanelLayout layout = ViewerPanelLayout.ofConsole(size[0], size[1]);
            assertTrue(layout.preview().isPresent(), size[0] + "x" + size[1]);
            assertTrue(layout.preview().get().width() >= ViewerPanelLayout.MIN_PREVIEW_WIDTH);
            assertEquals(ViewerPanelLayout.KEY_HEIGHT, layout.keys().get(ViewerControl.FWD).height(),
                    "full-height keys at " + size[0] + "x" + size[1]);
        }
    }

    private static void audit(String at, ViewerPanelLayout layout, Map<String, String> lang) {
        Rect area = layout.area();
        assertTrue(layout.title().within(area), at + " title");
        assertTrue(layout.footer().within(area), at + " footer");
        assertFalse(layout.title().overlaps(layout.footer()), at + " title over footer");
        layout.preview().ifPresent(preview -> {
            assertTrue(preview.within(area), at + " preview " + preview);
            assertTrue(preview.width() >= ViewerPanelLayout.MIN_PREVIEW_WIDTH, at + " preview " + preview);
            assertEquals(preview.width() * 9 / 16, preview.height(), 1, at + " preview is 16:9");
            assertFalse(preview.overlaps(layout.title()) || preview.overlaps(layout.footer()), at + " preview");
        });
        List<Map.Entry<ViewerControl, Rect>> keys = new ArrayList<>(layout.keys().entrySet());
        for (int i = 0; i < keys.size(); i++) {
            ViewerControl control = keys.get(i).getKey();
            Rect key = keys.get(i).getValue();
            String name = at + " " + control + " " + key;
            assertTrue(key.within(area), name + " leaves the panel " + area);
            assertTrue(key.height() >= ViewerPanelLayout.MIN_KEY_HEIGHT, name + " is too short to click");
            assertFalse(key.overlaps(layout.title()) || key.overlaps(layout.footer()), name + " under text");
            assertFalse(key.overlaps(layout.ship()), name + " over the ship");
            layout.preview().ifPresent(preview -> assertFalse(key.overlaps(preview), name + " over the preview"));
            for (int j = i + 1; j < keys.size(); j++) {
                assertFalse(key.overlaps(keys.get(j).getValue()), name + " over " + keys.get(j).getKey());
            }
            String label = lang.get(control.labelKey());
            assertTrue(label != null && !label.isBlank(), control.labelKey());
            int labelWidth = estimatedWidth(label);
            assertTrue(labelWidth <= key.width() - 2 * LABEL_MARGIN,
                    name + ": '" + label + "' (" + labelWidth + " px) does not clear its shortcut");
        }
        assertTrue(layout.ship().within(area), at + " ship");
    }

    /** The vanilla font's advance for the characters the viewer's English labels use. */
    private static int estimatedWidth(String text) {
        int width = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == ' ') {
                width += 4;
            } else if (c == 'I' || c == '1') {
                width += 4;
            } else if (c < 0x80) {
                width += 6;
            } else {
                width += 9;
            }
        }
        return width;
    }

    private static Map<String, String> english() throws IOException {
        return ViewerKeysTest.english();
    }
}
