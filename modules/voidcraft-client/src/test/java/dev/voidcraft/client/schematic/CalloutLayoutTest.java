package dev.voidcraft.client.schematic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.schematic.CalloutLayout.Anchor;
import dev.voidcraft.client.schematic.CalloutLayout.Placed;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The callout labels in the stage's margins: in bounds, never overlapping, never crossing. */
class CalloutLayoutTest {

    private static final int ROW = 12;

    @Test
    @DisplayName("each label sits on its anchor's side, level with it when there is room")
    void labelsSitBesideTheirAnchors() {
        List<Placed> placed = CalloutLayout.place(List.of(new Anchor(40, 100), new Anchor(300, 60)), 200, 0, 400, ROW);
        assertEquals(2, placed.size());
        assertTrue(placed.get(0).left());
        assertEquals(94, placed.get(0).y());
        assertFalse(placed.get(1).left());
        assertEquals(54, placed.get(1).y());
    }

    @Test
    @DisplayName("thousands of random scenes: in bounds, no overlap, top-to-bottom order kept on each side")
    void randomScenesStayClean() {
        Random random = new Random(61);
        for (int scene = 0; scene < 5_000; scene++) {
            int top = random.nextInt(50);
            int bottom = top + 20 + random.nextInt(300);
            List<Anchor> anchors = new ArrayList<>();
            int count = random.nextInt(12);
            for (int i = 0; i < count; i++) {
                anchors.add(new Anchor(random.nextDouble() * 400,
                        top - 40 + random.nextDouble() * (bottom - top + 80)));
            }
            List<Placed> placed = CalloutLayout.place(anchors, 200, top, bottom, ROW);
            int capacity = (bottom - top + CalloutLayout.GAP) / (ROW + CalloutLayout.GAP);
            assertEquals(Math.min(count, 2 * capacity), placed.size(), "scene " + scene + " kept what fits");
            for (Placed a : placed) {
                assertTrue(a.y() >= top && a.y() + ROW <= bottom, "scene " + scene + " " + a);
                for (Placed b : placed) {
                    if (a != b && a.left() == b.left()) {
                        assertTrue(a.y() + ROW + CalloutLayout.GAP <= b.y() || b.y() + ROW + CalloutLayout.GAP <= a.y(),
                                "scene " + scene + " overlap " + a + " " + b);
                        boolean aAbove = anchors.get(a.index()).anchorY() < anchors.get(b.index()).anchorY();
                        if (aAbove) {
                            assertTrue(a.y() < b.y(), "scene " + scene + " leaders cross " + a + " " + b);
                        }
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("a full side passes its overflow to the other; what fits on neither is dropped, last first")
    void overflowMovesThenDrops() {
        List<Anchor> anchors = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            anchors.add(new Anchor(10, 10 * i));
        }
        // Room for two a side.
        List<Placed> placed = CalloutLayout.place(anchors, 200, 0, 2 * ROW + CalloutLayout.GAP, ROW);
        assertEquals(4, placed.size());
        assertEquals(List.of(0, 1, 2, 3), placed.stream().map(Placed::index).toList(), "the first four, in order");
        assertEquals(2, placed.stream().filter(Placed::left).count());
    }
}
