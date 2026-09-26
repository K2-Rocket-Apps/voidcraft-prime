package dev.voidcraft.domain.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The exact voxel walk Issue #108's swept contact fuse runs inside a candidate ship. */
class SegmentCellWalkTest {

    @Test
    @DisplayName("an axis-aligned walk visits every cell in order and reports the first solid one")
    void axisAlignedWalkFindsTheFirstSolidCell() {
        List<BlockCell> visited = new ArrayList<>();
        Optional<SegmentCellWalk.Hit> hit = SegmentCellWalk.firstSolid(
                new ModelPoint(0.5, 0.5, 0.5), new ModelPoint(9.5, 0.5, 0.5),
                cell -> {
                    visited.add(cell);
                    return cell.x() >= 6;
                },
                64);

        assertEquals(new BlockCell(6, 0, 0), hit.orElseThrow().cell());
        assertEquals(5.5 / 9.0, hit.orElseThrow().entry(), 1e-12, "entered at x=6 of a 9 m path");
        assertEquals(List.of(new BlockCell(0, 0, 0), new BlockCell(1, 0, 0), new BlockCell(2, 0, 0),
                new BlockCell(3, 0, 0), new BlockCell(4, 0, 0), new BlockCell(5, 0, 0),
                new BlockCell(6, 0, 0)), visited);
    }

    @Test
    @DisplayName("a walk in the negative direction reports the near face, not the far one")
    void negativeDirectionWalk() {
        Optional<SegmentCellWalk.Hit> hit = SegmentCellWalk.firstSolid(
                new ModelPoint(10.0, 0.5, 0.5), new ModelPoint(-5.0, 0.5, 0.5),
                cell -> cell.x() >= 0 && cell.x() <= 2,
                64);

        assertEquals(new BlockCell(2, 0, 0), hit.orElseThrow().cell());
        assertEquals(7.0 / 15.0, hit.orElseThrow().entry(), 1e-12);
    }

    @Test
    @DisplayName("a diagonal through a corner visits both cells sharing the edge rather than jumping it")
    void aCornerCrossingDoesNotSkipTheSharedCells() {
        List<BlockCell> visited = new ArrayList<>();
        SegmentCellWalk.firstSolid(
                new ModelPoint(0.5, 0.5, 0.5), new ModelPoint(1.5, 1.5, 0.5),
                cell -> {
                    visited.add(cell);
                    return false;
                },
                64);

        assertEquals(new BlockCell(0, 0, 0), visited.get(0));
        assertEquals(new BlockCell(1, 1, 0), visited.get(visited.size() - 1));
        assertEquals(3, visited.size(), "one of the two cells sharing the corner is visited, never zero");
    }

    @Test
    @DisplayName("a solid start cell is the hit, at entry zero")
    void aSolidStartCellIsTheHit() {
        Optional<SegmentCellWalk.Hit> hit = SegmentCellWalk.firstSolid(
                new ModelPoint(0.5, 0.5, 0.5), new ModelPoint(8.5, 0.5, 0.5), cell -> true, 64);

        assertEquals(new BlockCell(0, 0, 0), hit.orElseThrow().cell());
        assertEquals(0.0, hit.orElseThrow().entry());
    }

    @Test
    @DisplayName("a path through nothing reports nothing, and a zero-length path tests only its own cell")
    void emptyPaths() {
        assertTrue(SegmentCellWalk.firstSolid(
                new ModelPoint(0.5, 0.5, 0.5), new ModelPoint(20.5, 3.5, -4.5), cell -> false, 128).isEmpty());
        List<BlockCell> visited = new ArrayList<>();
        SegmentCellWalk.firstSolid(new ModelPoint(3.2, 4.1, 5.9), new ModelPoint(3.2, 4.1, 5.9), cell -> {
            visited.add(cell);
            return false;
        }, 8);
        assertEquals(List.of(new BlockCell(3, 4, 5)), visited);
    }

    @Test
    @DisplayName("the walk is bounded by its cap and the cap by the segment's own length")
    void theWalkIsBounded() {
        int[] tested = {0};
        SegmentCellWalk.firstSolid(new ModelPoint(0.5, 0.5, 0.5), new ModelPoint(1000.5, 0.5, 0.5), cell -> {
            tested[0]++;
            return false;
        }, 10);
        assertEquals(10, tested[0], "the walk must stop at its cap rather than marching on");
        assertEquals(3 * 20 + 4, SegmentCellWalk.cellCapFor(20.0));
        assertThrows(IllegalArgumentException.class, () -> SegmentCellWalk.cellCapFor(Double.NaN));
    }

    @Test
    @DisplayName("an oblique path within the cap reaches its end cell for every direction")
    void obliquePathsReachTheirEndCell() {
        double length = Math.sqrt(8 * 8 + 5 * 5 + 3 * 3);
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sy = -1; sy <= 1; sy += 2) {
                for (int sz = -1; sz <= 1; sz += 2) {
                    ModelPoint from = new ModelPoint(0.3, 0.6, 0.2);
                    ModelPoint to = new ModelPoint(0.3 + 8 * sx, 0.6 + 5 * sy, 0.2 + 3 * sz);
                    BlockCell end = to.containingCell();
                    Optional<SegmentCellWalk.Hit> hit = SegmentCellWalk.firstSolid(
                            from, to, end::equals, SegmentCellWalk.cellCapFor(length));
                    assertEquals(end, hit.orElseThrow().cell(), "direction " + sx + sy + sz);
                }
            }
        }
    }

    @Test
    @DisplayName("a path leaving a cell boundary in the negative direction never tests the cell behind it")
    void aBoundaryStartDoesNotTestTheCellThePathNeverEnters() {
        List<BlockCell> visited = new ArrayList<>();
        Optional<SegmentCellWalk.Hit> hit = SegmentCellWalk.firstSolid(
                new ModelPoint(2.0, 0.5, 0.5), new ModelPoint(0.5, 0.5, 0.5),
                cell -> {
                    visited.add(cell);
                    return cell.x() == 2;
                },
                16);
        assertTrue(hit.isEmpty(), "cell 2 lies behind the path, which only moves toward 0: " + visited);
        assertEquals(List.of(new BlockCell(1, 0, 0), new BlockCell(0, 0, 0)), visited);
    }

    @Test
    @DisplayName("a path arriving at a cell boundary in the positive direction stops short of the cell beyond it")
    void aBoundaryEndDoesNotTestTheCellThePathOnlyTouches() {
        List<BlockCell> visited = new ArrayList<>();
        SegmentCellWalk.firstSolid(new ModelPoint(0.5, 0.5, 0.5), new ModelPoint(3.0, 0.5, 0.5), cell -> {
            visited.add(cell);
            return false;
        }, 16);
        assertEquals(List.of(new BlockCell(0, 0, 0), new BlockCell(1, 0, 0), new BlockCell(2, 0, 0)), visited);
    }
}
