package dev.voidcraft.model.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockFacingAxes;
import dev.voidcraft.model.space.ModelVector;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0078 D1: a camera's sector is derived from its authored axis in the ship's own frame. */
class ViewerSectorTest {

    @Test
    @DisplayName("the declaration order is the wire and persistence contract")
    void ordinalsArePinned() {
        assertEquals(List.of("FWD", "AFT", "PORT", "STBD", "UP", "DOWN"),
                java.util.Arrays.stream(ViewerSector.values()).map(Enum::name).toList());
        assertEquals(List.of("FWD", "AFT", "PORT", "STBD", "UP", "DOWN", "CHASE"),
                java.util.Arrays.stream(ViewerView.values()).map(Enum::name).toList());
        for (ViewerSector sector : ViewerSector.values()) {
            assertEquals(Optional.of(sector), ViewerView.of(sector).sector());
        }
        assertTrue(ViewerView.CHASE.sector().isEmpty());
    }

    @Test
    @DisplayName("the six sectors are ADR-0062's axes: +Z the bow, +X port, +Y up")
    void axesFollowTheShipFrame() {
        assertEquals(new ModelVector(0, 0, 1), ViewerSector.FWD.axis());
        assertEquals(new ModelVector(0, 0, -1), ViewerSector.AFT.axis());
        assertEquals(new ModelVector(1, 0, 0), ViewerSector.PORT.axis());
        assertEquals(new ModelVector(-1, 0, 0), ViewerSector.STBD.axis());
        assertEquals(new ModelVector(0, 1, 0), ViewerSector.UP.axis());
        assertEquals(new ModelVector(0, -1, 0), ViewerSector.DOWN.axis());
    }

    @Test
    @DisplayName("every block facing points into exactly one sector, and each sector's facing points back into it")
    void facingsAndSectorsAreABijection() {
        Set<ViewerSector> seen = EnumSet.noneOf(ViewerSector.class);
        for (BlockFacing facing : BlockFacing.values()) {
            ViewerSector sector = ViewerSector.of(facing);
            assertTrue(seen.add(sector), facing + " shares a sector");
            assertEquals(facing, sector.facing());
            assertEquals(BlockFacingAxes.shipLocalAxis(facing), sector.axis());
        }
        assertEquals(EnumSet.allOf(ViewerSector.class), seen);
        assertEquals(ViewerSector.FWD, ViewerSector.of(BlockFacing.SOUTH), "south is +Z, the bow");
        assertEquals(ViewerSector.PORT, ViewerSector.of(BlockFacing.EAST), "east is +X, port");
    }

    @Test
    @DisplayName("an oblique axis is filed by its dominant component; a zero or non-finite one by nothing")
    void obliqueAndDegenerateAxes() {
        assertEquals(Optional.of(ViewerSector.FWD), ViewerSector.of(new ModelVector(0.4, 0.3, 0.8)));
        assertEquals(Optional.of(ViewerSector.STBD), ViewerSector.of(new ModelVector(-0.9, 0.1, 0.2)));
        assertEquals(Optional.of(ViewerSector.DOWN), ViewerSector.of(new ModelVector(0.1, -0.7, 0.2)));
        assertTrue(ViewerSector.of(ModelVector.ZERO).isEmpty());
    }

    @Test
    @DisplayName("every picture's up is square to its axis, and starboard stays on the right looking up or down")
    void imageUpIsSquareAndStarboardStaysRight() {
        for (ViewerSector sector : ViewerSector.values()) {
            ModelVector axis = sector.axis();
            ModelVector up = sector.imageUp();
            assertEquals(0.0, axis.dot(up), 1.0e-12, sector.name());
            assertEquals(1.0, up.length(), 1.0e-12, sector.name());
        }
        // Right-handed: looking along an axis with a given up, the right-hand side is axis x up.
        assertSame(ViewerSector.STBD, right(ViewerSector.FWD), "forward: starboard on the right");
        assertSame(ViewerSector.STBD, right(ViewerSector.UP), "up: starboard still on the right");
        assertSame(ViewerSector.STBD, right(ViewerSector.DOWN), "down: starboard still on the right");
        assertSame(ViewerSector.PORT, right(ViewerSector.AFT), "looking back, port is on the right");
        assertEquals(ViewerSector.AFT.axis(), ViewerSector.UP.imageUp(), "tilted back, the stern is at the top");
        assertEquals(ViewerSector.FWD.axis(), ViewerSector.DOWN.imageUp(), "tilted down, the bow is at the top");
    }

    /** The sector on the right of a picture: axis x up, compared by direction so -0.0 is not a difference. */
    private static ViewerSector right(ViewerSector sector) {
        return ViewerSector.of(sector.axis().cross(sector.imageUp())).orElseThrow();
    }
}
