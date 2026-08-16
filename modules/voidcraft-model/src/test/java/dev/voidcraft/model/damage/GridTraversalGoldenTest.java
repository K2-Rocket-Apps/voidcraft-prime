package dev.voidcraft.model.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class GridTraversalGoldenTest {

    @Test
    @DisplayName("a +X walk from a cell centre visits successive +X cells")
    void plusX() {
        List<BlockCell> cells = GridTraversal.walk(
                new ModelPoint(0.5, 0.5, 0.5), new ModelVector(1, 0, 0), 4);
        assertEquals(List.of(
                new BlockCell(0, 0, 0),
                new BlockCell(1, 0, 0),
                new BlockCell(2, 0, 0),
                new BlockCell(3, 0, 0)), cells);
    }

    @Test
    @DisplayName("a zero direction visits only the origin cell")
    void zeroDirection() {
        List<BlockCell> cells = GridTraversal.walk(
                new ModelPoint(1.2, -0.1, 3.9), ModelVector.ZERO, 8);
        assertEquals(List.of(new BlockCell(1, -1, 3)), cells);
    }

    @Test
    @DisplayName("an edge tie advances X before Y")
    void edgeTieBreaksXThenY() {
        List<BlockCell> cells = GridTraversal.walk(
                new ModelPoint(0.5, 0.5, 0.5), new ModelVector(1, 1, 0), 3);
        assertEquals(new BlockCell(0, 0, 0), cells.get(0));
        assertEquals(new BlockCell(1, 0, 0), cells.get(1));
        assertEquals(new BlockCell(1, 1, 0), cells.get(2));
    }

    @Test
    @DisplayName("a corner tie advances X then Y then Z")
    void cornerTieBreaksXThenYThenZ() {
        List<BlockCell> cells = GridTraversal.walk(
                new ModelPoint(0.5, 0.5, 0.5), new ModelVector(1, 1, 1), 4);
        assertEquals(new BlockCell(0, 0, 0), cells.get(0));
        assertEquals(new BlockCell(1, 0, 0), cells.get(1));
        assertEquals(new BlockCell(1, 1, 0), cells.get(2));
        assertEquals(new BlockCell(1, 1, 1), cells.get(3));
    }

    @Test
    @DisplayName("a -X walk leaves the impact cell in the negative direction")
    void minusX() {
        List<BlockCell> cells = GridTraversal.walk(
                new ModelPoint(0.5, 0.5, 0.5), new ModelVector(-1, 0, 0), 4);
        assertEquals(List.of(
                new BlockCell(0, 0, 0),
                new BlockCell(-1, 0, 0),
                new BlockCell(-2, 0, 0),
                new BlockCell(-3, 0, 0)), cells);
    }

    @Test
    @DisplayName("a walk starting at a negative coordinate steps towards the origin")
    void fromNegativeCoordinate() {
        List<BlockCell> cells = GridTraversal.walk(
                new ModelPoint(-2.5, 0.5, 0.5), new ModelVector(1, 0, 0), 4);
        assertEquals(List.of(
                new BlockCell(-3, 0, 0),
                new BlockCell(-2, 0, 0),
                new BlockCell(-1, 0, 0),
                new BlockCell(0, 0, 0)), cells);
    }

    @Test
    @DisplayName("a point exactly on a face walking -X belongs to the lower-index cell it enters")
    void negativeFaceMembership() {
        List<BlockCell> cells = GridTraversal.walk(
                new ModelPoint(5.0, 0.5, 0.5), new ModelVector(-1, 0, 0), 4);
        assertEquals(List.of(
                new BlockCell(5, 0, 0),
                new BlockCell(4, 0, 0),
                new BlockCell(3, 0, 0),
                new BlockCell(2, 0, 0)), cells);
    }

    @Test
    @DisplayName("a shallow -X-2Y ray distinguishes the negative boundary from the positive one")
    void negativeBoundaryIsNotThePositiveOne() {
        // The discriminating case. Axis-aligned negative walks and symmetric ties from a cell
        // centre both survive replacing boundaryT's step<0 branch with `cell + 1.0`: the other
        // axes give +Infinity, or the constant shifts both tMax equally. An off-centre origin on
        // a non-symmetric slope does not.
        List<BlockCell> cells = GridTraversal.walk(
                new ModelPoint(0.9, 0.5, 0.5), new ModelVector(-1, -2, 0), 5);
        assertEquals(List.of(
                new BlockCell(0, 0, 0),
                new BlockCell(0, -1, 0),
                new BlockCell(0, -2, 0),
                new BlockCell(-1, -2, 0),
                new BlockCell(-1, -3, 0)), cells);
    }

    @Test
    @DisplayName("a -X-Y tie advances X before Y, the same rule as the positive quadrant")
    void negativeEdgeTie() {
        List<BlockCell> cells = GridTraversal.walk(
                new ModelPoint(0.5, 0.5, 0.5), new ModelVector(-1, -1, 0), 3);
        assertEquals(List.of(
                new BlockCell(0, 0, 0),
                new BlockCell(-1, 0, 0),
                new BlockCell(-1, -1, 0)), cells);
    }

    @Test
    @DisplayName("a direction whose squared length underflows is treated as a point hit")
    void underflowDirection() {
        // 1e-200 squared underflows to zero, so the walk cannot normalise a direction from it and
        // degrades to the origin cell rather than stepping in an arbitrary one.
        List<BlockCell> cells = GridTraversal.walk(
                new ModelPoint(1.2, -0.1, 3.9), new ModelVector(1e-200, 0, 0), 8);
        assertEquals(List.of(new BlockCell(1, -1, 3)), cells);
    }

    @Test
    @DisplayName("a point exactly on a positive face belongs to the higher-index cell")
    void faceMembership() {
        List<BlockCell> cells = GridTraversal.walk(
                new ModelPoint(1.0, 0.5, 0.5), new ModelVector(1, 0, 0), 2);
        assertEquals(new BlockCell(1, 0, 0), cells.get(0));
        assertEquals(new BlockCell(2, 0, 0), cells.get(1));
    }
}
