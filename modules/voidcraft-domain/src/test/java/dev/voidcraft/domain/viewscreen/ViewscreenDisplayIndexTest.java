package dev.voidcraft.domain.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0066 D2: only a screen showing a picture discloses one, and a screen that stops reporting drops out. */
class ViewscreenDisplayIndexTest {

    private static final ShipKey SHIP = new ShipKey(7L);

    @Test
    @DisplayName("live and degraded screens are displays; static ones show nothing and are not")
    void onlyPicturesCount() {
        ViewscreenDisplayIndex index = new ViewscreenDisplayIndex();
        index.observe(SHIP, new BlockCell(0, 0, 0), ViewscreenSignalState.LIVE);
        index.observe(SHIP, new BlockCell(1, 0, 0), ViewscreenSignalState.DEGRADED);
        index.observe(SHIP, new BlockCell(2, 0, 0), ViewscreenSignalState.UNPOWERED);
        index.observe(SHIP, new BlockCell(3, 0, 0), ViewscreenSignalState.NO_SIGNAL);
        assertEquals(List.of(new BlockCell(0, 0, 0), new BlockCell(1, 0, 0)), index.live(SHIP));
        assertTrue(index.live(new ShipKey(8L)).isEmpty());
    }

    @Test
    @DisplayName("a screen counts for the window it reported in and the next, then drops out; the index is bounded")
    void windowsAndBound() {
        ViewscreenDisplayIndex index = new ViewscreenDisplayIndex();
        index.observe(SHIP, new BlockCell(0, 0, 0), ViewscreenSignalState.LIVE);
        index.roll();
        assertEquals(1, index.live(SHIP).size());
        index.roll();
        assertTrue(index.live(SHIP).isEmpty(), "stopped reporting two windows ago");
        for (int x = 0; x < 100; x++) {
            index.observe(SHIP, new BlockCell(x, 0, 0), ViewscreenSignalState.LIVE);
        }
        // Sixteen tiles, then only tiles of another screen (more than eight blocks from any held),
        // never more than the hard ceiling.
        assertTrue(index.live(SHIP).size() <= ViewscreenDisplayIndex.MAXIMUM_CELLS_PER_SHIP,
                index.live(SHIP).toString());
        assertTrue(index.live(SHIP).size() > ViewscreenDisplayIndex.MAXIMUM_DISPLAYS_PER_SHIP,
                "a line of tiles longer than one screen holds more than one screen's worth");
    }
}
