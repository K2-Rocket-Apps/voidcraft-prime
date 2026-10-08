package dev.voidcraft.client.orientation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The orientation dialog's rose: every key stays inside the panel, none covers the block or the
 * sentence, the arrow points at the side it names, and placing can confirm the side the block
 * would already face.
 */
class OrientationLayoutTest {

    private static final EnumSet<Rose> SIX = EnumSet.allOf(Rose.class);
    private static final EnumSet<Rose> FOUR = EnumSet.of(Rose.SOUTH, Rose.NORTH, Rose.EAST, Rose.WEST);

    @Test
    @DisplayName("a six-sided block's keys, the block and the sentence share no pixel and stay on the panel")
    void sixSidesFit() {
        OrientationLayout layout = OrientationLayout.of(SIX);
        assertFits(layout);
        assertEquals(6, layout.keys().size());
    }

    @Test
    @DisplayName("a console's four sides leave dorsal and ventral off the rose")
    void fourSidesOmitVertical() {
        OrientationLayout layout = OrientationLayout.of(FOUR);
        assertFits(layout);
        assertEquals(4, layout.keys().size());
        assertTrue(layout.key(Rose.UP).isEmpty());
        assertTrue(layout.key(Rose.DOWN).isEmpty());
        assertTrue(layout.key(Rose.SOUTH).isPresent());
    }

    @Test
    @DisplayName("the arrow points at that side's key and stops inside the well")
    void arrowPointsAtTheKey() {
        OrientationLayout layout = OrientationLayout.of(SIX);
        Rect well = layout.preview();
        Rect inset = new Rect(well.x() + 6, well.y() + 6, well.width() - 12, well.height() - 12);
        OrientationLayout.Arrow south = layout.arrowToward(Rose.SOUTH);
        assertTrue(south.y1() < south.y0(), "bow is above the block");
        assertEquals(south.x0(), south.x1(), "bow is straight above");
        OrientationLayout.Arrow north = layout.arrowToward(Rose.NORTH);
        assertTrue(north.y1() > north.y0(), "stern is below the block");
        assertEquals(north.x0(), north.x1());
        OrientationLayout.Arrow east = layout.arrowToward(Rose.EAST);
        assertTrue(east.x1() < east.x0(), "port is left of the block");
        assertEquals(east.y0(), east.y1());
        OrientationLayout.Arrow west = layout.arrowToward(Rose.WEST);
        assertTrue(west.x1() > west.x0(), "starboard is right of the block");
        assertEquals(west.y0(), west.y1());
        OrientationLayout.Arrow up = layout.arrowToward(Rose.UP);
        assertTrue(up.x1() < up.x0() && up.y1() < up.y0(), "dorsal is above and left");
        OrientationLayout.Arrow down = layout.arrowToward(Rose.DOWN);
        assertTrue(down.x1() < down.x0() && down.y1() > down.y0(), "ventral is below and left");
        for (Rose side : SIX) {
            OrientationLayout.Arrow arrow = layout.arrowToward(side);
            assertTrue(well.contains(arrow.x0(), arrow.y0()));
            assertTrue(inset.contains(arrow.x1(), arrow.y1()), side + " head leaves the well");
        }
    }

    @Test
    @DisplayName("placing can confirm the proposed side; turning a block cannot re-pick the side it faces")
    void placingAcceptsTheProposedSide() {
        assertTrue(OrientationLayout.accepts(true, true));
        assertTrue(OrientationLayout.accepts(true, false));
        assertFalse(OrientationLayout.accepts(false, true));
        assertTrue(OrientationLayout.accepts(false, false));
    }

    @Test
    @DisplayName("a side's name splits into the word and the parenthesis under it")
    void cardLinesSplitTheParenthesis() {
        assertEquals("Bow", OrientationLayout.cardLines("Bow (forward)")[0]);
        assertEquals("forward", OrientationLayout.cardLines("Bow (forward)")[1]);
        assertEquals("Starboard", OrientationLayout.cardLines("Starboard (right)")[0]);
        assertEquals("right", OrientationLayout.cardLines("Starboard (right)")[1]);
        assertEquals("North", OrientationLayout.cardLines("North")[0]);
        assertEquals("", OrientationLayout.cardLines("North")[1]);
        assertEquals("", OrientationLayout.cardLines(null)[1]);
    }

    @Test
    @DisplayName("the panel still fits the smallest GUI Minecraft opens")
    void fitsTheSmallestGui() {
        OrientationLayout layout = OrientationLayout.of(SIX);
        assertTrue(OrientationLayout.WIDTH <= 320);
        assertTrue(layout.height() <= 240, "height " + layout.height());
    }

    private static void assertFits(OrientationLayout layout) {
        Rect panel = new Rect(0, 0, OrientationLayout.WIDTH, layout.height());
        List<Rect> occupied = new ArrayList<>();
        occupied.add(layout.preview());
        occupied.add(layout.meaning());
        occupied.add(layout.footer());
        occupied.add(layout.close());
        occupied.add(layout.title());
        occupied.add(layout.blockName());
        occupied.add(layout.subtitle());
        for (Map.Entry<Rose, Rect> key : layout.keys().entrySet()) {
            occupied.add(key.getValue());
        }
        for (Rect rect : occupied) {
            assertTrue(rect.x() >= panel.x() && rect.y() >= panel.y(), rect + " starts outside");
            assertTrue(rect.right() <= panel.right() && rect.bottom() <= panel.bottom(),
                    rect + " ends outside " + layout.height());
        }
        for (int a = 0; a < occupied.size(); a++) {
            for (int b = a + 1; b < occupied.size(); b++) {
                assertFalse(occupied.get(a).overlaps(occupied.get(b)),
                        occupied.get(a) + " overlaps " + occupied.get(b));
            }
        }
    }
}
