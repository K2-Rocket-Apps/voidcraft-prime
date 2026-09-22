package dev.voidcraft.adapter.fabric.client.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.projectile.ImpactEffectStyle;
import java.util.List;
import java.util.Optional;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ImpactGeometryTest {

    @Test
    @DisplayName("a billboard within range is centred on the given point, with corners spread by the half size")
    void aBillboardIsCentredWithSpreadCorners() {
        Vector3d centre = new Vector3d(0.0, 0.0, -10.0);

        Optional<TorpedoTrailGeometry.Billboard> billboard = ImpactGeometry.buildBillboard(centre, 2.0);

        assertTrue(billboard.isPresent());
        Vector3d midpoint = new Vector3d(billboard.get().bottomLeft()).add(billboard.get().topRight()).mul(0.5);
        assertEquals(centre.x, midpoint.x, 1e-9);
        assertEquals(centre.y, midpoint.y, 1e-9);
        assertEquals(centre.z, midpoint.z, 1e-9);
    }

    @Test
    @DisplayName("a billboard past the draw range is refused")
    void aBillboardPastDrawRangeIsRefused() {
        Vector3d farAway = new Vector3d(ImpactEffectStyle.MAX_DRAW_RANGE_METRES * 2.0, 0.0, 0.0);

        assertTrue(ImpactGeometry.buildBillboard(farAway, 1.0).isEmpty());
    }

    @Test
    @DisplayName("a billboard exactly at the viewer's own position still resolves, via the degenerate fallback")
    void aBillboardAtTheViewerResolves() {
        Optional<TorpedoTrailGeometry.Billboard> billboard =
                ImpactGeometry.buildBillboard(new Vector3d(0.0, 0.0, 0.0), 1.0);

        assertTrue(billboard.isPresent());
    }

    @Test
    @DisplayName("a zero or negative half size builds a degenerate, present billboard rather than throwing")
    void aNonPositiveHalfSizeDoesNotThrow() {
        Vector3d centre = new Vector3d(0.0, 0.0, -5.0);

        assertTrue(ImpactGeometry.buildBillboard(centre, 0.0).isPresent());
        assertTrue(ImpactGeometry.buildBillboard(centre, -3.0).isPresent());
    }

    @Test
    @DisplayName("spark directions are deterministic: the same round id always scatters the same way")
    void sparkDirectionsAreDeterministic() {
        List<Vector3dc> first = ImpactGeometry.sparkDirections(42L, 8);
        List<Vector3dc> second = ImpactGeometry.sparkDirections(42L, 8);

        assertEquals(first, second);
    }

    @Test
    @DisplayName("spark directions are unit vectors")
    void sparkDirectionsAreUnitVectors() {
        for (Vector3dc direction : ImpactGeometry.sparkDirections(7L, 8)) {
            assertEquals(1.0, direction.length(), 1e-9);
        }
    }

    @Test
    @DisplayName("different round ids scatter differently")
    void differentRoundsScatterDifferently() {
        List<Vector3dc> a = ImpactGeometry.sparkDirections(1L, 8);
        List<Vector3dc> b = ImpactGeometry.sparkDirections(2L, 8);

        assertTrue(!a.equals(b));
    }

    @Test
    @DisplayName("a zero count asks for no directions")
    void zeroCountAsksForNothing() {
        assertTrue(ImpactGeometry.sparkDirections(1L, 0).isEmpty());
    }

    @Test
    @DisplayName("a negative count is refused")
    void negativeCountIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> ImpactGeometry.sparkDirections(1L, -1));
    }
}
