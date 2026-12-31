package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.client.bridge.ConsoleSelectorLayout;
import dev.voidcraft.client.bridge.ConsoleSpacing;
import dev.voidcraft.client.bridge.EngineeringConsoleLayout;
import dev.voidcraft.client.bridge.ScienceConsoleLayout;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #272 (ADR-0071): the Engineering and Science selection keys fit their panels, overlap no other
 * key, and draw their labels whole in Minecraft's own font.
 */
class ConsoleSelectorLayoutTest {

    private static final VanillaFontWidths FONT = VanillaFontWidths.load();
    private static final JsonObject LANG = lang();
    /** Engineering's reactor-key label widths as its screen measures them, at Minecraft's widest. */
    private static final List<Integer> REACTOR_LABELS = List.of(60, 60, 60, 60, 60, 60, 60);

    private static List<EngineeringConsoleLayout.Rect> keys(ConsoleSelectorLayout selector) {
        return List.of(selector.previous(), selector.next(), selector.applyAll());
    }

    @Test
    @DisplayName("Engineering's selection keys sit on the right column's top row, clear of every other key")
    void engineeringKeysFit() {
        EngineeringConsoleLayout layout = EngineeringConsoleLayout.of(REACTOR_LABELS, 20, 24, 6, 40,
                FONT.width(text("voidcraft.engineering.panel.key")), FONT.width(text("voidcraft.warp.panel.key")), 0,
                240);
        ConsoleSelectorLayout selector = layout.selector();
        List<EngineeringConsoleLayout.Rect> others = new ArrayList<>(layout.reactorButtons());
        layout.allocationRows().forEach(row -> {
            others.add(row.low());
            others.add(row.high());
        });
        others.addAll(List.of(layout.powerKey(), layout.warpKey(), layout.transportersKey()));
        for (EngineeringConsoleLayout.Rect key : keys(selector)) {
            assertTrue(key.x() >= EngineeringConsoleLayout.RIGHT_X && key.right() <= layout.width()
                    - ConsoleSpacing.PANEL_PADDING, key + " leaves the right column");
            assertTrue(key.bottom() <= layout.allocationHeadingY(), key + " runs into the allocation heading");
            for (EngineeringConsoleLayout.Rect other : others) {
                assertFalse(key.overlaps(other), key + " overlaps " + other);
            }
        }
        assertKeysApart(selector);
        String label = text("voidcraft.engineering.selected", "9", "9");
        assertTrue(FONT.width(label) <= selector.left() - EngineeringConsoleLayout.RIGHT_X - 4,
                label + " fits left of the keys");
        assertLabelsFit(selector);
    }

    @Test
    void scanFocusRowFitsEveryRegionAndAuto() {
        int edge = ConsoleSpacing.PANEL_PADDING - 1;
        assertTrue(ScienceConsoleLayout.contactRows(240) == 5);
        assertTrue(ScienceConsoleLayout.contactRows(280) == 7);
        String[] names = {"bow_lower", "bow_upper", "mid_lower", "mid_upper", "stern_lower", "stern_upper", "auto"};
        for (int i = 0; i < names.length; i++) {
            var box = ScienceConsoleLayout.focusButton(i, 174);
            assertTrue(box.x() > edge);
            assertTrue(box.right() <= ScienceConsoleLayout.WIDTH - ConsoleSpacing.PANEL_PADDING);
            String key = "voidcraft.science.focus." + names[i];
            assertTrue(FONT.fits(LANG.get(key).getAsString(), box.width()), key);
            assertTrue(LANG.has(key + ".tooltip"));
            edge = box.right();
        }
    }

    @Test
    @DisplayName("Science's two MARK keys share one row inside the panel, and their labels fit (plan 3.1)")
    void scienceMarkKeysFit() {
        EngineeringConsoleLayout.Rect next = ScienceConsoleLayout.markButton(0, 200);
        EngineeringConsoleLayout.Rect clear = ScienceConsoleLayout.markButton(1, 200);
        assertTrue(next.x() >= ConsoleSpacing.PANEL_PADDING);
        assertTrue(clear.right() <= ScienceConsoleLayout.WIDTH - ConsoleSpacing.PANEL_PADDING);
        assertTrue(next.right() < clear.x(), "the keys do not overlap");
        assertTrue(FONT.fits("MARK FOR TACTICAL", next.width()));
        assertTrue(FONT.fits("CLEAR MARK", clear.width()));
    }

    @Test
    @DisplayName("Science's selection keys share the mode-button row, right of the three mode buttons")
    void scienceKeysFit() {
        ConsoleSelectorLayout selector = ScienceConsoleLayout.SELECTOR;
        for (EngineeringConsoleLayout.Rect key : keys(selector)) {
            assertTrue(key.right() <= ScienceConsoleLayout.WIDTH - ConsoleSpacing.PANEL_PADDING,
                    key + " leaves the panel");
            for (int mode = 0; mode < 3; mode++) {
                EngineeringConsoleLayout.Rect button = ScienceConsoleLayout.modeButton(mode);
                assertFalse(key.overlaps(button), key + " overlaps " + button);
                assertTrue(button.right() <= ScienceConsoleLayout.WIDTH - ConsoleSpacing.PANEL_PADDING);
            }
        }
        assertKeysApart(selector);
        for (String mode : List.of("passive", "active", "focused")) {
            String label = text("voidcraft.science.sensor_mode." + mode);
            assertTrue(FONT.fits(label, ScienceConsoleLayout.MODE_BUTTON_WIDTH), label + " fits its narrowed button");
        }
        String sensors = text("voidcraft.science.sensors");
        String selected = text("voidcraft.science.selected", "9", "9");
        int room = ScienceConsoleLayout.WIDTH - 2 * ConsoleSpacing.PANEL_PADDING;
        assertTrue(FONT.width(sensors) + 8 + FONT.width(selected) <= room, "the Sensors row holds both labels");
        assertLabelsFit(selector);
    }

    private static void assertKeysApart(ConsoleSelectorLayout selector) {
        List<EngineeringConsoleLayout.Rect> keys = keys(selector);
        for (int a = 0; a < keys.size(); a++) {
            for (int b = a + 1; b < keys.size(); b++) {
                assertFalse(keys.get(a).overlaps(keys.get(b)), keys.get(a) + " overlaps " + keys.get(b));
            }
        }
    }

    private static void assertLabelsFit(ConsoleSelectorLayout selector) {
        assertTrue(FONT.fits(text("voidcraft.console.select.previous"), selector.previous().width()));
        assertTrue(FONT.fits(text("voidcraft.console.select.next"), selector.next().width()));
        for (String key : List.of("voidcraft.console.apply_all.off", "voidcraft.console.apply_all.on")) {
            assertTrue(FONT.fits(text(key), selector.applyAll().width()), text(key) + " fits its switch");
        }
    }

    private static String text(String key, String... args) {
        assertTrue(LANG.has(key), "no English string for " + key);
        String pattern = LANG.get(key).getAsString();
        for (String arg : args) {
            pattern = pattern.replaceFirst("%s", arg);
        }
        return pattern;
    }

    private static JsonObject lang() {
        try (InputStream stream = ConsoleSelectorLayoutTest.class.getResourceAsStream(
                "/assets/voidcraft/lang/en_us.json")) {
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(reader).getAsJsonObject();
            }
        } catch (IOException unreadable) {
            throw new AssertionError(unreadable);
        }
    }
}
