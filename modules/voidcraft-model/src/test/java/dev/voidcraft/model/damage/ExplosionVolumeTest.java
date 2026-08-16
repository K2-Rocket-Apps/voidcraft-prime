package dev.voidcraft.model.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ExplosionVolumeTest {

    @Test
    @DisplayName("radius zero is the centre alone")
    void radiusZero() {
        List<BlockCell> cells = ExplosionVolume.cells(new BlockCell(3, 4, 5), 0, 8);
        assertEquals(List.of(new BlockCell(3, 4, 5)), cells);
    }

    @Test
    @DisplayName("radius one is the centre plus six face neighbours")
    void radiusOne() {
        List<BlockCell> cells = ExplosionVolume.cells(new BlockCell(0, 0, 0), 1, 64);
        assertEquals(7, cells.size());
        assertEquals(new BlockCell(0, 0, 0), cells.get(0));
        assertTrue(cells.contains(new BlockCell(1, 0, 0)));
        assertTrue(cells.contains(new BlockCell(-1, 0, 0)));
        assertTrue(cells.contains(new BlockCell(0, 1, 0)));
        assertTrue(cells.contains(new BlockCell(0, -1, 0)));
        assertTrue(cells.contains(new BlockCell(0, 0, 1)));
        assertTrue(cells.contains(new BlockCell(0, 0, -1)));
        assertEquals(7L, ExplosionVolume.ballCellCount(1));
        assertEquals(1L, ExplosionVolume.ballCellCount(0));
        assertEquals(17077L, ExplosionVolume.ballCellCount(16));
    }

    @Test
    @DisplayName("the ball is hard-capped and ordered by distance then x,y,z")
    void capAndOrder() {
        List<BlockCell> cells = ExplosionVolume.cells(new BlockCell(0, 0, 0), 2, 4);
        assertEquals(4, cells.size());
        assertEquals(new BlockCell(0, 0, 0), cells.get(0));
        for (int i = 1; i < cells.size(); i++) {
            BlockCell previous = cells.get(i - 1);
            BlockCell next = cells.get(i);
            long prev = distSq(previous);
            long dist = distSq(next);
            assertTrue(prev < dist
                    || (prev == dist && (previous.x() < next.x()
                    || (previous.x() == next.x() && (previous.y() < next.y()
                    || (previous.y() == next.y() && previous.z() <= next.z()))))));
        }
    }

    private static long distSq(BlockCell cell) {
        return (long) cell.x() * cell.x() + (long) cell.y() * cell.y() + (long) cell.z() * cell.z();
    }
}
