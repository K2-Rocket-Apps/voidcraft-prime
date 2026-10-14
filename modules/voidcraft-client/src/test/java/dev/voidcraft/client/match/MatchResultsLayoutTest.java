package dev.voidcraft.client.match;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MatchResultsLayoutTest {
    @Test
    void smallestGuiFitsRowsAndAllScrollPositionsReachTheLastRow() {
        var layout = MatchResultsLayout.of(320, 240, 2000, 9999);
        assertTrue(layout.left() >= 0 && layout.top() >= 0);
        assertTrue(layout.left() + layout.width() <= 320);
        assertTrue(layout.top() + layout.height() <= 240);
        assertEquals(2000, layout.firstRow() + layout.visibleRows());
        assertTrue(layout.rowsTop() + layout.visibleRows() * MatchResultsLayout.ROW_HEIGHT
                <= layout.footerTop());
    }

    @Test
    void wideGuiKeepsNumberColumnAndLabelColumnSeparate() {
        var layout = MatchResultsLayout.of(1920, 1080, 100, -1);
        assertEquals(0, layout.firstRow());
        assertTrue(layout.labelWidth() >= 120);
        assertTrue(layout.valueWidth() >= 120);
        assertTrue(layout.valueLeft() > layout.left() + 8 + layout.labelWidth());
    }

    @Test
    void summaryBannerBothTeamsAndFourAwardsFitTheMinimumGui() {
        var layout = MatchResultsLayout.of(320, 240, 0, 0);
        var cards = new java.util.ArrayList<MatchResultsLayout.Rect>();
        cards.add(layout.outcomeCard());
        cards.addAll(layout.teamCards());
        cards.addAll(layout.awardCards());
        assertEquals(7, cards.size());
        for (int i = 0; i < cards.size(); i++) {
            var card = cards.get(i);
            assertTrue(card.x() >= layout.left() && card.right() <= layout.left() + layout.width());
            assertTrue(card.y() >= layout.rowsTop() && card.bottom() <= layout.footerTop());
            for (int j = i + 1; j < cards.size(); j++) {
                assertTrue(!card.overlaps(cards.get(j)));
            }
        }
    }

    @Test
    void tableColumnsAdaptWithoutHidingCrewRowsOrSharingPixels() {
        for (int width : new int[] {320, 640}) {
            var layout = MatchResultsLayout.table(width, 240, 64, 9999);
            assertEquals(64, layout.firstRow() + layout.visibleRows());
            var columns = layout.columns();
            assertEquals(width == 320 ? 5 : 6, columns.size());
            for (int i = 0; i < columns.size(); i++) {
                var column = columns.get(i);
                assertTrue(column.x() >= layout.left() && column.right() <= layout.left() + layout.width());
                if (i + 1 < columns.size()) {
                    assertTrue(column.right() < columns.get(i + 1).x());
                }
            }
        }
    }
}
