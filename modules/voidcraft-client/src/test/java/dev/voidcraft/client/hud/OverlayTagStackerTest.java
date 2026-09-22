package dev.voidcraft.client.hud;

import static dev.voidcraft.client.hud.OverlayFixtures.contact;
import static dev.voidcraft.client.hud.OverlayFixtures.north;
import static dev.voidcraft.client.hud.OverlayFixtures.report;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.contract.sensor.ContactProjection;
import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #216: overlapping tags stack instead of colliding, in priority order, and stay in view. */
class OverlayTagStackerTest {

    private static final int LINE = 10;

    private static OverlayFrame crowd(int count, double spread) {
        ContactProjection[] contacts = new ContactProjection[count];
        for (int index = 0; index < count; index++) {
            contacts[index] = contact(index + 1).bearing(0, 16).position(index * spread, 0, -900).build();
        }
        OverlayFrame frame = new OverlayFrame();
        TacticalOverlay.compute(north(), OverlayContacts.of(report().with(contacts).select(1).build()),
                AccessibilityConfig.defaults(), Double.NaN, 0L, frame);
        return frame;
    }

    private static void assertNoOverlap(OverlayFrame frame, int[] widths) {
        for (int a = 0; a < frame.size(); a++) {
            OverlayMark first = frame.mark(a);
            assertTrue(first.tagX() >= 0 && first.tagX() + widths[a] <= OverlayFixtures.WIDTH, "tag " + a + " clipped");
            assertTrue(first.tagY() >= 0 && first.tagY() + LINE <= OverlayFixtures.HEIGHT, "tag " + a + " clipped");
            for (int b = a + 1; b < frame.size(); b++) {
                OverlayMark second = frame.mark(b);
                assertFalse(OverlayTagStacker.overlaps(first.tagX(), first.tagY(), widths[a], LINE,
                        second.tagX(), second.tagY(), widths[b], LINE), "tags " + a + " and " + b + " overlap");
            }
        }
    }

    @Test
    @DisplayName("a tight cluster's tags stack below one another, and the designated target's tag never moves")
    void aClusterStacks() {
        OverlayFrame frame = crowd(12, 1.0);
        double selectedX = frame.mark(0).tagX();
        double selectedY = frame.mark(0).tagY();
        int[] widths = new int[frame.size()];
        Arrays.fill(widths, 90);
        OverlayTagStacker.stack(frame, widths, LINE, OverlayFixtures.WIDTH, OverlayFixtures.HEIGHT);
        assertNoOverlap(frame, widths);
        assertEquals(selectedX, frame.mark(0).tagX(), 1e-9);
        assertEquals(selectedY, frame.mark(0).tagY(), 1e-9);
    }

    @Test
    @DisplayName("at the draw cap in one spot, every tag still finds room, above as well as below")
    void theCapStacks() {
        OverlayFrame frame = crowd(OverlayFrame.DRAW_CAP, 0.5);
        int[] widths = new int[frame.size()];
        Arrays.fill(widths, 120);
        OverlayTagStacker.stack(frame, widths, LINE, OverlayFixtures.WIDTH, OverlayFixtures.HEIGHT);
        assertNoOverlap(frame, widths);
    }

    @Test
    @DisplayName("a tag near the edge is pulled back inside the view")
    void edgeTagsStayInside() {
        OverlayFrame frame = crowd(3, 150.0);
        int[] widths = {200, 200, 200};
        OverlayTagStacker.stack(frame, widths, LINE, OverlayFixtures.WIDTH, OverlayFixtures.HEIGHT);
        assertNoOverlap(frame, widths);
    }

    @Test
    @DisplayName("a mark drawn with no tag takes no room")
    void untaggedMarksTakeNoRoom() {
        OverlayFrame frame = crowd(2, 0.0);
        double before = frame.mark(1).tagY();
        OverlayTagStacker.stack(frame, new int[] {0, 80}, LINE, OverlayFixtures.WIDTH, OverlayFixtures.HEIGHT);
        assertEquals(before, frame.mark(1).tagY(), 1e-9);
    }
}
