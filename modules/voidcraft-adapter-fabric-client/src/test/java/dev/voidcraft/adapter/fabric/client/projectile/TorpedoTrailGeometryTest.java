package dev.voidcraft.adapter.fabric.client.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.projectile.LaunchFlashStyle;
import java.util.List;
import java.util.Optional;
import org.joml.Vector3d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The shape of one trail's ribbon and one launch flash, with no client running: how many quads a
 * chain of points costs, how a segment tapers with its points' fractions, and that nothing produced
 * here can reach a vertex buffer as a NaN.
 */
class TorpedoTrailGeometryTest {

    private static final double MAX_HALF_WIDTH = 0.2;

    private static TorpedoTrailGeometry.Vertex vertex(double x, double y, double z, double fraction) {
        return new TorpedoTrailGeometry.Vertex(new Vector3d(x, y, z), fraction);
    }

    private static void assertAllFinite(List<TorpedoTrailGeometry.Quad> quads) {
        for (TorpedoTrailGeometry.Quad quad : quads) {
            for (Vector3d corner : List.of(quad.a(), quad.b(), quad.c(), quad.d())) {
                assertTrue(Double.isFinite(corner.x) && Double.isFinite(corner.y) && Double.isFinite(corner.z),
                        "a non-finite corner reaches the vertex buffer as a NaN: " + corner);
            }
        }
    }

    @Test
    @DisplayName("fewer than two points builds no ribbon at all")
    void fewerThanTwoPointsBuildsNothing() {
        assertTrue(TorpedoTrailGeometry.buildRibbon(List.of(), MAX_HALF_WIDTH).isEmpty());
        assertTrue(TorpedoTrailGeometry.buildRibbon(
                List.of(vertex(0, 0, 10, 1.0)), MAX_HALF_WIDTH).isEmpty());
    }

    @Test
    @DisplayName("a chain of points costs exactly one quad per consecutive pair")
    void aChainCostsOneQuadPerSegment() {
        List<TorpedoTrailGeometry.Vertex> points = List.of(
                vertex(0, 0, 10, 0.2), vertex(0, 0, 12, 0.6), vertex(0, 0, 14, 1.0));

        List<TorpedoTrailGeometry.Quad> quads = TorpedoTrailGeometry.buildRibbon(points, MAX_HALF_WIDTH);

        assertEquals(2, quads.size());
    }

    @Test
    @DisplayName("each segment's width scales with its own points' remaining-life fraction")
    void segmentWidthScalesWithFraction() {
        List<TorpedoTrailGeometry.Vertex> points = List.of(
                vertex(0, 0, 10, 0.25), vertex(0, 0, 12, 1.0));

        TorpedoTrailGeometry.Quad quad = TorpedoTrailGeometry.buildRibbon(points, MAX_HALF_WIDTH).get(0);

        double startWidth = new Vector3d(quad.a()).sub(quad.d()).length();
        double endWidth = new Vector3d(quad.b()).sub(quad.c()).length();
        assertEquals(2.0 * MAX_HALF_WIDTH * 0.25, startWidth, 1e-9, "the older end is narrower");
        assertEquals(2.0 * MAX_HALF_WIDTH * 1.0, endWidth, 1e-9, "the newer end is at full width");
        assertEquals(0.25, quad.startFraction());
        assertEquals(1.0, quad.endFraction());
    }

    @Test
    @DisplayName("two coincident points fall back to a fixed basis rather than a NaN")
    void coincidentPointsStayDrawable() {
        List<TorpedoTrailGeometry.Vertex> points = List.of(
                vertex(5, 5, 5, 1.0), vertex(5, 5, 5, 0.5));

        assertAllFinite(TorpedoTrailGeometry.buildRibbon(points, MAX_HALF_WIDTH));
    }

    @Test
    @DisplayName("a segment aligned with world-up still builds a drawable ribbon")
    void segmentAlongWorldUpStaysDrawable() {
        List<TorpedoTrailGeometry.Vertex> points = List.of(
                vertex(0, 0, 0, 1.0), vertex(0, 10, 0, 0.5));

        assertAllFinite(TorpedoTrailGeometry.buildRibbon(points, MAX_HALF_WIDTH));
    }

    @Test
    @DisplayName("a launch flash is a square, camera-facing billboard of the given half size")
    void launchFlashIsASquareBillboardFacingTheViewer() {
        Vector3d centre = new Vector3d(0, 0, 20);

        TorpedoTrailGeometry.Billboard flash =
                TorpedoTrailGeometry.buildLaunchFlash(centre, 1.5).orElseThrow();

        assertEquals(3.0, new Vector3d(flash.bottomLeft()).sub(flash.bottomRight()).length(), 1e-9);
        assertEquals(3.0, new Vector3d(flash.bottomLeft()).sub(flash.topLeft()).length(), 1e-9);
        Vector3d normal = new Vector3d(flash.topLeft()).sub(flash.bottomLeft())
                .cross(new Vector3d(flash.bottomRight()).sub(flash.bottomLeft())).normalize();
        Vector3d toViewer = new Vector3d(centre).negate().normalize();
        assertEquals(1.0, Math.abs(normal.dot(toViewer)), 1e-9, "a billboard faces the camera");
    }

    @Test
    @DisplayName("a launch flash exactly at the viewpoint still builds a quad rather than a NaN")
    void launchFlashAtTheViewpointStaysDrawable() {
        TorpedoTrailGeometry.Billboard flash =
                TorpedoTrailGeometry.buildLaunchFlash(new Vector3d(0, 0, 0), 1.0).orElseThrow();

        for (Vector3d corner : List.of(
                flash.bottomLeft(), flash.bottomRight(), flash.topLeft(), flash.topRight())) {
            assertTrue(Double.isFinite(corner.x) && Double.isFinite(corner.y) && Double.isFinite(corner.z));
        }
    }

    @Test
    @DisplayName("a launch flash inside the draw range is built")
    void launchFlashInsideDrawRangeIsBuilt() {
        Vector3d centre = new Vector3d(LaunchFlashStyle.MAX_DRAW_RANGE_METRES - 1.0, 0, 0);

        assertTrue(TorpedoTrailGeometry.buildLaunchFlash(centre, 1.0).isPresent());
    }

    @Test
    @DisplayName("a launch flash past the draw range is refused, not drawn")
    void launchFlashPastDrawRangeIsRefused() {
        // The boundary itself is still drawable (drawable() uses <=, mirroring
        // PointDefenseGeometry.drawable exactly); only strictly past it is refused.
        Vector3d pastRange = new Vector3d(LaunchFlashStyle.MAX_DRAW_RANGE_METRES + 1.0, 0, 0);

        assertTrue(TorpedoTrailGeometry.buildLaunchFlash(pastRange, 1.0).isEmpty());
    }

    @Test
    @DisplayName("a launch flash at a finite but illegitimate coordinate is refused, not drawn as Infinity")
    void launchFlashAtAnUndrawableCoordinateIsRefused() {
        Vector3d absurd = new Vector3d(1.0e39, 0, 0);

        Optional<TorpedoTrailGeometry.Billboard> flash = TorpedoTrailGeometry.buildLaunchFlash(absurd, 1.0);

        assertFalse(flash.isPresent(), "a coordinate finite enough to store is not the same as one "
                + "that can survive a cast to float without becoming Infinity");
    }
}
