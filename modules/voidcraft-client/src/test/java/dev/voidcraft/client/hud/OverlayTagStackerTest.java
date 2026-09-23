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
    @DisplayName("a cluster's tags stack clear of one another, and only the marks move the designated one")
    void aClusterStacks() {
        OverlayFrame frame = crowd(12, 1.0);
        int[] widths = new int[frame.size()];
        Arrays.fill(widths, 90);
        OverlayTagStacker.stack(frame, widths, LINE, OverlayFixtures.WIDTH, OverlayFixtures.HEIGHT);
        assertNoOverlap(frame, widths);

        // Placed first, the designated target's tag lands exactly where it would with no other tag at all.
        OverlayFrame alone = crowd(12, 1.0);
        int[] onlyFirst = new int[alone.size()];
        onlyFirst[0] = 90;
        OverlayTagStacker.stack(alone, onlyFirst, LINE, OverlayFixtures.WIDTH, OverlayFixtures.HEIGHT);
        assertEquals(alone.mark(0).tagX(), frame.mark(0).tagX(), 1e-9);
        assertEquals(alone.mark(0).tagY(), frame.mark(0).tagY(), 1e-9);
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
    @DisplayName("tags keep off the reserved text column and off every mark, their own included")
    void tagsKeepOffTheColumnAndTheMarks() {
        OverlayFrame frame = crowd(OverlayFrame.DRAW_CAP, 12.0);
        int[] widths = new int[frame.size()];
        Arrays.fill(widths, 90);
        int columnLeft = 380;
        int columnBottom = 140;
        OverlayTagStacker.stack(frame, widths, LINE, OverlayFixtures.WIDTH, OverlayFixtures.HEIGHT,
                columnLeft, 0, OverlayFixtures.WIDTH, columnBottom);
        assertNoOverlap(frame, widths);
        for (int index = 0; index < frame.size(); index++) {
            OverlayMark tag = frame.mark(index);
            assertFalse(OverlayTagStacker.overlaps(tag.tagX(), tag.tagY(), widths[index], LINE,
                    columnLeft, 0, OverlayFixtures.WIDTH - columnLeft, columnBottom),
                    "tag " + index + " on the column");
            for (int other = 0; other < frame.size(); other++) {
                OverlayMark mark = frame.mark(other);
                assertFalse(OverlayTagStacker.overlaps(tag.tagX(), tag.tagY(), widths[index], LINE,
                        mark.x() - mark.footprint(), mark.y() - mark.footprint(), 2 * mark.footprint(),
                        2 * mark.footprint()), "tag " + index + " covers mark " + other);
            }
        }
    }

    @Test
    @DisplayName("a chevron on the right edge puts its tag to its left, inside the view and off the chevron")
    void rightEdgeChevronTagsEndBeforeTheChevron() {
        OverlayFrame frame = new OverlayFrame();
        TacticalOverlay.compute(north(), OverlayContacts.of(report().with(
                contact(1).bearing(0, 16).position(2000, 0, -100).build()).build()),
                AccessibilityConfig.defaults(), Double.NaN, 0L, frame);
        OverlayMark chevron = frame.mark(0);
        assertEquals(OverlayMark.Kind.CHEVRON, chevron.kind());
        assertTrue(chevron.tagRightAligned());
        OverlayTagStacker.stack(frame, new int[] {100}, LINE, OverlayFixtures.WIDTH, OverlayFixtures.HEIGHT);
        assertTrue(chevron.tagX() + 100 <= chevron.x() - chevron.footprint() + 1e-9,
                "the tag ends before the chevron: " + chevron);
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
