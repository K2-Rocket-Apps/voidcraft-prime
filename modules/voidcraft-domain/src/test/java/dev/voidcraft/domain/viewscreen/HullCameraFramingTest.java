package dev.voidcraft.domain.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.viewscreen.ViewerSector;
import java.util.Optional;
import java.util.function.Predicate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0078 D6: how much of a camera's picture its own hull fills, from a blueprint's occupancy alone. */
class HullCameraFramingTest {

    private static final BlockCell CAMERA = new BlockCell(0, 0, 0);

    @Test
    @DisplayName("a camera on the face of a hull, looking out from it, sees none of it")
    void lookingOutFromAHullIsClean() {
        // A solid block of hull behind a forward camera: everything at z <= 0 but the camera itself.
        Predicate<BlockCell> hull = cell -> cell.z() <= 0 && Math.abs(cell.x()) <= 20 && Math.abs(cell.y()) <= 20;
        for (ViewerSector sector : ViewerSector.values()) {
            HullCameraFraming.Framing framing = HullCameraFraming.of(CAMERA, sector, rotated(hull, sector));
            assertTrue(framing.clean(), sector + " blocked " + framing.blocked());
            assertEquals(Optional.empty(), framing.nearest());
            assertEquals(Double.POSITIVE_INFINITY, framing.nearestMetres());
        }
    }

    @Test
    @DisplayName("a deck running out ahead of the camera fills the bottom of its picture")
    void aDeckAheadFillsTheBottom() {
        Predicate<BlockCell> deck = cell -> cell.y() == -1 && cell.z() >= 0 && cell.z() <= 40
                && Math.abs(cell.x()) <= 40;
        HullCameraFraming.Framing framing = HullCameraFraming.of(CAMERA, ViewerSector.FWD, deck);
        assertFalse(framing.clean());
        // Every ray below the horizon meets the deck; none above it does.
        int lowerRows = (HullCameraFraming.ROWS - 1) / 2;
        assertEquals(lowerRows * HullCameraFraming.COLUMNS, framing.blocked());
        assertTrue(framing.nearestMetres() < 2.0, "the deck is right under the lens: " + framing.nearestMetres());
    }

    @Test
    @DisplayName("the camera's own cell never counts, and a hull past the range is not seen")
    void ownCellAndRange() {
        assertTrue(HullCameraFraming.of(CAMERA, ViewerSector.UP, CAMERA::equals).clean());
        Predicate<BlockCell> farWall = cell -> cell.z() == 30;
        assertTrue(HullCameraFraming.of(CAMERA, ViewerSector.FWD, farWall, 20.0).clean());
        HullCameraFraming.Framing seen = HullCameraFraming.of(CAMERA, ViewerSector.FWD, farWall, 64.0);
        assertEquals(seen.rays(), seen.blocked(), "a wall square across the view fills it");
        assertEquals(1.0, seen.blockedFraction());
    }

    @Test
    @DisplayName("a range must be positive and finite")
    void rangeIsChecked() {
        assertThrows(IllegalArgumentException.class, () -> HullCameraFraming.of(CAMERA, ViewerSector.FWD,
                cell -> false, 0.0));
        assertThrows(IllegalArgumentException.class, () -> HullCameraFraming.of(CAMERA, ViewerSector.FWD,
                cell -> false, Double.POSITIVE_INFINITY));
    }

    /** The same hull turned so that what lay behind a forward camera lies behind one looking {@code sector}. */
    private static Predicate<BlockCell> rotated(Predicate<BlockCell> forward, ViewerSector sector) {
        return cell -> {
            // Express the cell in the sector camera's own frame: depth along its axis, then two others.
            double depth = cell.x() * sector.axis().x() + cell.y() * sector.axis().y() + cell.z() * sector.axis().z();
            double up = cell.x() * sector.imageUp().x() + cell.y() * sector.imageUp().y()
                    + cell.z() * sector.imageUp().z();
            int rightX = (int) (sector.axis().y() * sector.imageUp().z() - sector.axis().z() * sector.imageUp().y());
            int rightY = (int) (sector.axis().z() * sector.imageUp().x() - sector.axis().x() * sector.imageUp().z());
            int rightZ = (int) (sector.axis().x() * sector.imageUp().y() - sector.axis().y() * sector.imageUp().x());
            int right = cell.x() * rightX + cell.y() * rightY + cell.z() * rightZ;
            return forward.test(new BlockCell(right, (int) up, (int) depth));
        };
    }
}
