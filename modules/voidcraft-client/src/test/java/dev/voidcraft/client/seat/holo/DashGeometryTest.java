package dev.voidcraft.client.seat.holo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The cockpit dash's arithmetic (ADR-0130 Amendment 2). */
class DashGeometryTest {

    private static RadarGlobe.Blip blip(double x, double y, double z, boolean beyond) {
        return new RadarGlobe.Blip(x, y, z, RadarGlobe.Kind.POSITIONED, Optional.empty(), false, Optional.empty(),
                beyond, 1.0, false);
    }

    @Test
    @DisplayName("flat displays are nose up: ahead is up the screen, right is right, height is kept apart")
    void noseUp() {
        DashGeometry.Flat ahead = DashGeometry.place(blip(0.0, 0.0, 0.5, false), 1000.0, 1000.0);
        assertEquals(0.0, ahead.x(), 1e-9);
        assertEquals(-0.5, ahead.y(), 1e-9, "ahead is up the screen");
        DashGeometry.Flat right = DashGeometry.place(blip(0.5, 0.25, 0.0, false), 1000.0, 1000.0);
        assertEquals(0.5, right.x(), 1e-9);
        assertEquals(0.25, right.height(), 1e-9);
        assertFalse(right.clipped());
    }

    @Test
    @DisplayName("a wider display shrinks what the globe placed, and pins what it cannot reach to its edge")
    void ranges() {
        DashGeometry.Flat half = DashGeometry.place(blip(0.0, 0.0, 1.0, false), 2000.0, 4000.0);
        assertEquals(-0.5, half.y(), 1e-9);
        DashGeometry.Flat far = DashGeometry.place(blip(0.8, 0.0, 0.8, false), 10_000.0, 5_000.0);
        assertEquals(1.0, Math.hypot(far.x(), far.y()), 1e-9);
        assertTrue(far.clipped());
        assertTrue(DashGeometry.place(blip(0.0, 0.0, 1.0, true), 1000.0, 1000.0).clipped(),
                "a blip the globe pinned is still marked pinned");
        assertThrows(IllegalArgumentException.class, () -> DashGeometry.place(blip(0, 0, 0, false), 0.0, 1.0));
        RadarGlobe.Blip sector = new RadarGlobe.Blip(0.5, 0.0, 0.5, RadarGlobe.Kind.BEARING, Optional.empty(), false,
                Optional.empty(), false, 1.0, false);
        assertThrows(IllegalArgumentException.class, () -> DashGeometry.place(sector, 1000.0, 1000.0),
                "a bearing-only contact is never given a place on a metric display");
    }

    @Test
    @DisplayName("a bearing-only contact is a direction on the rim, with no distance")
    void bearings() {
        RadarGlobe.Blip right = new RadarGlobe.Blip(0.3, 0.0, 0.0, RadarGlobe.Kind.BEARING, Optional.empty(), false,
                Optional.empty(), false, 1.0, false);
        double[] direction = DashGeometry.bearing(right);
        assertEquals(1.0, direction[0], 1e-9);
        assertEquals(0.0, direction[1], 1e-9);
        RadarGlobe.Blip ahead = new RadarGlobe.Blip(0.0, 0.0, 0.9, RadarGlobe.Kind.BEARING, Optional.empty(), false,
                Optional.empty(), false, 1.0, false);
        assertEquals(-1.0, DashGeometry.bearing(ahead)[1], 1e-9);
    }

    @Test
    @DisplayName("the radar shows the globe's own range: nothing is drawn further out than the picture reaches")
    void radarIsTheGlobe() {
        RadarGlobe.Picture picture = new RadarGlobe.Picture(2000.0, java.util.List.of(blip(0.0, 0.0, 0.5, false)));
        assertEquals(2000.0, DashGeometry.radarRange(picture));
    }

    @Test
    @DisplayName("the map zooms to the positioned contacts, never past the globe, and a bearing does not move it")
    void mapZoom() {
        RadarGlobe.Picture close = new RadarGlobe.Picture(1000.0, java.util.List.of(blip(0.0, 0.0, 0.07, false)));
        assertEquals(150.0, DashGeometry.mapRange(close), "a drone at 70 m fills a 150 m map");
        RadarGlobe.Picture far = new RadarGlobe.Picture(2000.0, java.util.List.of(blip(0.0, 0.5, 0.45, false)));
        assertEquals(2_000.0, DashGeometry.mapRange(far), "900 m and a margin is past 1 km; height is not range");
        RadarGlobe.Picture pinned = new RadarGlobe.Picture(10_000.0, java.util.List.of(blip(0.0, 0.0, 1.0, true)));
        assertEquals(10_000.0, DashGeometry.mapRange(pinned), "past the globe's range, the map stays at the globe's");
        assertEquals(150.0, DashGeometry.mapRange(RadarGlobe.Picture.EMPTY));
        RadarGlobe.Picture small = new RadarGlobe.Picture(1000.0, java.util.List.of(blip(0.0, 0.0, 0.95, false)));
        assertEquals(1000.0, DashGeometry.mapRange(small), "the map never reaches past the globe");
        RadarGlobe.Picture sectorOnly = new RadarGlobe.Picture(2000.0, java.util.List.of(new RadarGlobe.Blip(0.0, 0.0,
                0.9, RadarGlobe.Kind.BEARING, Optional.empty(), false, Optional.empty(), false,
                1.0, false)));
        assertEquals(150.0, DashGeometry.mapRange(sectorOnly), "a bearing has no distance to zoom to");
    }

    @Test
    @DisplayName("a gauge lights a segment for any charge and all of them only when full")
    void segments() {
        assertEquals(0, DashGeometry.lit(0, 5));
        assertEquals(1, DashGeometry.lit(1, 5));
        assertEquals(1, DashGeometry.lit(200, 5));
        assertEquals(2, DashGeometry.lit(201, 5));
        assertEquals(4, DashGeometry.lit(999, 5));
        assertEquals(5, DashGeometry.lit(1000, 5));
        assertEquals(5, DashGeometry.lit(1500, 5));
        assertEquals(0, DashGeometry.lit(-3, 5));
    }

    @Test
    @DisplayName("no report, no shield band: the target bar never invents one")
    void noReportNoBand() {
        assertTrue(DashGeometry.shieldBand(Optional.empty(), 7L).isEmpty());
    }
}
