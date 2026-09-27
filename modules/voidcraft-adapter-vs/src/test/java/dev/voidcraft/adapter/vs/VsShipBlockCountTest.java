package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.joml.primitives.AABBi;
import org.junit.jupiter.api.Test;

class VsShipBlockCountTest {

    @Test
    void boundarySectionExcludesSolidsOutsideTheShipVoxelBound() {
        AABBi ship = new AABBi(3, 5, 7, 5, 7, 9);

        int count = VsShipAdapter.countClippedSection(ship, 0, 0, 0,
                (x, y, z) -> (x == 3 && y == 5 && z == 7)
                        || (x == 2 && y == 5 && z == 7)
                        || (x == 5 && y == 5 && z == 7)
                        || (x == 3 && y == 7 && z == 7));

        assertEquals(1, count);
    }

    @Test
    void clippingUsesExclusiveMaximaAcrossNegativeSectionBoundaries() {
        AABBi ship = new AABBi(-17, -1, -2, -14, 1, 1);

        int negativeCorner = VsShipAdapter.countClippedSection(ship, -2, -1, -1,
                (x, y, z) -> x == 15 && y == 15 && z == 14);
        int crossingCorner = VsShipAdapter.countClippedSection(ship, -1, 0, 0,
                (x, y, z) -> x == 1 || x == 2);

        assertEquals(1, negativeCorner);
        assertEquals(1, crossingCorner);
    }
}
