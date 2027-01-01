package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.space.BlockCell;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/** Where a ship of a break-in stands that this client has only her outside blocks of. */
class WarpGuestTest {
    private static final BlockCell LOW = new BlockCell(-7, 60, -20);
    private static final BlockCell HIGH = new BlockCell(8, 69, 43);
    private static final double[][] TURNED = {{0, 0, -1}, {0, 1, 0}, {1, 0, 0}};

    private static double[] put(double[][] axes, double x, double y, double z) {
        Vector3d p = WarpGuest.place(new double[] {1000, 200, -5_600_000}, axes, LOW, HIGH)
                .transformPosition(new Vector3d(x, y, z));
        return new double[] {p.x, p.y, p.z};
    }

    @Test
    void theMiddleOfHerBlocksIsWhereTheFilmHasHer() {
        assertArrayEquals(new double[] {1000, 200, -5_600_000}, put(TURNED, 1, 65, 12), 1e-6);
    }

    @Test
    void herBowLiesAlongTheBowGiven() {
        assertArrayEquals(new double[] {1032, 200, -5_600_000}, put(TURNED, 1, 65, 44), 1e-6);
        assertArrayEquals(new double[] {1000, 200, -5_600_008}, put(TURNED, 9, 65, 12), 1e-6);
    }

    @Test
    void drawnNearerAndSmallerAllOfHerIsSmaller() {
        double[][] half = {{0, 0, -0.5}, {0, 0.5, 0}, {0.5, 0, 0}};
        assertArrayEquals(new double[] {1016, 200, -5_600_000}, put(half, 1, 65, 44), 1e-6);
        WarpHull h = WarpGuest.hull(new double[] {1000, 200, 0}, half, new double[] {16, 10, 64});
        assertArrayEquals(new double[] {8, 5, 32}, h.size(), 1e-9);
        assertArrayEquals(new double[] {1, 0, 0}, h.bow(), 1e-9);
        assertEquals(1, WarpGuest.stretch(half), 1e-9);
    }

    @Test
    void aStretchedBowIsHerStretchAndNotHerSize() {
        double[][] drawnOut = {{0, 0, -0.5}, {0, 0.5, 0}, {1.5, 0, 0}};
        assertEquals(3, WarpGuest.stretch(drawnOut), 1e-9);
        assertArrayEquals(new double[] {8, 5, 32},
                WarpGuest.hull(new double[] {0, 0, 0}, drawnOut, new double[] {16, 10, 64}).size(), 1e-9);
    }

    @Test
    void theFlashIsAsMuchNearerAsSheIs() {
        double[][] half = {{0, 0, -0.5}, {0, 0.5, 0}, {0.5, 0, 0}};
        WarpLight.HullLight light = new WarpLight.HullLight(1, WarpLight.KEY_WARP, WarpLight.SIDE_WARP, WarpLight.RIM,
                new double[] {10, -4, 30}, new float[] {1, 2, 3});
        assertArrayEquals(new double[] {5, -2, 15}, WarpGuest.light(light, half).shockAt(), 1e-9);
        assertArrayEquals(new float[] {1, 2, 3}, WarpGuest.light(light, half).shock(), 0f);
        double[][] drawnOut = {{0, 0, -0.5}, {0, 0.5, 0}, {1.5, 0, 0}};
        assertArrayEquals(new double[] {5, -2, 15}, WarpGuest.light(light, drawnOut).shockAt(), 1e-9,
                "a bow drawn out brings the flash no further off");
    }

    @Test
    void sheIsFoundInTheYardByHerLowestCell() {
        assertArrayEquals(new double[] {1007, 0, 2020},
                WarpGuest.yard(LOW, HIGH, new BlockCell(1000, 60, 2000), new BlockCell(1015, 69, 2063)).orElseThrow(),
                0);
    }

    @Test
    void anotherSizeInTheYardIsNotTheSameHull() {
        assertEquals(true, WarpGuest.yard(LOW, HIGH, new BlockCell(1000, 60, 2000), new BlockCell(1015, 70, 2063))
                .isEmpty());
    }
}
