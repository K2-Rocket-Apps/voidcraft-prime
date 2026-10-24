package dev.voidcraft.client.menu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class MenuButtonPlacementTest {

    /** The title screen's own reserved band: the version and copyright line. */
    private static final int TITLE_RESERVED = 12;

    /** Minecraft 1.20.1's {@code TitleScreen.init}, key for key. */
    private static List<Box> title(int width, int height) {
        int row = height / 4 + 48;
        List<Box> keys = new ArrayList<>();
        keys.add(new Box(width / 2 - 100, row, 200, 20));
        keys.add(new Box(width / 2 - 100, row + 24, 200, 20));
        keys.add(new Box(width / 2 - 100, row + 48, 200, 20));
        keys.add(new Box(width / 2 - 124, row + 84, 20, 20));
        keys.add(new Box(width / 2 - 100, row + 84, 98, 20));
        keys.add(new Box(width / 2 + 2, row + 84, 98, 20));
        keys.add(new Box(width / 2 + 104, row + 84, 20, 20));
        // The copyright line is a text key at the bottom right.
        keys.add(new Box(width - 198, height - 10, 196, 10));
        return keys;
    }

    /** Minecraft 1.20.1's {@code PauseScreen.createPauseMenu} grid: five rows, a quarter of the way down. */
    private static List<Box> pause(int width, int height) {
        int left = (width - 212) / 2;
        int top = (height - 120) / 4;
        List<Box> keys = new ArrayList<>();
        keys.add(new Box(left + 4, top + 4, 204, 20));
        for (int row = 1; row <= 3; row++) {
            keys.add(new Box(left + 4, top + 4 + 24 * row, 98, 20));
            keys.add(new Box(left + 110, top + 4 + 24 * row, 98, 20));
        }
        keys.add(new Box(left + 4, top + 100, 204, 20));
        return keys;
    }

    private static void assertFree(Box slot, int width, int height, List<Box> taken, int reserved) {
        assertTrue(slot.x() >= MenuButtonPlacement.EDGE && slot.y() >= MenuButtonPlacement.EDGE, slot.toString());
        assertTrue(slot.right() <= width - MenuButtonPlacement.EDGE, slot.toString());
        assertTrue(slot.bottom() <= height - MenuButtonPlacement.EDGE - reserved, slot + " in the reserved rows");
        assertTrue(slot.width() >= MenuButtonPlacement.MIN_WIDTH, slot.toString());
        assertEquals(MenuButtonPlacement.HEIGHT, slot.height());
        for (Box key : taken) {
            assertFalse(slot.crowds(key, MenuButtonPlacement.GAP - 1), slot + " crowds " + key);
        }
    }

    @Test
    void underTheTitleColumnAtTheOwnersGuiScale() {
        // 1920 by 1080 at GUI scale 4 (auto).
        List<Box> taken = title(480, 270);
        Box slot = MenuButtonPlacement.place(480, 270, taken, TITLE_RESERVED).orElseThrow();
        assertEquals(new Box(140, 223, 200, 20), slot);
        assertFree(slot, 480, 270, taken, TITLE_RESERVED);
    }

    @Test
    void freeOnTheTitleScreenAtEveryCommonScale() {
        int[][] guis = {{320, 240}, {426, 240}, {480, 270}, {640, 360}, {960, 540}, {1920, 1080}, {640, 480}};
        for (int[] gui : guis) {
            List<Box> taken = title(gui[0], gui[1]);
            Optional<Box> slot = MenuButtonPlacement.place(gui[0], gui[1], taken, TITLE_RESERVED);
            assertTrue(slot.isPresent(), gui[0] + "x" + gui[1]);
            assertFree(slot.get(), gui[0], gui[1], taken, TITLE_RESERVED);
        }
    }

    @Test
    void besideTheColumnWhenThereIsNoRoomUnderIt() {
        // 1280 by 720 at GUI scale 3: the copyright line leaves no row under Options and Quit.
        List<Box> taken = title(426, 240);
        Box slot = MenuButtonPlacement.place(426, 240, taken, TITLE_RESERVED).orElseThrow();
        assertEquals(new Box(317, 108, 98, 20), slot);
    }

    @Test
    void underThePauseMenuAtEveryCommonScale() {
        int[][] guis = {{320, 240}, {480, 270}, {640, 360}, {960, 540}};
        for (int[] gui : guis) {
            List<Box> taken = pause(gui[0], gui[1]);
            Box slot = MenuButtonPlacement.place(gui[0], gui[1], taken, 0).orElseThrow();
            assertFree(slot, gui[0], gui[1], taken, 0);
            int lowest = taken.stream().mapToInt(Box::bottom).max().orElseThrow();
            assertEquals(lowest + MenuButtonPlacement.GAP, slot.y(), gui[0] + "x" + gui[1]);
            assertEquals(204, slot.width());
        }
    }

    @Test
    void clearOfAnotherModsKeyUnderTheColumn() {
        List<Box> taken = new ArrayList<>(title(480, 270));
        // Another mod's key where ours would go.
        taken.add(new Box(140, 223, 200, 20));
        Box slot = MenuButtonPlacement.place(480, 270, taken, TITLE_RESERVED).orElseThrow();
        assertFree(slot, 480, 270, taken, TITLE_RESERVED);
    }

    @Test
    void noKeyWhenNoSlotIsFree() {
        List<Box> taken = List.of(new Box(0, 0, 320, 240));
        assertTrue(MenuButtonPlacement.place(320, 240, taken, 0).isEmpty());
    }
}
