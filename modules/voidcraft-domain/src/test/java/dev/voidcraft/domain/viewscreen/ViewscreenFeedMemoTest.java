package dev.voidcraft.domain.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.viewscreen.ViewerSelection;
import dev.voidcraft.model.viewscreen.ViewerView;
import dev.voidcraft.model.viewscreen.ViewscreenFeed;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * ADR-0083: a 48×27 wall is 1,296 tiles, each resolving its ship's viewer on its own server tick. The feed
 * is resolved once per ship per tick, not once per tile.
 */
class ViewscreenFeedMemoTest {

    private static final ShipKey SHIP = new ShipKey(9L);

    @Test
    void oneResolutionPerShipPerTickForAWholeWall() {
        ViewscreenFeedMemo memo = new ViewscreenFeedMemo();
        int[] resolved = {0};
        ViewscreenFeed first = null;
        for (int tile = 0; tile < 1_296; tile++) {
            ViewscreenFeed feed = memo.feed(SHIP, ViewerSelection.DEFAULT, 100L, () -> {
                resolved[0]++;
                return ViewscreenFeed.noSignal();
            });
            if (first == null) {
                first = feed;
            }
            assertSame(first, feed, "every tile of the tick is handed the same feed");
        }
        assertEquals(1, resolved[0]);
        memo.feed(SHIP, ViewerSelection.DEFAULT, 101L, ViewscreenFeed::noSignal);
        assertEquals(2L, memo.resolutions(), "the next tick resolves again");
    }

    @Test
    void aSelectionChangedWithinTheTickIsResolvedAgain() {
        ViewscreenFeedMemo memo = new ViewscreenFeedMemo();
        memo.feed(SHIP, ViewerSelection.DEFAULT, 5L, ViewscreenFeed::noSignal);
        ViewerSelection aft = new ViewerSelection(Optional.of(ViewerView.AFT), false, 1);
        memo.feed(SHIP, aft, 5L, ViewscreenFeed::noSignal);
        memo.feed(SHIP, aft, 5L, ViewscreenFeed::noSignal);
        assertEquals(2L, memo.resolutions(), "a restored selection is not served the old one's feed");
        memo.feed(new ShipKey(10L), aft, 5L, ViewscreenFeed::noSignal);
        assertEquals(3L, memo.resolutions(), "another ship is its own");
    }

    @Test
    void shipsNotAskedAboutAreForgotten() {
        ViewscreenFeedMemo memo = new ViewscreenFeedMemo();
        for (long ship = 1; ship <= 50; ship++) {
            memo.feed(new ShipKey(ship), ViewerSelection.DEFAULT, 1L, ViewscreenFeed::noSignal);
        }
        memo.feed(SHIP, ViewerSelection.DEFAULT, 3L, ViewscreenFeed::noSignal);
        assertTrue(memo.remembered() <= 1, "bounded by the ships asked about in the last two ticks: "
                + memo.remembered());
    }
}
