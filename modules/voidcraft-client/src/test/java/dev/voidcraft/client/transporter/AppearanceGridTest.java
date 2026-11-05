package dev.voidcraft.client.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class AppearanceGridTest {

    private static final int PLATE = 7;
    private static final int GLASS = 9;
    private static final int CONSOLE = 11;

    @Test
    void aSolidCubeShowsOnlyItsShellAndAnEnclosedCellShowsNothing() {
        AppearanceGrid grid = new AppearanceGrid(3, 3, 3);
        for (int x = 0; x < 3; x++) {
            for (int y = 0; y < 3; y++) {
                for (int z = 0; z < 3; z++) {
                    grid.set(x, y, z, PLATE);
                }
            }
        }
        grid.set(1, 1, 1, CONSOLE);
        List<AppearanceGrid.Quad> faces = grid.faces(0, 1_000);
        assertEquals(54, faces.size(), "six faces of nine squares");
        assertTrue(faces.stream().noneMatch(q -> q.key() == CONSOLE), "the enclosed console is not drawn");
    }

    @Test
    void glassShowsTheRoomBehindItAndTwoPanesShareNoFace() {
        AppearanceGrid grid = new AppearanceGrid(4, 1, 1);
        grid.markSeeThrough(GLASS);
        grid.set(0, 0, 0, GLASS);
        grid.set(1, 0, 0, GLASS);
        grid.set(2, 0, 0, CONSOLE);
        List<AppearanceGrid.Quad> faces = grid.faces(0, 1_000);
        long consoleFaces = faces.stream().filter(q -> q.key() == CONSOLE).count();
        assertEquals(6, consoleFaces, "the console shows through the glass on its west face too");
        long glassFaces = faces.stream().filter(q -> q.key() == GLASS).count();
        assertEquals(9, glassFaces, "two panes: ten faces less the one they share; the face against the console stays");
        assertEquals(CONSOLE, faces.get(0).key(), "opaque faces come before see-through ones");
    }

    @Test
    void aCoarseCellTakesTheKeyMostOfItsBlocksHoldAndTheCapPicksTheLevel() {
        AppearanceGrid grid = new AppearanceGrid(16, 16, 16);
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                grid.set(x, 0, z, x % 4 == 0 ? CONSOLE : PLATE);
            }
        }
        List<AppearanceGrid.Quad> coarse = grid.faces(1, 10_000);
        assertTrue(coarse.stream().allMatch(q -> q.size() == 2));
        assertTrue(coarse.stream().allMatch(q -> q.key() == PLATE || q.x() % 4 == 0),
                "each 2-cell holds mostly plate, or ties to the lower key");
        int fine = grid.faces(0, 100_000).size();
        assertNull(grid.faces(0, fine - 1), "over the cap");
        assertEquals(0, grid.finestWithin(fine));
        assertEquals(1, grid.finestWithin(fine - 1));
        assertEquals(-1, grid.finestWithin(1));
    }
}
