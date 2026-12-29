package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** What the 26 lines out do not see, said here so that a change to it is made on purpose. No game. */
class HullShellMoreTest {

    @Test
    void aCellSeenOnlySlantwiseThroughANarrowWindowIsNotSeen() {
        // A closed room 11 x 21 x 3 with one window in its east wall at (10, 10, 1).
        HullShell shell = new HullShell(11, 21, 3);
        for (int x = 0; x <= 10; x++) {
            for (int y = 0; y <= 20; y++) {
                for (int z = 0; z <= 2; z++) {
                    if (x == 0 || x == 10 || y == 0 || y == 20 || z == 0 || z == 2) {
                        shell.set(x, y, z, true);
                    }
                }
            }
        }
        shell.set(10, 10, 1, false);
        shell.look();
        assertTrue(shell.seen(7, 10, 1, HullShell.EAST), "straight in from the window");
        assertTrue(shell.seen(8, 8, 1, HullShell.EAST), "and on its diagonal");
        // From (6, 8) the line (2, 1, 0) leaves through the window's middle, past (7,8), (8,9), (9,9), (9,10): a far
        // eye to the east-north-east sees this floor, and no one of the 26 lines does.
        assertFalse(shell.seen(6, 8, 1), "a cell two over and one up from the window's line");
        assertFalse(shell.shows(6, 7, 1, HullShell.UP), "so the floor under it is left to the coarse light");
    }

    @Test
    void aFaceBetweenTwoSeenCellsOfGlassIsSeenFromEitherSide() {
        // Glass is no block to the shell: a pane in a hole shows both its faces, each from the side it looks to.
        HullShell shell = new HullShell(3, 3, 3);
        for (int x = 0; x < 3; x++) {
            for (int y = 0; y < 3; y++) {
                shell.set(x, y, 1, true);
            }
        }
        shell.set(1, 1, 1, false);
        shell.look();
        assertTrue(shell.shows(1, 1, 1, HullShell.SOUTH) && shell.shows(1, 1, 1, HullShell.NORTH));
        assertTrue(shell.shows(0, 1, 1, HullShell.EAST), "the hole's side, seen slantwise through it");
    }

    @Test
    void aGrownBoxKeepsWhatWasAirAndHidesWhatIsNew() {
        HullShell old = new HullShell(4, 4, 4, true);
        for (int x = 0; x < 4; x++) {
            for (int y = 0; y < 4; y++) {
                for (int z = 0; z < 4; z++) {
                    old.set(x, y, z, x == 1 && y == 1 && z == 1);
                }
            }
        }
        HullShell grown = new HullShell(6, 4, 4, true);
        grown.keep(old, 2, 0, 0);
        grown.look();
        assertTrue(grown.seen(5, 2, 2), "the old box's air stays air");
        assertFalse(grown.seen(3, 1, 1), "its block a block");
        assertFalse(grown.seen(0, 2, 2) || grown.seen(1, 2, 2), "and what is new, not read yet, hides");
        assertTrue(grown.shows(0, 2, 2, HullShell.WEST), "but its outside shows");
        assertFalse(grown.shows(1, 2, 2, HullShell.EAST) && !grown.seen(2, 2, 2, HullShell.EAST),
                "and its face into the old box shows as that box is seen");
    }
}
