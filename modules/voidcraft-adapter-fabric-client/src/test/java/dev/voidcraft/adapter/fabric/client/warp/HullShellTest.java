package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Which cells of a ship's box space reaches: rooms, holes, the box's own edges and its limits. Pure, no game. */
class HullShellTest {

    /** A hollow box of walls one block thick from (x0,y0,z0) to (x1,y1,z1), inclusive. */
    private static void room(HullShell shell, int x0, int y0, int z0, int x1, int y1, int z1) {
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    boolean wall = x == x0 || x == x1 || y == y0 || y == y1 || z == z0 || z == z1;
                    if (wall) {
                        shell.block(x, y, z);
                    }
                }
            }
        }
    }

    @Test
    void aClosedRoomIsNotReached() {
        HullShell shell = new HullShell(5, 5, 5);
        room(shell, 0, 0, 0, 4, 4, 4);
        shell.flood();
        for (int x = 1; x <= 3; x++) {
            for (int y = 1; y <= 3; y++) {
                for (int z = 1; z <= 3; z++) {
                    assertFalse(shell.open(x, y, z), "inside " + x + "," + y + "," + z);
                }
            }
        }
        assertFalse(shell.seen(2, 2, 2), "the room's middle looks on nothing outside");
        assertTrue(shell.seen(0, 2, 2), "a wall looks on space");
        assertFalse(shell.open(1, 2, 2), "the wall's inner face looks into the closed room");
    }

    @Test
    void anOpenHangarIsReached() {
        HullShell shell = new HullShell(7, 5, 9);
        room(shell, 0, 0, 0, 6, 4, 8);
        // The hangar's mouth: the whole +z wall but its rim.
        for (int x = 1; x <= 5; x++) {
            for (int y = 1; y <= 3; y++) {
                unblock(shell, x, y, 8);
            }
        }
        shell.flood();
        assertTrue(shell.open(3, 2, 1), "the back of the hangar");
        assertTrue(shell.seen(3, 2, 0), "its back wall is seen from outside");
    }

    @Test
    void oneBlockHoleLetsSpaceIn() {
        HullShell shell = new HullShell(5, 5, 5);
        room(shell, 0, 0, 0, 4, 4, 4);
        unblock(shell, 0, 2, 2);
        shell.flood();
        assertTrue(shell.open(0, 2, 2));
        assertTrue(shell.open(3, 3, 3), "the far corner of the room through one hole");
    }

    @Test
    void aGapOnlyAtAnEdgeOrCornerLetsNothingIn() {
        // Face-connected flood: a room whose walls meet only diagonally at a missing edge cell stays closed.
        HullShell shell = new HullShell(5, 5, 5);
        room(shell, 0, 0, 0, 4, 4, 4);
        unblock(shell, 0, 0, 2); // an edge cell of the box: it touches the inside only along an edge
        unblock(shell, 4, 4, 4); // a corner cell
        shell.flood();
        assertFalse(shell.open(1, 1, 2));
        assertFalse(shell.open(3, 3, 3));
    }

    @Test
    void outsideTheBoxIsSpaceOnEverySide() {
        HullShell shell = new HullShell(3, 4, 5);
        for (int x = 0; x < 3; x++) {
            for (int y = 0; y < 4; y++) {
                for (int z = 0; z < 5; z++) {
                    shell.block(x, y, z);
                }
            }
        }
        shell.flood();
        assertTrue(shell.open(-1, 0, 0));
        assertTrue(shell.open(3, 0, 0));
        assertTrue(shell.open(0, 4, 0));
        assertTrue(shell.open(0, 0, 5));
        assertTrue(shell.open(0, -1, 0));
        assertTrue(shell.open(0, 0, -1));
        assertFalse(shell.open(1, 1, 1));
        assertTrue(shell.seen(0, 0, 0));
        assertTrue(shell.seen(2, 3, 4), "the far corner block touches space");
        assertTrue(shell.seen(1, 1, 0), "a block on the -z face");
        assertTrue(shell.seen(1, 1, 4), "a block on the +z face");
        assertFalse(shell.seen(1, 1, 2), "a buried block");
    }

    @Test
    void aRoomAgainstTheBoxEdgesOfANonCubeBoxDoesNotLeakAcrossRows() {
        // Wide in x, thin in y, long in z, with the room flush against +x and -z: a flood that wrapped an x row into
        // the next would reach it.
        HullShell shell = new HullShell(11, 3, 17);
        room(shell, 8, 0, 0, 10, 2, 2);
        shell.flood();
        assertFalse(shell.open(9, 1, 1));
        assertFalse(shell.seen(9, 1, 1));
        // And the same against -x and +z.
        HullShell other = new HullShell(11, 3, 17);
        room(other, 0, 0, 14, 2, 2, 16);
        other.flood();
        assertFalse(other.open(1, 1, 15));
        assertTrue(other.open(5, 1, 8), "air in the middle of the box is reached");
    }

    @Test
    void aBoxTooBigIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new HullShell(500, 500, 500));
        assertThrows(IllegalArgumentException.class, () -> new HullShell(0, 5, 5));
        assertThrows(IllegalArgumentException.class, () -> new HullShell(5, -1, 5));
        // One that would overflow an int index if it were not refused first.
        assertThrows(IllegalArgumentException.class, () -> new HullShell(2000, 2000, 2000));
        assertDoesNotThrow(() -> new HullShell(1, 1, 1));
    }

    /**
     * The Cosco's own box, 266 x 156 x 523, with nothing in it: the worst flood her size can need. It must end, and
     * the worker's memory for it is what this measures (printed; see the review).
     */
    @Test
    void theCoscosBoxFloodsWhole() {
        HullShell shell = new HullShell(266, 156, 523);
        Runtime runtime = Runtime.getRuntime();
        long before = runtime.totalMemory() - runtime.freeMemory();
        long start = System.nanoTime();
        shell.flood();
        long ms = (System.nanoTime() - start) / 1_000_000;
        System.out.println("COSCO-FLOOD empty box: " + ms + " ms, heap now " + (runtime.totalMemory() - runtime
                .freeMemory() - before) / (1 << 20) + " MB above before, max " + runtime.maxMemory() / (1 << 20)
                + " MB");
        assertTrue(shell.open(133, 78, 261));
    }

    /** Clears one cell by building the shell again without it: HullShell has no unblock, so the test keeps its own. */
    private static void unblock(HullShell shell, int x, int y, int z) {
        try {
            java.lang.reflect.Field solid = HullShell.class.getDeclaredField("solid");
            solid.setAccessible(true);
            java.lang.reflect.Method index = HullShell.class.getDeclaredMethod("index", int.class, int.class,
                    int.class);
            index.setAccessible(true);
            ((java.util.BitSet) solid.get(shell)).clear((int) index.invoke(shell, x, y, z));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
