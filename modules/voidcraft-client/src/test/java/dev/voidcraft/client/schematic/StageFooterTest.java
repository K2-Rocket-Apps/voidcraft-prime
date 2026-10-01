package dev.voidcraft.client.schematic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The words along the bottom of the hologram's stage: the status note and the hint were drawn on one
 * line and, on a narrow stage, over each other (the owner's screenshot of the Cosco). Every size and
 * every width here keeps each line inside the stage and off every other.
 */
class StageFooterTest {

    @Test
    @DisplayName("the owner's case: a note and a hint too wide to share a row get a row each")
    void noteAndHintNeverOverlap() {
        Rect stage = new Rect(125, 24, 300, 280);
        StageFooter footer = StageFooter.place(stage, 150, 0, 230);
        StageFooter.Line note = footer.line(StageFooter.Slot.NOTE).orElseThrow();
        StageFooter.Line hint = footer.line(StageFooter.Slot.HINT).orElseThrow();
        assertFalse(note.overlaps(hint));
        assertEquals(stage.bottom() - StageFooter.ROW, note.y(), "the note keeps the bottom row");
        assertEquals(note.y() - StageFooter.ROW, hint.y(), "the hint goes up a row");
        StageFooter shared = StageFooter.place(new Rect(0, 0, 600, 300), 150, 0, 230);
        assertEquals(shared.line(StageFooter.Slot.NOTE).orElseThrow().y(),
                shared.line(StageFooter.Slot.HINT).orElseThrow().y(), "side by side where both fit");
    }

    @Test
    @DisplayName("a hint wider than the stage is dropped, never drawn past its edge")
    void wideHintIsDropped() {
        StageFooter footer = StageFooter.place(new Rect(0, 0, 120, 200), 40, 0, 230);
        assertTrue(footer.line(StageFooter.Slot.HINT).isEmpty());
        assertTrue(footer.line(StageFooter.Slot.NOTE).isPresent());
    }

    @Test
    @DisplayName("at every stage size and every width, every line is inside the stage and none overlap")
    void sweepNeverOverlaps() {
        int[] widths = {0, 30, 90, 150, 229, 260, 400};
        int checked = 0;
        for (int w = 1; w <= 700; w += 7) {
            for (int h = 1; h <= 400; h += 9) {
                Rect stage = new Rect(11, 27, w, h);
                for (int note : widths) {
                    for (int deck : widths) {
                        for (int hint : widths) {
                            StageFooter footer = StageFooter.place(stage, note, deck, hint);
                            List<StageFooter.Line> lines = footer.lines();
                            for (int i = 0; i < lines.size(); i++) {
                                StageFooter.Line line = lines.get(i);
                                String at = w + "x" + h + " " + note + "/" + deck + "/" + hint + " " + line;
                                assertTrue(line.x() >= stage.x() && line.right() <= stage.right(), at);
                                assertTrue(line.y() >= stage.y() && line.bottom() <= stage.bottom(), at);
                                assertTrue(line.y() >= footer.top(), at);
                                assertTrue(line.width() > 0, at);
                                for (int j = i + 1; j < lines.size(); j++) {
                                    assertFalse(line.overlaps(lines.get(j)), at + " over " + lines.get(j));
                                }
                            }
                            assertTrue(stage.bottom() - footer.top() <= Math.max(0, stage.height() / 2),
                                    "the footer never takes more than half the stage");
                            checked++;
                        }
                    }
                }
            }
        }
        assertTrue(checked > 1_000_000, "swept " + checked);
    }
}
