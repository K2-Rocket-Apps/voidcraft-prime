package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Key;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Level;
import dev.voidcraft.client.tactical.holo.HoloLayout;
import dev.voidcraft.client.tactical.holo.HoloLayout.Box;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Nothing on the Tractor console lies over anything else, in any window. */
class TractorConsoleLayoutTest {

    /** Window sizes with the GUI scale, 1 to 4, each is played at. */
    static final int[][] WINDOWS = {{854, 480, 1}, {854, 480, 2}, {1280, 720, 2}, {1280, 720, 3}, {1366, 768, 2},
        {1920, 1080, 2}, {1920, 1080, 3}, {1920, 1080, 4}, {2560, 1440, 3}, {2560, 1440, 4}, {2560, 1600, 4},
        {3440, 1440, 4}, {3840, 2160, 4}, {1024, 1024, 2}};

    static HoloLayout window(int[] size) {
        return HoloLayout.of(size[0], size[1], size[2]);
    }

    @Test
    @DisplayName("every panel and key is inside the window, and no two share any of it")
    void apart() {
        for (int[] size : WINDOWS) {
            HoloLayout window = window(size);
            TractorConsoleLayout layout = TractorConsoleLayout.of(window);
            Map<String, Box> panels = new LinkedHashMap<>();
            panels.put("map", layout.map());
            panels.put("live", layout.live());
            panels.put("groups", layout.groups());
            panels.put("card", layout.card());
            panels.put("tiles", layout.tiles());
            panels.put("commands", window.commands());
            panels.put("bar", window.bar());
            apart(window, panels);
            Map<String, Box> keys = new LinkedHashMap<>();
            for (Key key : Key.values()) {
                keys.put(key.name(), layout.key(key));
            }
            for (Level level : Level.values()) {
                keys.put(level.name(), layout.level(level));
            }
            keys.put("strength", layout.strength());
            keys.put("length", layout.length());
            apart(window, keys);
        }
    }

    private static void apart(HoloLayout window, Map<String, Box> boxes) {
        List<Map.Entry<String, Box>> all = new ArrayList<>(boxes.entrySet());
        for (int a = 0; a < all.size(); a++) {
            Box box = all.get(a).getValue();
            assertTrue(box.x() >= 0 && box.y() >= 0 && box.right() <= window.width()
                    && box.bottom() <= window.height() && box.w() > 0 && box.h() > 0,
                    all.get(a) + " leaves " + window);
            for (int b = a + 1; b < all.size(); b++) {
                assertFalse(box.overlaps(all.get(b).getValue()), all.get(a) + " over " + all.get(b) + " in " + window);
            }
        }
    }

    @Test
    @DisplayName("twelve emitters are always on one page, and each tile and row is inside its panel, apart")
    void tilesAndRows() {
        for (int[] size : WINDOWS) {
            TractorConsoleLayout layout = TractorConsoleLayout.of(window(size));
            assertTrue(layout.tilesShown() >= 12, layout.tilesShown() + " tiles");
            assertTrue(layout.rowsShown() >= 3, layout.rowsShown() + " rows");
            List<Box> tiles = new ArrayList<>();
            for (int i = 0; i < layout.tilesShown(); i++) {
                tiles.add(layout.tile(i));
                assertTrue(inside(layout.tiles(), layout.tile(i)), "tile " + i + " leaves its panel");
                assertTrue(layout.tile(i).w() >= 86 && layout.tile(i).h() >= 38, layout.tile(i) + " is too small");
            }
            List<Box> rows = new ArrayList<>();
            for (int i = 0; i < layout.rowsShown(); i++) {
                rows.add(layout.row(i));
                assertTrue(inside(layout.groups(), layout.row(i)), "row " + i + " leaves its panel");
            }
            for (List<Box> boxes : List.of(tiles, rows)) {
                for (int a = 0; a < boxes.size(); a++) {
                    for (int b = a + 1; b < boxes.size(); b++) {
                        assertFalse(boxes.get(a).overlaps(boxes.get(b)), a + " over " + b);
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("the live picture is as wide as a film, 16 to 9, and never taller than the map")
    void film() {
        for (int[] size : WINDOWS) {
            TractorConsoleLayout layout = TractorConsoleLayout.of(window(size));
            Box screen = layout.screen();
            assertTrue(layout.map().h() + HoloLayout.GAP >= layout.live().h(), "the map gives way to the picture");
            assertEquals(16.0 / 9.0, screen.w() / (double) screen.h(), 0.03, screen.toString());
        }
    }

    private static boolean inside(Box outer, Box inner) {
        return inner.x() >= outer.x() && inner.y() >= outer.y() && inner.right() <= outer.right()
                && inner.bottom() <= outer.bottom();
    }
}
