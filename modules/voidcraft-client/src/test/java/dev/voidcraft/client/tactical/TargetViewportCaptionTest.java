package dev.voidcraft.client.tactical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The target viewport's caption says what the seat's own report says, and no more: the review of ADR-0135 found it
 * read NO TARGET DESIGNATED beside a read-out saying TARGET LOST or NO PICTURE.
 */
class TargetViewportCaptionTest {

    @Test
    void noReportIsNoPictureWhateverElseIsTrue() {
        assertEquals(TargetViewportCaption.NO_PICTURE, TargetViewportCaption.of(false, true, true, true));
    }

    @Test
    void aDesignationTheReportNoLongerHoldsIsLostNotNone() {
        assertEquals(TargetViewportCaption.LOST, TargetViewportCaption.of(true, true, false, false));
        assertEquals(TargetViewportCaption.NONE, TargetViewportCaption.of(true, false, false, false));
    }

    @Test
    void theShapeOnlyWhenItMayBeShownTheClassGlyphOtherwise() {
        assertEquals(TargetViewportCaption.SHAPE, TargetViewportCaption.of(true, true, true, true));
        assertEquals(TargetViewportCaption.CLASS, TargetViewportCaption.of(true, true, true, false));
    }

    @Test
    void onlyAContactCaptionDrawsAContact() {
        assertTrue(TargetViewportCaption.SHAPE.drawsContact());
        assertTrue(TargetViewportCaption.CLASS.drawsContact());
        assertFalse(TargetViewportCaption.LOST.drawsContact());
        assertFalse(TargetViewportCaption.NONE.drawsContact());
        assertFalse(TargetViewportCaption.NO_PICTURE.drawsContact());
    }
}
