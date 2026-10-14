package dev.voidcraft.client.match;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class MatchResultsLayoutTest {
    @Test
    void wideSummaryCentersTheHeroBetweenTheTwoTeamPanels() {
        var layout = MatchResultsLayout.of(640, 360, 0, 0);
        var hero = layout.outcomeCard();
        var teams = layout.teamCards();
        assertTrue(layout.summaryWide());
        assertTrue(teams.get(0).right() < hero.x(), "left overview must sit beside the result");
        assertTrue(hero.right() < teams.get(1).x(), "right overview must sit beside the result");
        assertEquals(teams.get(0).y(), hero.y());
        assertEquals(teams.get(1).y(), hero.y());
        assertTrue(hero.height() >= 160, "the result needs space for its central medallion");
        assertEquals(56, layout.awardCards().get(0).height());
        assertTrue(layout.awardCards().stream().allMatch(card -> card.y() >= hero.bottom()));
    }

    @Test
    void wideSummaryNeedsRoomForHullDamageBeforeTheShotCounters() {
        for (int height = 240; height <= 360; height++) {
            var layout = MatchResultsLayout.of(640, height, 0, 0);
            if (layout.summaryWide()) {
                // Hull value begins at y+124 and is 13 pixels high; its divider is at y+139.
                assertTrue(layout.teamCards().get(0).height() - 29 >= 144,
                        "shots heading must clear the hull block at GUI height " + height);
            }
        }
        assertFalse(MatchResultsLayout.of(640, 308, 0, 0).summaryWide());
        assertTrue(MatchResultsLayout.of(640, 332, 0, 0).summaryWide());
    }

    @Test
    void compactSummaryPreservesADominantOutcomeAndTwoRowsOfFooterControls() {
        var layout = MatchResultsLayout.of(320, 240, 0, 0);
        assertFalse(layout.summaryWide());
        assertTrue(layout.outcomeCard().height() >= 50);
        assertEquals(44, layout.top() + layout.height() - layout.footerTop());
        assertTrue(layout.awardCards().stream().allMatch(card -> card.height() >= 24));
        assertEquals(layout.footerTop() + 2, layout.pageControls().get(0).y());
        assertEquals(layout.top() + layout.height() - 24, layout.tabs().get(0).y());
    }

    @Test
    void smallestGuiFitsRowsAndAllScrollPositionsReachTheLastRow() {
        var layout = MatchResultsLayout.of(320, 240, 2000, 9999);
        assertInsideLayout(layout);
        assertEquals(2000, layout.firstRow() + layout.visibleRows());
        assertTrue(layout.rowsTop() + layout.visibleRows() * MatchResultsLayout.ROW_HEIGHT
                <= layout.footerTop());
        var atStart = MatchResultsLayout.of(320, 240, 2000, -10);
        assertEquals(0, atStart.firstRow());
        var middle = MatchResultsLayout.of(320, 240, 2000, 1000);
        assertEquals(1000, middle.firstRow());
        assertEquals(0, MatchResultsLayout.of(320, 240, 0, 9999).firstRow());
        assertEquals(0, MatchResultsLayout.of(320, 240, 0, 9999).visibleRows());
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
    void summaryCardsStaySeparateAndInsideBodyAtCompactAndWideSizes() {
        for (int[] size : new int[][] {{320, 240}, {640, 360}, {1280, 720}}) {
            var layout = MatchResultsLayout.of(size[0], size[1], 0, 0);
            var cards = summaryCards(layout);
            assertEquals(7, cards.size());
            for (int i = 0; i < cards.size(); i++) {
                var card = cards.get(i);
                assertTrue(card.x() >= layout.left() && card.right() <= layout.left() + layout.width());
                assertTrue(card.y() >= layout.rowsTop() && card.bottom() <= layout.footerTop());
                for (int j = i + 1; j < cards.size(); j++) {
                    assertFalse(card.overlaps(cards.get(j)), "summary cards must not overlap");
                }
            }
        }
    }

    @Test
    void footerControlsAndTabsHaveDistinctRowsAndFitAcrossGuiRatios() {
        for (int[] size : new int[][] {{320, 240}, {640, 360}, {960, 240}, {320, 720}, {1280, 720}}) {
            var layout = MatchResultsLayout.of(size[0], size[1], 0, 0);
            var tabs = layout.tabs();
            assertEquals(3, tabs.size());
            for (int i = 0; i < tabs.size(); i++) {
                var tab = tabs.get(i);
                assertTrue(tab.x() >= layout.left() && tab.right() <= layout.closeButton().x());
                assertTrue(tab.y() >= layout.footerTop());
                assertTrue(tab.bottom() <= layout.top() + layout.height());
                if (i + 1 < tabs.size()) {
                    assertFalse(tab.overlaps(tabs.get(i + 1)));
                }
            }
            var close = layout.closeButton();
            assertTrue(close.right() <= layout.left() + layout.width());
            assertEquals(18, close.height());
            assertEquals(List.of(24, 24, 72), layout.pageControls().stream()
                    .map(MatchResultsLayout.Rect::width).toList());
            for (var control : layout.pageControls()) {
                assertTrue(control.x() >= layout.left());
                assertTrue(control.right() <= layout.left() + layout.width());
                assertTrue(control.bottom() <= layout.footerTop() + 18);
            }
        }
    }

    @Test
    void tableColumnsAdaptWithoutHidingCrewRowsOrSharingPixels() {
        for (int width : new int[] {160, 320, 640, 1920}) {
            var layout = MatchResultsLayout.table(width, 240, 64, 9999);
            assertEquals(64, layout.firstRow() + layout.visibleRows());
            assertEquals(24, layout.rowHeight());
            var columns = layout.columns();
            assertEquals(layout.width() >= 480 ? 6 : 5, columns.size());
            for (int i = 0; i < columns.size(); i++) {
                var column = columns.get(i);
                assertTrue(column.width() > 0);
                assertTrue(column.x() >= layout.left() && column.right() <= layout.left() + layout.width());
                if (i + 1 < columns.size()) {
                    assertTrue(column.right() < columns.get(i + 1).x());
                }
            }
        }
    }

    @Test
    void tableScrollClampsEmptyFirstAndLastPositions() {
        var empty = MatchResultsLayout.table(320, 240, 0, 400);
        assertEquals(0, empty.firstRow());
        assertEquals(0, empty.visibleRows());
        var first = MatchResultsLayout.table(320, 240, 64, -3);
        assertEquals(0, first.firstRow());
        var last = MatchResultsLayout.table(320, 240, 64, Integer.MAX_VALUE);
        assertEquals(64, last.firstRow() + last.visibleRows());
        assertTrue(last.visibleRows() >= 0);
    }

    private static List<MatchResultsLayout.Rect> summaryCards(MatchResultsLayout layout) {
        var cards = new ArrayList<MatchResultsLayout.Rect>();
        cards.add(layout.outcomeCard());
        cards.addAll(layout.teamCards());
        cards.addAll(layout.awardCards());
        return cards;
    }

    private static void assertInsideLayout(MatchResultsLayout layout) {
        assertTrue(layout.left() >= 0 && layout.top() >= 0);
        assertTrue(layout.left() + layout.width() <= 320);
        assertTrue(layout.top() + layout.height() <= 240);
    }
}
