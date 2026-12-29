package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.EngineeringConsoleLayout.Rect;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The scanner's screen fits the smallest screen, and its scope shows a field the way it lies. */
class WarpScanLayoutTest {

    @Test
    @DisplayName("on a 427 by 240 screen all of it is on the panel and nothing lies on anything else")
    void everythingHasItsOwnPlace() {
        assertTrue(WarpScanLayout.WIDTH <= 427 && WarpScanLayout.HEIGHT <= 240);
        WarpScanLayout layout = WarpScanLayout.of();
        List<Rect> parts = new ArrayList<>(layout.rows());
        parts.addAll(List.of(layout.back(), layout.scope(), layout.card(), layout.intercept(), layout.answer()));
        for (int i = 0; i < parts.size(); i++) {
            Rect part = parts.get(i);
            assertTrue(part.x() >= WarpScanLayout.EDGE && part.right() <= WarpScanLayout.WIDTH - WarpScanLayout.EDGE
                    && part.y() >= 0 && part.bottom() <= WarpScanLayout.HEIGHT - WarpScanLayout.EDGE,
                    part + " is on the panel");
            for (int j = i + 1; j < parts.size(); j++) {
                assertFalse(part.overlaps(parts.get(j)), part + " lies on " + parts.get(j));
            }
        }
        assertEquals(WarpScanLayout.ROWS, layout.rows().size());
        assertEquals(layout.scope().width(), layout.scope().height(), "the scope is round");
        assertTrue(layout.card().height() >= 60, "a heading and five lines, got " + layout.card().height());
        assertTrue(layout.answer().height() >= 3 + 4 * 9 - 1, "two lines of time and two of what comes next");
    }

    @Test
    @DisplayName("north is up, east is right, and the rim is as far as the scanner reads")
    void aFieldIsDrawnTheWayItLies() {
        assertArrayEquals(new double[] {0, -1}, WarpScanLayout.place(0, 10_000, 10_000), 1e-9);
        assertArrayEquals(new double[] {1, 0}, WarpScanLayout.place(90, 10_000, 10_000), 1e-9);
        assertArrayEquals(new double[] {0, 0.5}, WarpScanLayout.place(180, 2_500, 10_000), 1e-9);
        assertArrayEquals(new double[] {-1, 0}, WarpScanLayout.place(270, 90_000, 10_000), 1e-9);
        assertEquals(0, WarpScanLayout.out(500, 0), "a scanner with no reach puts everything in the middle");
    }

    @Test
    @DisplayName("a field draws the grid in toward itself, a fuller one harder, and the far grid not at all")
    void theGridBendsTowardAField() {
        double[] full = {0.1, 0};
        double[] half = {0.1, 0};
        double[] far = {-0.95, 0};
        assertTrue(WarpScanLayout.bend(full, List.of(new double[] {0.3, 0, 1})) > 0.3);
        WarpScanLayout.bend(half, List.of(new double[] {0.3, 0, 0.5}));
        assertTrue(full[0] > half[0] && half[0] > 0.1 && full[0] < 0.3, full[0] + " and " + half[0]);
        assertEquals(0, full[1], 1e-12, "straight toward it");
        WarpScanLayout.bend(far, List.of(new double[] {0.3, 0, 1}));
        assertEquals(-0.95, far[0], 1e-3, "less than a tenth of a pixel on the scope");
        double[] alone = {0.4, 0.2};
        assertEquals(0, WarpScanLayout.bend(alone, List.of()));
        assertArrayEquals(new double[] {0.4, 0.2}, alone);
    }

    @Test
    @DisplayName("the grid never folds: points in line with a field stay in their order, however full it is")
    void theGridNeverFolds() {
        List<double[]> wells = List.of(new double[] {0, 0, 1});
        double before = 0;
        for (int i = 1; i <= 400; i++) {
            double[] at = {i / 400.0, 0};
            WarpScanLayout.bend(at, wells);
            assertTrue(at[0] > before, "at " + i + " " + at[0] + " after " + before);
            before = at[0];
        }
    }

    @Test
    @DisplayName("the list scrolls to its last row and no farther, and not at all when everything shows")
    void theListScrolls() {
        assertEquals(0, WarpScanLayout.scrolled(3, WarpScanLayout.ROWS));
        assertEquals(0, WarpScanLayout.scrolled(-1, 20));
        assertEquals(4, WarpScanLayout.scrolled(9, WarpScanLayout.ROWS + 4));
        assertEquals(0, WarpScanLayout.scrolled(0, 0));
    }
}
