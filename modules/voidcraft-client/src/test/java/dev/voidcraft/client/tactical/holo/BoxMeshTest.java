package dev.voidcraft.client.tactical.holo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0135 Amendment 3: a blocky hull is the outward faces of what was disclosed, and nothing inside. */
class BoxMeshTest {

    @Test
    @DisplayName("one cell is a cube: six faces, every edge drawn, two units on a side about the origin")
    void oneCell() {
        BoxMesh mesh = BoxMesh.ofGrid(1, 1, 1, (x, y, z) -> true, 8);
        assertEquals(6, mesh.faces());
        for (int face = 0; face < 6; face++) {
            for (int corner = 0; corner < 4; corner++) {
                assertTrue(mesh.outlined(face, corner));
                for (int axis = 0; axis < 3; axis++) {
                    assertEquals(1.0, Math.abs(mesh.at(face, corner, axis)), 1.0e-6);
                }
            }
        }
        assertEquals(-1.0, mesh.lowest(), 1.0e-6);
        assertEquals(1.0, mesh.highest(), 1.0e-6);
        assertEquals(Math.sqrt(3.0), mesh.radius(), 1.0e-6);
    }

    @Test
    @DisplayName("two cells side by side share no face, and the seam across their flat walls is not drawn")
    void twoCells() {
        BoxMesh mesh = BoxMesh.ofGrid(2, 1, 1, (x, y, z) -> true, 8);
        assertEquals(10, mesh.faces());
        int seams = 0;
        for (int face = 0; face < mesh.faces(); face++) {
            for (int corner = 0; corner < 4; corner++) {
                if (!mesh.outlined(face, corner)) {
                    seams++;
                }
            }
        }
        assertEquals(8, seams, "four long walls, each split into two faces that hide their shared edge");
    }

    @Test
    @DisplayName("every face's normal points away from the cell it belongs to")
    void normalsPointOut() {
        BoxMesh mesh = BoxMesh.ofGrid(1, 1, 1, (x, y, z) -> true, 8);
        for (int face = 0; face < mesh.faces(); face++) {
            double out = 0.0;
            for (int axis = 0; axis < 3; axis++) {
                out += mesh.centre(face, axis) * BoxMesh.normalComponent(mesh.normal(face), axis);
            }
            assertTrue(out > 0.0);
        }
    }

    @Test
    @DisplayName("a hollow shell is drawn from outside only: its inner walls are not faces")
    void hollowShellIsFilled() {
        // A 3x3x3 box with its middle cell empty, as an exterior-only shell is disclosed (ADR-0134).
        BoxMesh mesh = BoxMesh.ofGrid(3, 3, 3, (x, y, z) -> !(x == 1 && y == 1 && z == 1), 8);
        assertEquals(54, mesh.faces(), "nine faces a side, and none for the cavity");
    }

    @Test
    @DisplayName("a dent open to the outside is still a dent")
    void aDentStaysOpen() {
        BoxMesh whole = BoxMesh.ofGrid(3, 3, 3, (x, y, z) -> true, 8);
        BoxMesh dented = BoxMesh.ofGrid(3, 3, 3, (x, y, z) -> !(x == 1 && y == 2 && z == 1), 8);
        assertEquals(whole.faces() + 4, dented.faces(), "the top face goes, the dent's floor and four walls come");
    }

    @Test
    @DisplayName("a grid longer than asked is sampled coarser, a block solid when any of its cells is")
    void sampledCoarser() {
        BoxMesh mesh = BoxMesh.ofGrid(8, 2, 2, (x, y, z) -> x == 7 && y == 0 && z == 0, 4);
        assertEquals(6, mesh.faces());
        // The one solid block is the last of four along x, so its outer face sits at the mesh's +X end.
        double far = -9;
        for (int face = 0; face < mesh.faces(); face++) {
            for (int corner = 0; corner < 4; corner++) {
                far = Math.max(far, mesh.at(face, corner, 0));
            }
        }
        assertEquals(1.0, far, 1.0e-6);
    }

    @Test
    @DisplayName("a grid that would make too many faces is sampled coarser until it fits")
    void facesAreBounded() {
        // A checkerboard is the worst case: every cell shows all six faces.
        BoxMesh mesh = BoxMesh.ofGrid(32, 32, 32, (x, y, z) -> (x + y + z) % 2 == 0, 32);
        assertTrue(mesh.faces() <= BoxMesh.MAX_FACES);
        assertTrue(mesh.faces() > 0);
    }

    @Test
    @DisplayName("an empty grid is an empty mesh")
    void empty() {
        BoxMesh mesh = BoxMesh.ofGrid(4, 4, 4, (x, y, z) -> false, 4);
        assertEquals(0, mesh.faces());
        assertEquals(0.0, mesh.radius());
    }

    @Test
    @DisplayName("boxes are drawn whole and at their own size: a weapon hologram is not rescaled")
    void boxes() {
        BoxMesh mesh = BoxMesh.ofBoxes(new double[][] {{0, 0, 0, 2, 4, 6}, {5, 0, 0, 1, 1, 1}});
        assertEquals(12, mesh.faces());
        assertEquals(2.0, mesh.highest(), 1.0e-6);
        assertEquals(-2.0, mesh.lowest(), 1.0e-6);
        assertFalse(mesh.radius() < 5.5);
        assertThrows(IllegalArgumentException.class, () -> BoxMesh.ofBoxes(new double[][] {{0, 0, 0}}));
    }
}
