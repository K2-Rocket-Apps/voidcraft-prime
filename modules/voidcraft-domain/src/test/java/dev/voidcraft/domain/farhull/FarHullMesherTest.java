package dev.voidcraft.domain.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.farhull.FarHullLevel;
import dev.voidcraft.model.space.ModelPoint;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #999: the far hull's surface is the outside only, greedy-merged, in three levels.
 *
 * <p>Red without the code: every case fails to compile without {@link FarHullMesher}; with a mesher that emits a face
 * against any empty neighbour (no flood), {@link #aSealedRoomEmitsNothing} finds the room's inside walls; without the
 * greedy merge, {@link #aSolidBlockIsSixQuads} finds 384 quads; without the cap, {@link #aLevelOverTheCapIsLeftOut}
 * finds an L0 the decoder would refuse.
 */
class FarHullMesherTest {

    private static final int PLATE = 1;
    private static final int LAMP = 2;
    private static final int[] PALETTE = {0, 0x808080, 0xffee88 | FarHullLevel.LIT};

    private static FarHullGrid.Sealed grid(int sx, int sy, int sz, Filler filler) {
        byte[] cells = new byte[sx * sy * sz];
        long solid = 0;
        for (int x = 0; x < sx; x++) {
            for (int y = 0; y < sy; y++) {
                for (int z = 0; z < sz; z++) {
                    int value = filler.at(x, y, z);
                    cells[(x * sy + y) * sz + z] = (byte) value;
                    solid += value == 0 ? 0 : 1;
                }
            }
        }
        return new FarHullGrid.Sealed(new ModelPoint(100, 64, -40), 1, sx, sy, sz, cells, PALETTE, solid);
    }

    private interface Filler {
        int at(int x, int y, int z);
    }

    @Test
    @DisplayName("a solid 8-cube is six merged quads, one a face, each covering the whole face")
    void aSolidBlockIsSixQuads() {
        List<FarHullLevel> levels = FarHullMesher.mesh(grid(8, 8, 8, (x, y, z) -> PLATE));
        FarHullLevel l0 = levels.get(0);
        assertEquals(0, l0.level());
        assertEquals(6, l0.quadCount());
        for (int i = 0; i < 6; i++) {
            assertEquals(8, l0.w(i));
            assertEquals(8, l0.h(i));
            assertEquals(l0.positive(i) ? 8 : 0, l0.plane(i), "a face lies on the outer boundary");
        }
    }

    @Test
    @DisplayName("a sealed room inside a hull emits nothing: no face lies inside the outer boundary")
    void aSealedRoomEmitsNothing() {
        FarHullLevel l0 = FarHullMesher.mesh(grid(10, 10, 10, (x, y, z) ->
                x == 0 || y == 0 || z == 0 || x == 9 || y == 9 || z == 9 ? PLATE : 0)).get(0);
        assertEquals(6, l0.quadCount(), "only the six outer faces");
        for (int i = 0; i < l0.quadCount(); i++) {
            assertTrue(l0.plane(i) == 0 || l0.plane(i) == 10, "quad " + i + " is on the outside");
        }
    }

    @Test
    @DisplayName("a doorway open to space shows the walls an eye outside could see through it")
    void anOpeningShowsTheWallsBehindIt() {
        FarHullLevel l0 = FarHullMesher.mesh(grid(10, 10, 10, (x, y, z) -> {
            boolean shell = x == 0 || y == 0 || z == 0 || x == 9 || y == 9 || z == 9;
            boolean door = z == 0 && x >= 4 && x <= 5 && y >= 1 && y <= 3;
            return shell && !door ? PLATE : 0;
        })).get(0);
        boolean inner = false;
        for (int i = 0; i < l0.quadCount(); i++) {
            inner |= l0.axis(i) == 2 && !l0.positive(i) && l0.plane(i) == 9;
        }
        assertTrue(inner, "the far wall's inside face is reachable through the door");
    }

    @Test
    @DisplayName("two colours on a face are two quads, and a lamp keeps its lit colour")
    void coloursSplitQuads() {
        FarHullLevel l0 = FarHullMesher.mesh(grid(4, 1, 4, (x, y, z) -> x < 2 ? PLATE : LAMP)).get(0);
        int lit = 0;
        for (int i = 0; i < l0.quadCount(); i++) {
            if (l0.axis(i) == 1) {
                assertTrue(l0.w(i) * l0.h(i) == 8, "each colour's half of the top or bottom is one quad");
            }
            lit += (l0.paletteColour(l0.colour(i)) & FarHullLevel.LIT) != 0 ? 1 : 0;
        }
        assertTrue(lit > 0, "the lamp's faces carry the lit bit");
        assertEquals(2, l0.paletteCount());
    }

    @Test
    @DisplayName("each coarser level halves the grid and doubles the cell")
    void coarserLevelsHalve() {
        List<FarHullLevel> levels = FarHullMesher.mesh(grid(9, 4, 4, (x, y, z) -> x == 8 && y == 3 && z == 3
                ? LAMP : PLATE));
        assertEquals(3, levels.size());
        assertEquals(5, levels.get(1).sizeX());
        assertEquals(3, levels.get(2).sizeX());
        assertEquals(2f, levels.get(1).cellSize());
        assertEquals(4f, levels.get(2).cellSize());
        FarHullLevel l2 = levels.get(2);
        assertEquals(new ModelPoint(100, 64, -40), l2.origin(), "every level starts at the same ship-local corner");
    }

    @Test
    @DisplayName("a level over the quad cap is left out and the next coarser one serves")
    void aLevelOverTheCapIsLeftOut() {
        // A 128 x 128 checkerboard: every top and bottom cell its own quad, 32,768 of them, plus the sides.
        List<FarHullLevel> levels = FarHullMesher.mesh(grid(128, 1, 128, (x, y, z) -> (x + z) % 2 == 0 ? PLATE
                : LAMP));
        assertFalse(levels.isEmpty());
        assertEquals(1, levels.get(0).level(), "L0 is over the cap");
        assertTrue(levels.get(0).quadCount() <= FarHullLevel.MAX_QUADS);
    }

    @Test
    @DisplayName("an empty grid has no level")
    void emptyHasNoLevel() {
        assertTrue(FarHullMesher.mesh(grid(4, 4, 4, (x, y, z) -> 0)).isEmpty());
    }
}
