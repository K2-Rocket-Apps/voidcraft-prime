package dev.voidcraft.client.tactical;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.helm.NavPlot;
import dev.voidcraft.client.helm.ShipAttitude;
import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.client.sensor.ContactPlotPresentation;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.IffRelation;
import java.util.List;
import java.util.Optional;
import org.joml.Matrix4d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0134 Amendment 2: the Tactical console's radar is her deck seen from above, bow up, and claims no distance. */
class PlotRadarTest {

    private static final PlotRadar.Frame AT_REST = PlotRadar.bowUp(new Matrix4d());

    @Test
    @DisplayName("her bow is up the screen and her starboard right: ship-local +Z ahead, -X right")
    void bowUpAtRest() {
        PlotRadar.Mark ahead = only(PlotRadar.of(List.of(positioned(1, 0, 0, 100)), 0, 0, 0, AT_REST));
        assertEquals(PlotRadar.Kind.PLACED, ahead.kind());
        assertEquals(0.0, ahead.x(), 1e-9);
        assertEquals(-0.4, ahead.y(), 1e-9, "100 m off her bow on the 250 m disc is 0.4 radii up the screen");
        PlotRadar.Mark starboard = only(PlotRadar.of(List.of(positioned(2, -100, 0, 0)), 0, 0, 0, AT_REST));
        assertEquals(0.4, starboard.x(), 1e-9, "Minecraft is right-handed: facing +Z, the right hand is -X");
        assertEquals(0.0, starboard.y(), 1e-9);
        assertEquals(PlotRadar.Up.BOW, PlotRadar.of(List.of(), 0, 0, 0, AT_REST).up());
    }

    @Test
    @DisplayName("the disc turns with her: bow east puts east ahead, south to starboard and north on the left rim")
    void turnsWithHer() {
        Matrix4d east = new Matrix4d().rotateY(Math.PI / 2.0);
        PlotRadar.Frame frame = PlotRadar.bowUp(east);
        assertEquals(270.0, ShipAttitude.fromShipToWorld(east).headingDegrees(), 1e-9,
                "the Helm reads her heading 270 off the same transform");
        PlotRadar.Mark ahead = only(PlotRadar.of(List.of(positioned(1, 200, 0, 0)), 0, 0, 0, frame));
        assertEquals(0.0, ahead.x(), 1e-9);
        assertEquals(-0.8, ahead.y(), 1e-9);
        PlotRadar.Mark south = only(PlotRadar.of(List.of(positioned(2, 0, 0, 200)), 0, 0, 0, frame));
        assertEquals(0.8, south.x(), 1e-9, "facing east, south is to starboard");
        PlotRadar.Picture picture = PlotRadar.of(List.of(), 0, 0, 0, frame);
        assertArrayEquals(new double[] {-1.0, 0.0}, picture.north().orElseThrow(), 1e-9, "north is to port");
    }

    @Test
    @DisplayName("every bearing agrees with the Helm's own heading-up plot (NavPlot), at every heading")
    void agreesWithTheHelmsPlot() {
        for (int heading = 0; heading < 360; heading += 30) {
            // Her heading is clockwise from +Z seen from above, so her yaw about +Y is its negative.
            Matrix4d pose = new Matrix4d().rotateY(Math.toRadians(-heading));
            assertEquals(heading, ShipAttitude.fromShipToWorld(pose).headingDegrees() % 360.0, 1e-6);
            PlotRadar.Frame frame = PlotRadar.bowUp(pose);
            for (int bearing = 0; bearing < 360; bearing += 45) {
                double px = 3.0 + 150.0 * -Math.sin(Math.toRadians(bearing));
                double pz = -7.0 + 150.0 * Math.cos(Math.toRadians(bearing));
                PlotRadar.Mark mark = only(PlotRadar.of(List.of(positioned(1, px, 64, pz)), 3, 64, -7, frame));
                NavPlot.Mark helm = NavPlot.place(3, -7, heading, px, pz, 250.0);
                assertEquals(helm.x(), mark.x(), 1e-9, "across at heading " + heading + ", point " + bearing);
                assertEquals(helm.y(), mark.y(), 1e-9, "ahead at heading " + heading + ", point " + bearing);
            }
        }
    }

    @Test
    @DisplayName("height is above or below her deck, so a contact level with her while she climbs is below it")
    void heightIsHerDecks() {
        PlotRadar.Mark above = only(PlotRadar.of(List.of(positioned(1, 0, 100, 100)), 0, 0, 0, AT_REST));
        assertTrue(above.height() > 0.0);
        // Nose up 30 degrees: a contact level with her and dead ahead in the world is below her deck.
        PlotRadar.Frame climbing = PlotRadar.bowUp(new Matrix4d().rotateX(-Math.PI / 6.0));
        assertTrue(ShipAttitude.fromShipToWorld(new Matrix4d().rotateX(-Math.PI / 6.0)).pitchDegrees() > 29.0);
        PlotRadar.Mark level = only(PlotRadar.of(List.of(positioned(2, 0, 0, 200)), 0, 0, 0, climbing));
        assertTrue(level.height() < 0.0, "below her deck");
        assertTrue(level.y() < 0.0, "and still ahead of her");
        assertEquals(0.0, level.x(), 1e-9);
    }

    @Test
    @DisplayName("with no transform for her the disc is north up, and says so: east right, north ahead")
    void northUpWithoutHer() {
        PlotRadar.Frame frame = PlotRadar.frameOf(Optional.empty());
        assertEquals(PlotRadar.Up.NORTH, frame.up());
        PlotRadar.Mark north = only(PlotRadar.of(List.of(positioned(1, 0, 0, -125)), 0, 0, 0, frame));
        assertEquals(-0.5, north.y(), 1e-9);
        PlotRadar.Mark east = only(PlotRadar.of(List.of(positioned(2, 125, 0, 0)), 0, 0, 0, frame));
        assertEquals(0.5, east.x(), 1e-9);
        assertArrayEquals(new double[] {0.0, -1.0}, PlotRadar.of(List.of(), 0, 0, 0, frame).north().orElseThrow(),
                1e-9);
        assertEquals(PlotRadar.Up.BOW, PlotRadar.frameOf(Optional.of(new Matrix4d())).up());
    }

    @Test
    @DisplayName("one scale on both axes, the globe's range steps, and past 10 km the rim with no range claimed")
    void rangeAndClipping() {
        PlotRadar.Picture near = PlotRadar.of(List.of(positioned(1, 0, 0, 106)), 0, 0, 0, AT_REST);
        assertEquals(250.0, near.rangeMetres(), "a drone 106 m off is on the 250 m disc, clear of the centre");
        PlotRadar.Mark diagonal = only(PlotRadar.of(List.of(positioned(2, -300, 0, 300)), 0, 0, 0, AT_REST));
        assertEquals(Math.abs(diagonal.x()), Math.abs(diagonal.y()), 1e-9, "45 degrees reads as 45 degrees");
        PlotRadar.Mark far = only(PlotRadar.of(List.of(positioned(3, 0, 0, -20_000)), 0, 0, 0, AT_REST));
        assertEquals(PlotRadar.Kind.CLIPPED, far.kind());
        assertEquals(1.0, Math.hypot(far.x(), far.y()), 1e-9);
        assertEquals(1.0, far.y(), 1e-9, "astern, on the rim");
    }

    @Test
    @DisplayName("a bearing-only contact is a strobe on the rim at its bearing, never at its band's distance")
    void strobes() {
        // Bearing 80 to 100 from north: east. At rest her starboard is west, so east is to port, on the left rim.
        PlotRadar.Picture picture = PlotRadar.of(List.of(bearingOnly(3, 80, 100, 1, 4)), 0, 0, 0, AT_REST);
        PlotRadar.Mark strobe = only(picture);
        assertEquals(PlotRadar.Kind.STROBE, strobe.kind());
        assertEquals(-1.0, strobe.x(), 1e-9);
        assertEquals(0.0, strobe.y(), 1e-9);
        assertEquals(0.0, strobe.height());
        assertTrue(picture.strobes());
        assertFalse(PlotRadar.of(List.of(positioned(1, 0, 0, 10)), 0, 0, 0, AT_REST).strobes());
        // A bearing told with no range band is a strobe too: the rim needs no band. A band alone has no direction.
        PlotRadar.Mark unbanded = only(PlotRadar.of(List.of(bearingOnly(4, 170, 190, 0, 0)), 0, 0, 0, AT_REST));
        assertEquals(PlotRadar.Kind.STROBE, unbanded.kind());
        assertEquals(0.0, unbanded.x(), 1e-9);
        assertEquals(-1.0, unbanded.y(), 1e-9, "south is dead ahead of her at rest");
        assertTrue(PlotRadar.of(List.of(bandOnly(5)), 0, 0, 0, AT_REST).marks().isEmpty());
    }

    @Test
    @DisplayName("a designated strobe with no band still leads the list, over the positioned contacts")
    void designatedStrobeLeads() {
        OverlayContact designated = new OverlayContact(new ContactToken(6), ContactState.TRACKED, 0, false, 0, 0, 0,
                16, 0, 1, true, 10, 20, false, 0, 0, false, 0, 0, 0, Optional.empty(), Optional.empty(), 0, true,
                OverlayContact.Priority.SELECTED);
        PlotRadar.Picture picture = PlotRadar.of(List.of(positioned(1, 50, 0, 0), designated), 0, 0, 0, AT_REST);
        assertEquals(2, picture.marks().size());
        assertTrue(picture.marks().get(0).blip().selected());
        assertEquals(PlotRadar.Kind.STROBE, picture.marks().get(0).kind());
        // On a full disc too: the designated strobe leads and the last of the rest gives way.
        List<OverlayContact> crowd = new java.util.ArrayList<>();
        for (int i = 0; i < dev.voidcraft.client.seat.holo.RadarGlobe.MAX_BLIPS; i++) {
            crowd.add(positioned(100 + i, 10 + i, 0, 0));
        }
        crowd.add(designated);
        PlotRadar.Picture full = PlotRadar.of(crowd, 0, 0, 0, AT_REST);
        assertEquals(dev.voidcraft.client.seat.holo.RadarGlobe.MAX_BLIPS, full.marks().size());
        assertTrue(full.marks().get(0).blip().selected());
    }

    @Test
    @DisplayName("a LOST track is left off; an aged, stale one keeps the plot's fade and dash")
    void contactState() {
        assertTrue(PlotRadar.of(List.of(positioned(8, 100, 0, 0, ContactState.LOST, 0, Optional.empty(), false)),
                0, 0, 0, AT_REST).marks().isEmpty());
        PlotRadar.Mark stale = only(PlotRadar.of(List.of(positioned(9, 100, 0, 0, ContactState.STALE,
                ContactPlotPresentation.FADE_FULL_TICKS, Optional.empty(), false)), 0, 0, 0, AT_REST));
        assertEquals(ContactPlotPresentation.FADE_FLOOR, stale.blip().fade(), 1e-9);
        assertTrue(stale.blip().dashed());
    }

    @Test
    @DisplayName("the designated contact leads, and each lock is marked by its own state")
    void designationAndLocks() {
        PlotRadar.Picture picture = PlotRadar.of(List.of(
                positioned(1, 50, 0, 0, ContactState.TRACKED, 0, Optional.empty(), false),
                positioned(2, 60, 0, 0, ContactState.TRACKED, 0, Optional.of(LockState.ACQUIRING), false),
                positioned(3, 70, 0, 0, ContactState.TRACKED, 0, Optional.of(LockState.LOCKED), true)),
                0, 0, 0, AT_REST);
        assertTrue(picture.marks().get(0).blip().selected(), "the designated first, drawn over the rest");
        assertEquals(PlotRadar.LockMark.LOCKED, picture.marks().get(0).lock());
        assertEquals(PlotRadar.LockMark.ACQUIRING, picture.marks().get(1).lock());
        assertEquals(PlotRadar.LockMark.NONE, picture.marks().get(2).lock());
        assertEquals(PlotRadar.LockMark.DEGRADED, PlotRadar.LockMark.of(Optional.of(LockState.DEGRADED)));
        assertEquals(PlotRadar.LockMark.BROKEN, PlotRadar.LockMark.of(Optional.of(LockState.BROKEN)));
        assertEquals(PlotRadar.LockMark.NONE, PlotRadar.LockMark.of(Optional.of(LockState.RELEASED)));
        assertEquals(PlotRadar.LockMark.NONE, PlotRadar.LockMark.of(Optional.of(LockState.UNLOCKED)));
    }

    @Test
    @DisplayName("a decoy reported with a contact's fields is drawn exactly as that contact")
    void decoyIndistinguishable() {
        PlotRadar.Mark ship = only(PlotRadar.of(List.of(positioned(4, 90, 5, -40)), 0, 0, 0, AT_REST));
        PlotRadar.Mark decoy = only(PlotRadar.of(List.of(positioned(5, 90, 5, -40)), 0, 0, 0, AT_REST));
        assertEquals(ship, decoy);
    }

    @Test
    @DisplayName("the sweep turns clockwise from ahead once every 4 s, and reduced motion stands it still, ahead")
    void sweep() {
        AccessibilityConfig normal = AccessibilityConfig.defaults();
        AccessibilityConfig still = new AccessibilityConfig(true, false, false, 1.0, false, true);
        assertEquals(-Math.PI / 2.0, PlotRadar.sweepAngle(0, normal), 1e-9);
        assertEquals(0.0, PlotRadar.sweepAngle(1_000, normal), 1e-9, "a quarter turn on: screen right");
        assertEquals(PlotRadar.sweepAngle(500, normal), PlotRadar.sweepAngle(4_500, normal), 1e-9);
        for (long t : new long[] {0, 1_000, 2_345, 99_999}) {
            assertEquals(-Math.PI / 2.0, PlotRadar.sweepAngle(t, still), 1e-9);
        }
    }

    @Test
    @DisplayName("ranges read in metres below a kilometre and kilometres from one")
    void rangeLabels() {
        assertEquals("250 M", PlotRadar.rangeLabel(250));
        assertEquals("125 M", PlotRadar.rangeLabel(125));
        assertEquals("1 KM", PlotRadar.rangeLabel(1_000));
        assertEquals("2.5 KM", PlotRadar.rangeLabel(2_500));
        assertEquals("10 KM", PlotRadar.rangeLabel(10_000));
    }

    private static PlotRadar.Mark only(PlotRadar.Picture picture) {
        assertEquals(1, picture.marks().size());
        return picture.marks().get(0);
    }

    private static OverlayContact positioned(long token, double x, double y, double z) {
        return positioned(token, x, y, z, ContactState.TRACKED, 0, Optional.empty(), false);
    }

    private static OverlayContact positioned(long token, double x, double y, double z, ContactState state, int age,
            Optional<LockState> lock, boolean selected) {
        return new OverlayContact(new ContactToken(token), state, age, true, x, y, z, 16, 0, 1, false,
                0, 0, false, 0, 0, false, 0, 0, 0, Optional.of(IffRelation.HOSTILE), lock, 0, selected,
                OverlayContact.Priority.OTHER);
    }

    private static OverlayContact bandOnly(long token) {
        return new OverlayContact(new ContactToken(token), ContactState.TRACKED, 0, false, 0, 0, 0, 16, 0, 1, false,
                0, 0, true, 1, 4, false, 0, 0, 0, Optional.empty(), Optional.empty(), 0, false,
                OverlayContact.Priority.OTHER);
    }

    private static OverlayContact bearingOnly(long token, double from, double to, int bucket, int count) {
        return new OverlayContact(new ContactToken(token), ContactState.TRACKED, 0, false, 0, 0, 0, 16, 0, 1, true,
                from, to, count > 0, bucket, count, false, 0, 0, 0, Optional.empty(),
                Optional.of(LockState.ACQUIRING), 0, false, OverlayContact.Priority.LOCKED);
    }
}
