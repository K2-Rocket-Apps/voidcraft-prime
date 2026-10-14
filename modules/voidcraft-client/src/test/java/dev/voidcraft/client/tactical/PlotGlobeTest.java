package dev.voidcraft.client.tactical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.client.seat.holo.RadarGlobe;
import dev.voidcraft.client.sensor.ContactPlotLayout;
import dev.voidcraft.client.sensor.ContactPlotPresentation;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.IffRelation;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0131 Amendment 1: the Tactical console's globe is north up, as its 2D plot is, and claims no height. */
class PlotGlobeTest {

    @Test
    @DisplayName("north is the globe's front, drawn at the top; east is its right")
    void northUp() {
        RadarGlobe.Blip north = PlotGlobe.of(List.of(positioned(1, 0, 0, -800)), 0, 0, 0).blips().get(0);
        assertEquals(0.8, north.z(), 1e-9, "800 m north on the 1 km globe is 0.8 radii to its front");
        RadarGlobe.Picture near = PlotGlobe.of(List.of(positioned(1, 0, 0, -106)), 0, 0, 0);
        assertEquals(250.0, near.rangeMetres(), "a drone 106 m off is on the 250 m globe, clear of the centre");
        assertTrue(PlotGlobe.project(north.x(), north.y(), north.z()).y() < 0, "and is drawn above the centre");
        RadarGlobe.Blip east = PlotGlobe.of(List.of(positioned(2, 600, 0, 0)), 0, 0, 0).blips().get(0);
        assertEquals(0.6, east.x(), 1e-9);
        assertEquals(0.6, PlotGlobe.project(east.x(), east.y(), east.z()).x(), 1e-9, "and to the right");
    }

    @Test
    @DisplayName("a bearing strobe stands where the 2D plot puts it: bearing 90 is east, on the equator")
    void bearingAgreesWithThePlot() {
        RadarGlobe.Blip blip = PlotGlobe.of(List.of(bearingOnly(3, 80, 100, 3, 4)), 0, 0, 0).blips().get(0);
        assertEquals(RadarGlobe.Kind.BEARING, blip.kind());
        assertEquals(0.875, blip.x(), 1e-9);
        assertEquals(0.0, blip.y());
        assertEquals(0.0, blip.z(), 1e-9);
    }

    @Test
    @DisplayName("a contact above the ship is drawn above its foot on the equator, so the stalk reads as height")
    void heightReadsAsHeight() {
        RadarGlobe.Blip blip = PlotGlobe.of(List.of(positioned(4, 0, 500, -500)), 0, 0, 0).blips().get(0);
        PlotGlobe.Point head = PlotGlobe.project(blip.x(), blip.y(), blip.z());
        PlotGlobe.Point foot = PlotGlobe.project(blip.x(), 0.0, blip.z());
        assertTrue(head.y() < foot.y());
        assertEquals(head.x(), foot.x(), 1e-12, "the stalk is vertical on the screen");
    }

    @Test
    @DisplayName("the far side of the globe is behind it, the near side in front")
    void depth() {
        assertTrue(PlotGlobe.project(0, 0, 1).depth() > 0, "north is the far side, seen from the south");
        assertTrue(PlotGlobe.project(0, 0, -1).depth() < 0);
        assertEquals(0.0, PlotGlobe.project(0, 0, 0).depth());
    }

    @Test
    @DisplayName("the caption's range is the globe's step: metres below a kilometre, whole kilometres from one")
    void range() {
        assertEquals("250 M", PlotGlobe.rangeLabel(RadarGlobe.Picture.EMPTY));
        assertEquals("500 M", PlotGlobe.rangeLabel(PlotGlobe.of(List.of(positioned(5, 400, 0, 0)), 0, 0, 0)));
        assertEquals("5 KM", PlotGlobe.rangeLabel(PlotGlobe.of(List.of(positioned(5, 4_000, 0, 0)), 0, 0, 0)));
    }

    @Test
    @DisplayName("a strobe's direction is the 2D plot's own: ContactPlotLayout's offsets point the same way")
    void strobeDirectionIsThePlots() {
        for (double from = 0; from < 360; from += 20) {
            double middle = from + 10;
            RadarGlobe.Blip blip = PlotGlobe.of(List.of(bearingOnly(7, from, from + 20, 1, 2)), 0, 0, 0)
                    .blips().get(0);
            PlotGlobe.Point point = PlotGlobe.project(blip.x(), blip.y(), blip.z());
            assertEquals(sign(ContactPlotLayout.offsetX(middle, 1.0, 1000)), sign(point.x() * 1000),
                    "east-west at " + middle);
            assertEquals(sign(ContactPlotLayout.offsetY(middle, 1.0, 1000)), sign(point.y() * 1000),
                    "north-south at " + middle);
        }
    }

    private static long sign(double pixels) {
        return Long.signum(Math.round(pixels));
    }

    @Test
    @DisplayName("a LOST track is left off, as the plot leaves it out; an aged or stale one fades and is hollow")
    void contactStateIsHonoured() {
        assertTrue(PlotGlobe.of(List.of(positioned(8, 100, 0, 0, ContactState.LOST, 0)), 0, 0, 0)
                .blips().isEmpty());
        RadarGlobe.Blip fresh = PlotGlobe.of(List.of(positioned(9, 100, 0, 0, ContactState.TRACKED, 0)), 0, 0, 0)
                .blips().get(0);
        RadarGlobe.Blip stale = PlotGlobe.of(List.of(positioned(9, 100, 0, 0, ContactState.STALE,
                ContactPlotPresentation.FADE_FULL_TICKS)), 0, 0, 0).blips().get(0);
        assertEquals(1.0, fresh.fade());
        assertEquals(ContactPlotPresentation.FADE_FLOOR, stale.fade(), 1e-9);
        assertFalse(fresh.dashed());
        assertTrue(stale.dashed());
    }

    private static OverlayContact positioned(long token, double x, double y, double z) {
        return positioned(token, x, y, z, ContactState.TRACKED, 0);
    }

    private static OverlayContact positioned(long token, double x, double y, double z, ContactState state, int age) {
        return new OverlayContact(new ContactToken(token), state, age, true, x, y, z, 16, 0, 1, false,
                0, 0, false, 0, 0, false, 0, 0, 0, Optional.of(IffRelation.HOSTILE), Optional.empty(), 0, false,
                OverlayContact.Priority.OTHER);
    }

    private static OverlayContact bearingOnly(long token, double from, double to, int bucket, int count) {
        return new OverlayContact(new ContactToken(token), ContactState.TRACKED, 0, false, 0, 0, 0, 16, 0, 1, true,
                from, to, true, bucket, count, false, 0, 0, 0, Optional.empty(), Optional.of(LockState.ACQUIRING), 0,
                false, OverlayContact.Priority.LOCKED);
    }
}
