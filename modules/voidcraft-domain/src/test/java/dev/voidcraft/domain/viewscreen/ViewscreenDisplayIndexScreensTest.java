package dev.voidcraft.domain.viewscreen;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import org.junit.jupiter.api.Test;

/**
 * Every viewscreen tile reports itself each tick, and the index held only the first 16 cells per ship
 * per window. The Endeavour's main screen alone is 7 x 3 = 21 tiles, so a second live screen on the
 * same hull was never recorded and a player standing at it was never sent the tactical picture
 * (found by independent review).
 */
class ViewscreenDisplayIndexScreensTest {

    @Test
    void aSecondScreenIsRecordedEvenWhenTheFirstHasMoreTilesThanTheCap() {
        ViewscreenDisplayIndex index = new ViewscreenDisplayIndex();
        ShipKey ship = new ShipKey(1L);
        for (int x = -3; x <= 3; x++) {
            for (int y = 3; y <= 5; y++) {
                index.observe(ship, new BlockCell(x, y, 18), ViewscreenSignalState.LIVE);
            }
        }
        BlockCell engineeringScreen = new BlockCell(0, 3, -10);
        index.observe(ship, engineeringScreen, ViewscreenSignalState.LIVE);
        index.roll();
        assertTrue(index.live(ship).contains(engineeringScreen),
                "the second screen was dropped by the per-ship cap: " + index.live(ship));
    }
}
