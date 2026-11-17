package dev.voidcraft.model.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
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

    @Test
    @DisplayName("shells partition a radius-16 ball into bands that each fit a 1,024-cell scan")
    void shellsPartitionTheBall() {
        List<BlastShell> shells = ExplosionVolume.shells(16, 1024);
        assertEquals(0, shells.get(0).innerDistSq());
        assertEquals(256, shells.get(shells.size() - 1).outerDistSq());
        long total = 0;
        for (int i = 0; i < shells.size(); i++) {
            BlastShell shell = shells.get(i);
            if (i > 0) {
                assertEquals(shells.get(i - 1).outerDistSq() + 1, shell.innerDistSq(), "contiguous, no overlap");
            }
            long count = ExplosionVolume.shellCellCount(shell);
            assertTrue(count >= 1 && count <= 1024, "band " + shell + " holds " + count);
            total += count;
        }
        assertEquals(ExplosionVolume.ballCellCount(16), total);
        assertEquals(17_077L, total);
        assertEquals(shells, ExplosionVolume.shells(16, 1024), "deterministic");
    }

    @Test
    @DisplayName("a band's cells are exactly the ball's cells at those distances, in the ball's own order")
    void bandCellsAreTheBallsCells() {
        BlockCell centre = new BlockCell(5, -3, 9);
        List<BlockCell> ball = ExplosionVolume.cells(centre, 8, 20_000);
        java.util.List<BlockCell> joined = new java.util.ArrayList<>();
        for (BlastShell shell : ExplosionVolume.shells(8, 300)) {
            List<BlockCell> band = ExplosionVolume.cells(centre, 8, shell, 300);
            assertEquals(ExplosionVolume.shellCellCount(shell), band.size());
            joined.addAll(band);
        }
        assertEquals(ball, joined, "walking the bands in order is walking the whole ball");
    }

    @Test
    @DisplayName("a band outside the radius is refused, and so is a band on a ray")
    void bandsAreBounded() {
        assertThrows(IllegalArgumentException.class,
                () -> ExplosionVolume.cells(new BlockCell(0, 0, 0), 4, new BlastShell(0, 17), 64));
        assertThrows(IllegalArgumentException.class, () -> new BlastShell(5, 4));
        dev.voidcraft.model.ship.ShipHandle ship = new dev.voidcraft.model.ship.ShipHandle(
                new dev.voidcraft.model.ship.ShipKey(1L), dev.voidcraft.model.ship.ShipEpoch.INITIAL);
        dev.voidcraft.model.space.WorldPoint at = new dev.voidcraft.model.space.WorldPoint(0, 0, 0);
        assertThrows(IllegalArgumentException.class, () -> new DamageRequest(ship, 1L, at, at,
                java.util.Optional.empty(), 10, 500, DamageKind.RAY, DamageIngress.PRIMARY, 0, 8, "test:ray", 1L,
                java.util.Optional.empty(), java.util.Optional.empty(), java.util.Optional.of(new BlastShell(0, 4))));
        assertThrows(IllegalArgumentException.class, () -> new DamageRequest(ship, 1L, at, at,
                java.util.Optional.empty(), 10, 500, DamageKind.BLAST, DamageIngress.PRIMARY, 4, 0, "test:blast", 1L,
                java.util.Optional.empty(), java.util.Optional.empty(), java.util.Optional.of(new BlastShell(0, 17))));
    }
}
