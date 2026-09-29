package dev.voidcraft.client.schematic.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.schematic.DisplayTransition;
import dev.voidcraft.client.schematic.SchematicPalette;
import dev.voidcraft.client.schematic.SystemsDisplayMode;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The numbers the hologram's shaders are given (ADR-0084): the mode's palette, and nothing moving or
 * flashing for a viewer who asked for stillness or steadiness.
 */
class HologramLookTest {

    @Test
    @DisplayName("reduced motion stills the scanlines and removes the band; either setting steadies the flicker")
    void accessibilityStillsTheHologram() {
        for (double seconds : new double[] {0.0, 1.3, 7.77}) {
            assertEquals(0.0f, HologramLook.shade(seconds, true, 3.0)[3], "the scanlines hold still");
            assertEquals(0.0f, HologramLook.band(seconds, true, 100, Double.POSITIVE_INFINITY)[2], "no band");
            assertEquals(1.0, HologramLook.flicker(seconds, true, false));
            assertEquals(1.0, HologramLook.flicker(seconds, false, true));
        }
        boolean moved = false;
        for (double seconds = 0; seconds < 2; seconds += 0.1) {
            moved |= HologramLook.flicker(seconds, false, false) != 1.0;
        }
        assertTrue(moved, "without either setting it shimmers");
    }

    @Test
    @DisplayName("the palette is the mode's: the hull in its tint, a system receding outside its mode")
    void paletteFollowsTheMode() {
        DisplayTransition power = new DisplayTransition(SystemsDisplayMode.POWER, 0.0);
        float[] table = HologramLook.familyTable(power);
        int hull = SchematicPalette.Family.HULL.ordinal() * 4;
        int rgb = SystemsDisplayMode.POWER.hullRgb();
        assertEquals(((rgb >> 16) & 0xFF) / 255.0f, table[hull], 1.0e-6);
        int reactor = SchematicPalette.Family.POWER.ordinal() * 4;
        int shields = SchematicPalette.Family.SHIELDS.ordinal() * 4;
        assertTrue(table[reactor + 3] > table[shields + 3], "power glows in the power mode, shields recede");
        assertEquals(HologramLook.SYSTEM_ALPHA * SystemsDisplayMode.RECEDED
                * SystemsDisplayMode.POWER.weight(SystemsDisplayMode.Overlay.HULL), table[shields + 3], 1.0e-6);
    }

    @Test
    @DisplayName("panel lines are never closer than their pixel floor at the hull's centre")
    void panelLinesSpacing() {
        for (double pixels : new double[] {0.1, 0.5, 1.0, 2.0, 7.0, 30.0}) {
            for (int cell : new int[] {1, 2, 4}) {
                float spacing = HologramLook.panelLines(pixels, cell)[0];
                assertTrue(spacing * pixels >= HologramLook.PANEL_PIXELS || spacing >= 1_024,
                        pixels + " px/block: " + spacing);
                assertTrue(spacing >= cell);
            }
        }
    }

    @Test
    @DisplayName("an edge's vertices carry its length and kind, and its direction as the normal")
    void edgeVertices() {
        HullVoxels bar = HullFixtures.voxels(HullFixtures.box(0, 0, 0, 5, 0, 0), (x, y, z) -> HullFixtures.HULL);
        HullMesher.RegionMesh mesh = HullMesher.mesh(bar, 1, 0, 0, 0, new HullMesher.Scratch());
        ByteBuffer bytes = ByteBuffer.allocate(HologramVertices.edgeBytes(mesh)).order(ByteOrder.nativeOrder());
        HologramVertices.writeEdges(mesh, bytes);
        bytes.flip();
        for (long edge : mesh.edges()) {
            float[] ends = new float[6];
            for (int v = 0; v < 4; v++) {
                float x = bytes.getFloat();
                float y = bytes.getFloat();
                float z = bytes.getFloat();
                int red = bytes.get() & 0xFF;
                int green = bytes.get() & 0xFF;
                bytes.get();
                bytes.get();
                int nx = bytes.get();
                int ny = bytes.get();
                int nz = bytes.get();
                bytes.get();
                assertEquals(HullMesher.edgeLength(edge), red, "the length rides in red");
                assertEquals(HullMesher.edgeKind(edge), green, "the kind in green");
                int axis = HullMesher.edgeAxis(edge);
                assertEquals(127, axis == 0 ? nx : axis == 1 ? ny : nz, "the direction is the normal");
                if (v == 0) {
                    ends[0] = x;
                    ends[1] = y;
                    ends[2] = z;
                } else if (v == 3) {
                    ends[3] = x;
                    ends[4] = y;
                    ends[5] = z;
                }
            }
            double length = Math.abs(ends[3] - ends[0]) + Math.abs(ends[4] - ends[1]) + Math.abs(ends[5] - ends[2]);
            assertEquals(HullMesher.edgeLength(edge), length, 1.0e-6);
        }
    }
}
