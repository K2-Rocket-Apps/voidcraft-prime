package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Which cells of a ship's box are seen from outside, and from where: rooms, hangars, holes, edges, limits. No game. */
class HullShellTest {

    /** A hollow box of walls one block thick from (x0,y0,z0) to (x1,y1,z1), inclusive. */
    private static void room(HullShell shell, int x0, int y0, int z0, int x1, int y1, int z1) {
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    if (x == x0 || x == x1 || y == y0 || y == y1 || z == z0 || z == z1) {
                        shell.set(x, y, z, true);
                    }
                }
            }
        }
    }

    @Test
    void aClosedRoomIsNotSeen() {
        HullShell shell = new HullShell(5, 5, 5);
        room(shell, 0, 0, 0, 4, 4, 4);
        shell.look();
        for (int x = 1; x <= 3; x++) {
            for (int y = 1; y <= 3; y++) {
                for (int z = 1; z <= 3; z++) {
                    assertFalse(shell.seen(x, y, z), "inside " + x + "," + y + "," + z);
                }
            }
        }
        assertFalse(shell.shows(2, 2, 2), "the room's middle looks on nothing outside");
        assertTrue(shell.shows(0, 2, 2, HullShell.WEST), "a wall's outer face");
        assertFalse(shell.shows(0, 2, 2, HullShell.EAST), "its inner face");
    }

    @Test
    void anOpenHangarIsSeenToItsBackWall() {
        HullShell shell = new HullShell(7, 5, 9);
        room(shell, 0, 0, 0, 6, 4, 8);
        // The hangar's mouth: the whole +z wall but its rim.
        for (int x = 1; x <= 5; x++) {
            for (int y = 1; y <= 3; y++) {
                shell.set(x, y, 8, false);
            }
        }
        shell.look();
        assertTrue(shell.shows(3, 2, 0, HullShell.SOUTH), "its back wall, from in front");
        assertFalse(shell.seen(3, 2, 1, HullShell.NORTH), "and not from behind");
        assertTrue(shell.shows(3, 0, 6, HullShell.UP), "its floor near the mouth");
    }

    @Test
    void throughAHoleOneSeesWhatIsInLineWithIt() {
        HullShell shell = new HullShell(9, 9, 9);
        room(shell, 0, 0, 0, 8, 8, 8);
        shell.set(0, 4, 4, false);
        shell.look();
        assertTrue(shell.shows(8, 4, 4, HullShell.WEST), "the wall across from it");
        assertTrue(shell.seen(3, 7, 4), "and slantwise");
        assertFalse(shell.seen(1, 1, 1), "but no corner beside it");
    }

    @Test
    void aRoomBehindARoomStaysUnseen() {
        // Two rooms joined by a door that is not in line with the window: space would flow in, sight does not.
        HullShell shell = new HullShell(21, 9, 9);
        room(shell, 0, 0, 0, 10, 8, 8);
        room(shell, 10, 0, 0, 20, 8, 8);
        shell.set(5, 4, 8, false);
        shell.set(10, 1, 1, false);
        shell.look();
        assertTrue(shell.seen(5, 4, 4), "behind the window");
        for (int x = 12; x <= 19; x++) {
            assertFalse(shell.seen(x, 4, 4), "the next room at " + x);
        }
    }

    @Test
    void aFloorIsSeenFromTheSideItLooksTo() {
        HullShell shell = new HullShell(9, 9, 9);
        for (int x = 0; x < 9; x++) {
            for (int z = 0; z < 9; z++) {
                shell.set(x, 4, z, true);
            }
        }
        shell.look();
        assertTrue(shell.shows(4, 4, 4, HullShell.UP));
        assertTrue(shell.shows(4, 4, 4, HullShell.DOWN));
        assertFalse(shell.seen(4, 5, 4, HullShell.DOWN), "the cell on it is not seen from below");
        assertFalse(shell.shows(4, 4, 4, HullShell.EAST), "a side between two blocks");
        assertTrue(shell.shows(8, 4, 4, HullShell.EAST), "the edge's side");
    }

    @Test
    void whatIsSeenIsWhatHasAFreeLineOut() {
        Random random = new Random(5);
        HullShell shell = new HullShell(11, 9, 13);
        boolean[][][] solid = new boolean[11][9][13];
        for (int i = 0; i < 500; i++) {
            int x = random.nextInt(11);
            int y = random.nextInt(9);
            int z = random.nextInt(13);
            solid[x][y][z] = true;
            shell.set(x, y, z, true);
        }
        shell.look();
        for (int x = 0; x < 11; x++) {
            for (int y = 0; y < 9; y++) {
                for (int z = 0; z < 13; z++) {
                    for (int side = 0; side < 6; side++) {
                        assertEquals(freeLine(solid, x, y, z, side), shell.seen(x, y, z, side),
                                x + "," + y + "," + z + " from " + side);
                    }
                }
            }
        }
    }

    /** The slow way: walks every line that leaves to that side. */
    private static boolean freeLine(boolean[][][] solid, int x, int y, int z, int side) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    int[] d = {dx, -dx, dy, -dy, dz, -dz};
                    if (d[side] != 1) {
                        continue;
                    }
                    int a = x;
                    int b = y;
                    int c = z;
                    while (a >= 0 && b >= 0 && c >= 0 && a < 11 && b < 9 && c < 13 && !solid[a][b][c]) {
                        a += dx;
                        b += dy;
                        c += dz;
                    }
                    if (a < 0 || b < 0 || c < 0 || a >= 11 || b >= 9 || c >= 13) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @Test
    void theCellsThatTurnedAreNamedAndNoOthers() {
        HullShell shell = new HullShell(9, 9, 9);
        room(shell, 0, 0, 0, 8, 8, 8);
        shell.look();
        HullShell.Seen before = shell.seen();
        assertTrue(shell.set(0, 4, 4, false));
        assertFalse(shell.set(0, 4, 4, false), "nothing new");
        shell.look();
        Set<String> turned = new HashSet<>();
        shell.turned(before, (x, y, z) -> turned.add(x + "," + y + "," + z));
        assertTrue(turned.contains("4,4,4") && turned.contains("0,4,4"), turned.toString());
        assertFalse(turned.contains("1,1,1") || turned.contains("8,4,4"), turned.toString());
    }

    @Test
    void theBoxHasItsLimits() {
        HullShell shell = new HullShell(3, 3, 3);
        shell.look();
        assertTrue(shell.seen(-1, 0, 0) && shell.seen(0, 0, 3, HullShell.NORTH), "outside is seen from everywhere");
        assertFalse(shell.set(3, 0, 0, true), "and holds none of her blocks");
        assertThrows(IllegalArgumentException.class, () -> new HullShell(0, 3, 3));
        assertThrows(IllegalArgumentException.class, () -> new HullShell(1_000, 1_000, 41));
    }
}
