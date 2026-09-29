package dev.voidcraft.client.hud;

import static dev.voidcraft.client.hud.OverlayFixtures.hostileAt;
import static dev.voidcraft.client.hud.OverlayFixtures.north;
import static dev.voidcraft.client.hud.OverlayFixtures.report;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.contract.sensor.ScienceProjection;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0066 D5: a believed position the eye cannot see directly — through the operator's own hull — is
 * still marked where it is believed to be, but ghosted, so it is never read as a bracket on a ship in
 * plain sight; one in plain sight is drawn exactly as before.
 */
class TacticalOverlayLineOfSightTest {

    private static final AccessibilityConfig DEFAULTS = AccessibilityConfig.defaults();

    private static OverlayFrame decide(ScienceProjection report, TacticalOverlay.LineOfSight sight) {
        OverlayFrame frame = new OverlayFrame();
        TacticalOverlay.compute(north(), OverlayContacts.of(report), DEFAULTS, LeadSolution.HITSCAN, 0L, 0, sight,
                frame);
        return frame;
    }

    @Test
    @DisplayName("a blocked line of sight ghosts the mark in place: same box, faint, broken, no lead")
    void blockedMarksAreGhostedInPlace() {
        ScienceProjection report = report().with(hostileAt(1, 30, 0, -400), hostileAt(2, -30, 0, -400)).build();
        OverlayFrame clear = decide(report, TacticalOverlay.LineOfSight.CLEAR);
        OverlayFrame blocked = decide(report, (x, y, z) -> x > 0.0);
        OverlayMark seen = blocked.mark(1).token().value() == 2 ? blocked.mark(1) : blocked.mark(0);
        OverlayMark hidden = blocked.mark(0).token().value() == 1 ? blocked.mark(0) : blocked.mark(1);
        OverlayMark hiddenClear = clear.mark(0).token().value() == 1 ? clear.mark(0) : clear.mark(1);
        assertTrue(hidden.occluded());
        assertFalse(seen.occluded());
        assertEquals(hiddenClear.x(), hidden.x(), 1e-9, "still where the contact is believed to be");
        assertEquals(hiddenClear.y(), hidden.y(), 1e-9);
        assertEquals(hiddenClear.halfSize(), hidden.halfSize(), 1e-9);
        assertEquals(hiddenClear.opacity() * TacticalOverlay.OCCLUDED_OPACITY, hidden.opacity(), 1e-9);
        assertTrue(hiddenClear.pip());
        assertFalse(hidden.pip(), "no aim point is offered through a bulkhead");
    }

    @Test
    @DisplayName("ADR-0078: a mark seen through the hull carries no words, the designated target's included")
    void throughTheHullNoWords() {
        ScienceProjection report = report().with(hostileAt(1, 30, 0, -400), hostileAt(2, -30, 0, -400))
                .select(1).build();
        OverlayFrame blocked = decide(report, (x, y, z) -> x > 0.0);
        for (int index = 0; index < blocked.size(); index++) {
            OverlayMark mark = blocked.mark(index);
            assertEquals(!mark.occluded(), mark.worded(), mark.toString());
        }
        OverlayMark target = blocked.mark(0).token().value() == 1 ? blocked.mark(0) : blocked.mark(1);
        assertEquals(OverlayMark.Emphasis.SELECTED, target.emphasis());
        assertTrue(target.occluded());
        assertFalse(target.worded(), "on a bridge the main viewscreen carries the target's words, on target");
        OverlayFrame clear = decide(report, TacticalOverlay.LineOfSight.CLEAR);
        for (int index = 0; index < clear.size(); index++) {
            assertTrue(clear.mark(index).worded(), "a viewscreen's own picture sees everything, so words it all");
        }
    }

    @Test
    @DisplayName("with nothing in the way the frame is exactly the frame without a line-of-sight test")
    void clearSightChangesNothing() {
        ScienceProjection report = report().with(hostileAt(1, 30, 0, -400)).select(1).build();
        OverlayFrame plain = new OverlayFrame();
        TacticalOverlay.compute(north(), OverlayContacts.of(report), DEFAULTS, LeadSolution.HITSCAN, 0L, 0, plain);
        assertEquals(plain.snapshot(), decide(report, TacticalOverlay.LineOfSight.CLEAR).snapshot());
    }
}
