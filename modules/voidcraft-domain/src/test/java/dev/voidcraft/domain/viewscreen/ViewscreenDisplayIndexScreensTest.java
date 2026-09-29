package dev.voidcraft.domain.viewscreen;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.ArrayList;
import java.util.List;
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

    /**
     * ADR-0083: a 48×27 wall is 1,296 tiles. Under Issue #215's rule its first rows filled the 32-cell cap,
     * and a player at its far end, more than 48 m from any held cell, was never sent the picture.
     */
    @Test
    void everyTileOfTwoMassiveWallsIsNearAHeldCell() {
        ViewscreenDisplayIndex index = new ViewscreenDisplayIndex();
        ShipKey ship = new ShipKey(2L);
        List<BlockCell> tiles = new ArrayList<>();
        for (int y = 0; y < 27; y++) {
            for (int x = -24; x < 24; x++) {
                tiles.add(new BlockCell(x, 40 + y, 250));
                tiles.add(new BlockCell(x, 10 + y, -60));
            }
        }
        for (BlockCell tile : tiles) {
            index.observe(ship, tile, ViewscreenSignalState.LIVE);
        }
        index.roll();
        List<BlockCell> held = index.live(ship);
        assertTrue(held.size() <= ViewscreenDisplayIndex.MAXIMUM_CELLS_PER_SHIP, "held " + held.size());
        for (BlockCell tile : tiles) {
            boolean near = held.stream().anyMatch(cell -> Math.abs(cell.x() - tile.x()) < 8
                    && Math.abs(cell.y() - tile.y()) < 8 && Math.abs(cell.z() - tile.z()) < 8);
            assertTrue(near, tile + " is within 7 blocks of a held cell on every axis");
        }
    }
}
