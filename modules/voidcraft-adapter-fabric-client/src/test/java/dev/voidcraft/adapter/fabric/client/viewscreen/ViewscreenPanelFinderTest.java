package dev.voidcraft.adapter.fabric.client.viewscreen;

import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.core.Direction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** A perpendicular panel must be invalid no matter which side starts flood-fill validation. */
class ViewscreenPanelFinderTest {

    @Test
    @DisplayName("north/east shared faces reject the panel from either orientation")
    void rejectsMixedFaceSymmetrically() {
        assertTrue(ViewscreenPanelFinder.mixedFacing(Direction.NORTH, Direction.EAST));
        assertTrue(ViewscreenPanelFinder.mixedFacing(Direction.EAST, Direction.NORTH));
    }
}
