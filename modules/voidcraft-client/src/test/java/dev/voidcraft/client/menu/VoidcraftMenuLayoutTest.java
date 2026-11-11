package dev.voidcraft.client.menu;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class VoidcraftMenuLayoutTest {

    /** 1920x1080 at GUI scale 4, 1280x720 at scale 2, and 1280x720 at scale 1; then the smallest GUI. */
    private static final int[][] GUIS = {{480, 270}, {640, 360}, {1280, 720}, {320, 240}};

    private static void assertApart(List<Box> boxes) {
        for (int first = 0; first < boxes.size(); first++) {
            for (int second = first + 1; second < boxes.size(); second++) {
                assertFalse(boxes.get(first).overlaps(boxes.get(second)),
                        boxes.get(first) + " overlaps " + boxes.get(second));
            }
        }
    }

    @Test
    void thePanelsPartsLieInsideItAndApart() {
        for (int[] gui : GUIS) {
            VoidcraftMenuLayout layout = VoidcraftMenuLayout.of(gui[0], gui[1]);
            assertTrue(new Box(0, 0, gui[0], gui[1]).contains(layout.panel()));
            List<Box> parts = List.of(layout.header(), layout.nav(), layout.content(), layout.scrollbar(),
                    layout.footer());
            parts.forEach(part -> assertTrue(layout.panel().contains(part), part + " leaves the panel"));
            assertApart(parts);
            assertTrue(layout.footer().contains(layout.done()));
            assertTrue(layout.done().width() >= 64 && layout.done().height() >= 16);
        }
    }

    @Test
    void everySectionHasANavigationKeyAndTheyFitTheColumn() {
        for (int[] gui : GUIS) {
            VoidcraftMenuLayout layout = VoidcraftMenuLayout.of(gui[0], gui[1]);
            List<Box> keys = layout.navKeys();
            assertEquals(MenuSection.values().length, keys.size());
            List<Box> all = new ArrayList<>(keys);
            all.addAll(layout.navHeadings());
            assertEquals(MenuSection.groupHeadings(), layout.navHeadings().size());
            assertTrue(layout.navMaxScroll() >= 0);
            all.forEach(box -> assertTrue(box.y() >= layout.nav().y()
                    && box.bottom() <= layout.nav().bottom() + layout.navMaxScroll(), box.toString()));
            assertApart(all);
            keys.forEach(key -> assertTrue(key.height() >= 16 && key.width() >= 88, key.toString()));
        }
    }

    @Test
    void graphicsAndAllOtherKeysCanBeScrolledIntoView() {
        assertTrue(List.of(MenuSection.values()).contains(MenuSection.GRAPHICS));
        for (int[] gui : GUIS) {
            VoidcraftMenuLayout layout = VoidcraftMenuLayout.of(gui[0], gui[1]);
            for (Box key : layout.navKeys()) {
                int offset = Math.min(layout.navMaxScroll(), Math.max(0, key.bottom() - layout.nav().bottom()));
                assertTrue(key.y() - offset >= layout.nav().y());
                assertTrue(key.bottom() - offset <= layout.nav().bottom());
            }
        }
    }

    @Test
    void labelsSitBesideTheirControlsFromTheOwnersGuiUp() {
        for (int[] gui : new int[][] {{480, 270}, {640, 360}, {1280, 720}}) {
            VoidcraftMenuLayout layout = VoidcraftMenuLayout.of(gui[0], gui[1]);
            assertFalse(layout.stacked(), gui[0] + "x" + gui[1]);
            Box label = layout.label(layout.content().y(), 1);
            Box control = layout.control(layout.content().y());
            assertFalse(label.overlaps(control));
            assertTrue(layout.labelWidth() >= 100);
            assertTrue(layout.controlWidth() >= 160, "control width " + layout.controlWidth());
            assertTrue(layout.content().contains(label) && layout.content().contains(control));
        }
    }

    @Test
    void theSmallestGuiStacksEachLabelOverItsControl() {
        VoidcraftMenuLayout layout = VoidcraftMenuLayout.of(320, 240);
        assertTrue(layout.stacked());
        assertEquals(layout.content().x(), layout.controlX());
        assertEquals(layout.content().width(), layout.controlWidth());
    }

    @Test
    void aRowOfKeysSharesTheControlColumnWithoutSharingPixels() {
        for (int[] gui : GUIS) {
            VoidcraftMenuLayout layout = VoidcraftMenuLayout.of(gui[0], gui[1]);
            for (int parts = 1; parts <= 3; parts++) {
                List<Box> keys = layout.controls(layout.content().y(), parts);
                assertEquals(parts, keys.size());
                assertApart(keys);
                for (Box key : keys) {
                    assertTrue(key.x() >= layout.controlX() && key.right() <= layout.content().right());
                    assertTrue(key.width() >= 50, gui[0] + "x" + gui[1] + " " + parts + " keys: " + key);
                }
            }
        }
    }

    @Test
    void aPageScrollsExactlyAsFarAsItIsTallerThanItsColumn() {
        VoidcraftMenuLayout layout = VoidcraftMenuLayout.of(480, 270);
        assertEquals(0, layout.maxScroll(layout.content().height()));
        assertEquals(0, layout.maxScroll(10));
        assertEquals(120, layout.maxScroll(layout.content().height() + 120));
    }

    @Test
    void refusesAGuiSmallerThanMinecraftLaysOut() {
        assertThrows(IllegalArgumentException.class, () -> VoidcraftMenuLayout.of(300, 240));
    }
}
