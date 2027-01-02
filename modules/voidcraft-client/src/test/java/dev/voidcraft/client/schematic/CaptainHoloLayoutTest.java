package dev.voidcraft.client.schematic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.schematic.CaptainHoloLayout.Key;
import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import dev.voidcraft.client.tactical.holo.HoloLayout.Box;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The Captain's second console's geometry at the common window sizes and some odd ones, at GUI scales 1 to 4 and at 5
 * and 6 wherever Minecraft can use them: nothing leaves the window, none of the pages, chips, card, drone key,
 * AUTHORIZE key or foot keys sit on one another, and the ship's stage is clear of the chips and the card, in the
 * layout's own units and again in GUI pixels, where the mouse and the gamepad meet them.
 */
class CaptainHoloLayoutTest {

    private static final int[][] WINDOWS = {
        {640, 360}, {854, 480}, {1280, 720}, {1600, 900}, {1920, 1080}, {2560, 1440}, {3200, 1800}, {3840, 2160},
        {3440, 1440}, {1080, 1920},
    };

    /** The highest GUI scale the console is held to. */
    private static final int LARGEST_SCALE = 6;

    static Stream<Arguments> windows() {
        List<Arguments> all = new ArrayList<>();
        for (int[] window : WINDOWS) {
            for (int scale = 1; scale <= LARGEST_SCALE; scale++) {
                // Past 4, only where the window is large enough for Minecraft to give that scale.
                if (scale > 4 && effectiveScale(scale, window[0], window[1]) != scale) {
                    continue;
                }
                for (boolean full : new boolean[] {false, true}) {
                    all.add(Arguments.of(window[0], window[1], scale, full));
                }
            }
        }
        return all.stream();
    }

    /**
     * The GUI scale Minecraft actually uses for a requested one: it raises the scale only while the GUI stays at least
     * 320 by 240 ({@code Window.calculateScale}).
     */
    static int effectiveScale(int requested, int width, int height) {
        int scale = 1;
        while (scale != requested && scale < width && scale < height && width / (scale + 1) >= 320
                && height / (scale + 1) >= 240) {
            scale++;
        }
        return scale;
    }

    @Test
    @DisplayName("GUI scales 5 and 6 are held on the windows large enough for them")
    void largeScalesAreCovered() {
        List<String> large = new ArrayList<>();
        windows().forEach(arguments -> {
            Object[] values = arguments.get();
            if ((int) values[2] > 4) {
                large.add(values[0] + "x" + values[1] + "@" + values[2]);
            }
        });
        for (String window : List.of("2560x1440@5", "2560x1440@6", "3200x1800@6", "3840x2160@5", "3840x2160@6")) {
            assertTrue(large.contains(window), window + " is in " + large);
        }
    }

    @ParameterizedTest(name = "{0}x{1} at GUI scale {2}, full {3}")
    @MethodSource("windows")
    @DisplayName("every place is inside the window and no two of them overlap, in units")
    void unitsHold(int width, int height, int scale, boolean full) {
        CaptainHoloLayout layout = CaptainHoloLayout.of(width, height, scale, full);
        Box window = new Box(0, 0, layout.window().width(), layout.window().height());
        Map<String, Box> places = places(layout);
        for (Map.Entry<String, Box> place : places.entrySet()) {
            Box box = place.getValue();
            assertTrue(box.w() > 0 && box.h() > 0, place.getKey() + " has room: " + box);
            assertTrue(inside(box, window), place.getKey() + " " + box + " is inside the window " + window);
        }
        List<Map.Entry<String, Box>> list = new ArrayList<>(places.entrySet());
        for (int i = 0; i < list.size(); i++) {
            for (int j = i + 1; j < list.size(); j++) {
                assertFalse(list.get(i).getValue().overlaps(list.get(j).getValue()),
                        list.get(i).getKey() + " " + list.get(i).getValue() + " overlaps " + list.get(j).getKey()
                                + " " + list.get(j).getValue());
            }
        }
        assertTrue(layout.stage().w() > 0 && layout.stage().h() > 0, "the stage has room");
        assertTrue(inside(layout.stage(), layout.table()), "the stage is inside the table");
        assertTrue(inside(layout.table(), window), "the table is inside the window");
        for (Box chip : layout.chips()) {
            assertFalse(chip.overlaps(layout.stage()), "the stage is clear of the chip " + chip);
        }
        layout.card().ifPresent(card -> assertFalse(card.overlaps(layout.stage()), "the stage is clear of the card"));
        layout.card().ifPresent(card -> assertFalse(card.overlaps(layout.table()), "the table is clear of the card"));
        for (Box key : layout.keys()) {
            assertTrue(inside(key, layout.foot()), "the key " + key + " is on the foot " + layout.foot());
        }
        assertFalse(layout.foot().overlaps(layout.table()), "the foot is under the table");
        assertEquals(SystemsDisplayMode.values().length + 2, layout.pages().size());
        assertEquals(Key.values().length, layout.keys().size());
        assertEquals(full, layout.full());
        assertEquals(full ? 0 : SystemsDisplayMode.values().length - 1, layout.chips().size());
        assertEquals(full, layout.card().isEmpty());
    }

    @ParameterizedTest(name = "{0}x{1} at GUI scale {2}, full {3}")
    @MethodSource("windows")
    @DisplayName("the same holds in GUI pixels at the scale Minecraft really uses")
    void guiPixelsHold(int width, int height, int requested, boolean full) {
        int scale = effectiveScale(requested, width, height);
        CaptainHoloLayout layout = CaptainHoloLayout.of(width, height, scale, full);
        Rect screen = new Rect(0, 0, (int) Math.ceil(width / (double) scale), (int) Math.ceil(height / (double) scale));
        Map<String, Rect> rects = new LinkedHashMap<>();
        places(layout).forEach((name, box) -> rects.put(name, layout.gui(box)));
        for (Map.Entry<String, Rect> rect : rects.entrySet()) {
            assertTrue(rect.getValue().width() > 0 && rect.getValue().height() > 0,
                    rect.getKey() + " has room in GUI pixels: " + rect.getValue());
            assertTrue(rect.getValue().within(screen), rect.getKey() + " " + rect.getValue() + " is on the screen "
                    + screen);
        }
        List<Map.Entry<String, Rect>> list = new ArrayList<>(rects.entrySet());
        for (int i = 0; i < list.size(); i++) {
            for (int j = i + 1; j < list.size(); j++) {
                assertFalse(list.get(i).getValue().overlaps(list.get(j).getValue()),
                        list.get(i).getKey() + " " + list.get(i).getValue() + " overlaps " + list.get(j).getKey()
                                + " " + list.get(j).getValue());
            }
        }
        Rect stage = layout.gui(layout.stage());
        assertTrue(stage.width() > 0 && stage.height() > 0, "the stage has room in GUI pixels");
        for (Box chip : layout.chips()) {
            assertFalse(layout.gui(chip).overlaps(stage), "the stage is clear of the chip in GUI pixels");
        }
        layout.card().ifPresent(card -> assertFalse(layout.gui(card).overlaps(stage),
                "the stage is clear of the card in GUI pixels"));

        SystemsDisplayLayout display = layout.display();
        assertTrue(display.panel().within(screen), "the panel is on the screen");
        assertEquals(stage, display.stage());
        assertEquals(layout.gui(layout.table()), display.viewport());
        assertEquals(SystemsDisplayMode.values().length, display.tabs().size());
        assertEquals(layout.gui(layout.pages().get(SystemsDisplayMode.values().length)), display.viewerTab());
        assertEquals(layout.gui(layout.pages().get(SystemsDisplayMode.values().length + 1)), display.crewTab());
        assertEquals(layout.chips().size(), display.chips().size());
        assertEquals(layout.card().isPresent(), display.card().isPresent());
        assertTrue(display.titleBar().within(display.panel()), "the title bar is on the panel");
        assertTrue(display.viewport().within(display.panel()), "the viewport is on the panel");
    }

    private static Map<String, Box> places(CaptainHoloLayout layout) {
        Map<String, Box> places = new LinkedHashMap<>();
        places.put("title", layout.title());
        for (int i = 0; i < layout.pages().size(); i++) {
            places.put("page " + i, layout.pages().get(i));
        }
        for (int i = 0; i < layout.chips().size(); i++) {
            places.put("chip " + i, layout.chips().get(i));
        }
        layout.card().ifPresent(card -> places.put("card", card));
        places.put("drones", layout.drones());
        places.put("authorize", layout.authorize());
        for (Key key : Key.values()) {
            places.put("key " + key, layout.key(key));
        }
        return places;
    }

    private static boolean inside(Box box, Box bounds) {
        return box.x() >= bounds.x() && box.y() >= bounds.y() && box.right() <= bounds.right()
                && box.bottom() <= bounds.bottom();
    }
}
