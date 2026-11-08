package dev.voidcraft.client.schematic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The Master Systems Display's layout at every GUI size: nothing leaves the panel or the screen,
 * nothing overlaps, the hologram always has somewhere to go, and the ship-alert strip has room.
 */
class SystemsDisplayLayoutTest {

    @Test
    @DisplayName("from a postage stamp to 1080p at scale 1, every rectangle is inside the panel and none overlap")
    void everySizeLaysOutCleanly() {
        int checked = 0;
        for (int width = 1; width <= 1_920; width += width < 400 ? 3 : 29) {
            for (int height = 1; height <= 1_080; height += height < 300 ? 3 : 31) {
                SystemsDisplayLayout layout = SystemsDisplayLayout.of(width, height);
                String at = width + "x" + height;
                Rect screen = new Rect(0, 0, width, height);
                Rect panel = layout.panel();
                assertTrue(panel.width() > 0 && panel.height() > 0, at);
                assertTrue(panel.within(screen), at + " panel " + panel);
                assertTrue(layout.titleBar().within(panel), at);
                assertTrue(layout.viewport().within(panel), at + " viewport " + layout.viewport());
                assertTrue(layout.stage().width() > 0 && layout.stage().height() > 0, at + " the stage is never empty");
                assertTrue(layout.stage().within(layout.viewport()), at + " stage " + layout.stage());
                assertEquals(SystemsDisplayMode.values().length, layout.tabs().size(), at);
                List<Rect> tabs = layout.tabs();
                for (int i = 0; i < tabs.size(); i++) {
                    assertTrue(tabs.get(i).within(panel) || tabs.get(i).width() == 0 || tabs.get(i).height() == 0,
                            at + " tab " + i + " " + tabs.get(i));
                    if (i > 0) {
                        assertTrue(tabs.get(i).x() >= tabs.get(i - 1).right(), at + " tabs " + (i - 1) + "," + i);
                    }
                    if (tabs.get(i).height() > 0 && layout.viewport().height() > 1) {
                        assertFalse(tabs.get(i).overlaps(layout.viewport()), at + " tab over the hologram");
                    }
                }
                // ADR-0078 D8: the Captain's Viewer page has its own tab, after the modes' and clear of them.
                Rect viewerTab = layout.viewerTab();
                if (viewerTab.width() > 0 && viewerTab.height() > 0) {
                    assertTrue(viewerTab.within(panel), at + " viewer tab " + viewerTab);
                    assertTrue(viewerTab.x() >= tabs.get(tabs.size() - 1).right(), at + " viewer tab after the modes");
                    if (layout.viewport().height() > 1) {
                        assertFalse(viewerTab.overlaps(layout.viewport()), at + " viewer tab over the hologram");
                    }
                }
                Rect crewTab = layout.crewTab();
                if (crewTab.width() > 0 && crewTab.height() > 0) {
                    assertTrue(crewTab.within(panel), at + " crew tab " + crewTab);
                    assertTrue(crewTab.x() >= viewerTab.right(), at + " crew tab after the viewer");
                    if (layout.viewport().height() > 1) {
                        assertFalse(crewTab.overlaps(layout.viewport()), at + " crew tab over the hologram");
                    }
                }
                for (Rect chip : layout.chips()) {
                    assertTrue(chip.within(layout.viewport()), at + " chip " + chip);
                    layout.card().ifPresent(card -> assertFalse(chip.overlaps(card), at + " chip over card"));
                    assertFalse(chip.overlaps(layout.stage()), at + " chip over the stage");
                }
                for (int i = 1; i < layout.chips().size(); i++) {
                    assertFalse(layout.chips().get(i).overlaps(layout.chips().get(i - 1)), at + " chips overlap");
                }
                layout.card().ifPresent(card -> {
                    assertTrue(card.within(layout.viewport()), at + " card " + card);
                    assertFalse(card.overlaps(layout.stage()), at + " card over the stage");
                });
                checked++;
            }
        }
        assertTrue(checked > 10_000, "the sweep covered " + checked + " sizes");
    }

    @Test
    @DisplayName("the stage's footer — note, deck and hint — stays inside the stage and never overlaps itself")
    void footerNeverOverlaps() {
        // The widths of the English note, deck line and hint, and the longest a translation is likely to be.
        int[][] texts = {{0, 0, 0}, {140, 0, 262}, {70, 120, 262}, {140, 140, 262}, {300, 300, 520}, {140, 0, 0}};
        int checked = 0;
        for (int width = 1; width <= 1_920; width += width < 400 ? 3 : 29) {
            for (int height = 1; height <= 1_080; height += height < 300 ? 3 : 31) {
                SystemsDisplayLayout layout = SystemsDisplayLayout.of(width, height);
                Rect stage = layout.stage();
                for (int[] text : texts) {
                    StageFooter footer = StageFooter.place(stage, text[0], text[1], text[2]);
                    List<StageFooter.Line> lines = footer.lines();
                    for (int i = 0; i < lines.size(); i++) {
                        StageFooter.Line line = lines.get(i);
                        Rect box = new Rect(line.x(), line.y(), line.width(), StageFooter.ROW);
                        String at = width + "x" + height + " " + line;
                        assertTrue(box.within(stage), at + " leaves the stage " + stage);
                        for (Rect chip : layout.chips()) {
                            assertFalse(box.overlaps(chip), at + " under a chip");
                        }
                        layout.card().ifPresent(card -> assertFalse(box.overlaps(card), at + " under the card"));
                        for (int j = i + 1; j < lines.size(); j++) {
                            assertFalse(line.overlaps(lines.get(j)), at + " over " + lines.get(j));
                        }
                    }
                    checked++;
                }
            }
        }
        assertTrue(checked > 60_000, "the sweep covered " + checked + " layouts");
    }

    @Test
    @DisplayName("at every common GUI size the panel leaves the alert strip its header and a row below it")
    void roomForTheAlertStrip() {
        // The GUI sizes the Issue #161 review found the strip missing at, and the everyday ones.
        int[][] sizes = {{427, 240}, {480, 270}, {640, 360}, {341, 256}, {320, 240}, {683, 384}, {960, 540},
            {1_920, 1_080}, {640, 480}, {800, 450}};
        for (int[] size : sizes) {
            SystemsDisplayLayout layout = SystemsDisplayLayout.of(size[0], size[1]);
            int below = size[1] - layout.panel().bottom();
            assertTrue(below >= SystemsDisplayLayout.STRIP_RESERVE - 2,
                    size[0] + "x" + size[1] + " leaves " + below + " under the panel");
        }
    }

    @Test
    @DisplayName("on an everyday GUI the hologram's stage is most of the panel")
    void theHologramIsTheCentrepiece() {
        SystemsDisplayLayout layout = SystemsDisplayLayout.of(640, 360);
        // One chip per mode after the overview: seven since ADR-0158's Defense mode.
        assertEquals(7, layout.chips().size());
        assertTrue(layout.card().isPresent());
        double share = (double) layout.stage().width() * layout.stage().height()
                / ((double) layout.panel().width() * layout.panel().height());
        assertTrue(share > 0.5, "the stage is " + Math.round(share * 100) + "% of the panel");
    }

    @Test
    @DisplayName("narrow panels drop the card first, then the chips, and keep the hologram")
    void narrowPanelsDegrade() {
        SystemsDisplayLayout medium = SystemsDisplayLayout.of(360, 300);
        assertTrue(medium.card().isEmpty(), "no card below its width");
        assertFalse(medium.chips().isEmpty(), "chips still fit");
        SystemsDisplayLayout narrow = SystemsDisplayLayout.of(240, 300);
        assertTrue(narrow.chips().isEmpty());
        assertTrue(narrow.stage().width() > 200, "the hologram takes the width");
    }
}
