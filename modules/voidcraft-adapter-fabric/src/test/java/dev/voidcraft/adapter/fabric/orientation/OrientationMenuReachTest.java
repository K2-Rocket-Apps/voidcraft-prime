package dev.voidcraft.adapter.fabric.orientation;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The dialog closes when the player is out of reach of the block where it is now. It used to close after
 * six metres of drift from where it was opened, so a builder standing beside a mount lost the dialog
 * after six metres of the ship's own travel.
 */
class OrientationMenuReachTest {

    @Test
    @DisplayName("a player standing beside a ship's block stays in reach however far she has flown")
    void reachFollowsTheBlockAcrossTheShipsTravel() {
        // Opened at the origin; the ship, the block and the player on her deck have since moved 120 m east.
        WorldPoint blockNow = new WorldPoint(120.5, 64.5, 0.5);
        assertTrue(OrientationMenu.withinReach(121.8, 64.0, 1.2, Optional.of(blockNow)));
    }

    @Test
    @DisplayName("a player who has walked away from the block is out of reach")
    void walkingAwayCloses() {
        WorldPoint block = new WorldPoint(0.5, 64.5, 0.5);
        assertTrue(OrientationMenu.withinReach(0.5, 64.0, 8.0, Optional.of(block)));
        assertFalse(OrientationMenu.withinReach(0.5, 64.0, 9.5, Optional.of(block)));
    }

    @Test
    @DisplayName("a ship block whose frame is unavailable cannot be reached")
    void unplaceableBlockIsOutOfReach() {
        assertFalse(OrientationMenu.withinReach(0.0, 0.0, 0.0, Optional.empty()));
    }
}
