package dev.voidcraft.client.tactical;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.helm.NavPlot;
import dev.voidcraft.client.helm.ShipAttitude;
import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.client.seat.holo.RadarGlobe;
import dev.voidcraft.client.sensor.ContactPlotPresentation;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.IffRelation;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.joml.Matrix4d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0135 Amendment 2: the Tactical console's radar is heading up on the world's level, as the Helm's own plot is,
 * and claims no distance it was not told. Every geometry case is checked against {@link NavPlot#place}, not against
 * the radar itself.
 */
class PlotRadarTest {

    private static final PlotRadar.Frame AT_REST = frameOf(new Matrix4d());
    private static final double EYE_X = 3.0;
    private static final double EYE_Y = 64.0;
    private static final double EYE_Z = -7.0;

    @Test
    @DisplayName("at rest her heading (+Z) is up the screen and her starboard (-X) right")
    void headingUpAtRest() {
        assertEquals(PlotRadar.Up.HEADING, AT_REST.up());
        PlotRadar.Mark ahead = only(PlotRadar.of(List.of(positioned(1, 0, 0, 100)), 0, 0, 0, AT_REST));
        assertEquals(PlotRadar.Kind.PLACED, ahead.kind());
        assertEquals(0.0, ahead.x(), 1e-9);
        assertEquals(-0.4, ahead.y(), 1e-9, "100 m off her bow on the 250 m disc is 0.4 radii up the screen");
        PlotRadar.Mark starboard = only(PlotRadar.of(List.of(positioned(2, -100, 0, 0)), 0, 0, 0, AT_REST));
        assertEquals(0.4, starboard.x(), 1e-9, "Minecraft is right-handed: facing +Z, the right hand is -X");
        assertEquals(0.0, starboard.y(), 1e-9);
    }

    @Test
    @DisplayName("at every heading, and rolled, pitched, inverted or both, every contact kind agrees with NavPlot")
    void agreesWithTheHelmsPlotAtEveryAttitude() {
        List<Matrix4d> poses = new ArrayList<>();
        for (int heading = 0; heading < 360; heading += 30) {
            poses.add(new Matrix4d().rotateY(Math.toRadians(-heading)));
        }
        poses.add(new Matrix4d().rotateZ(Math.PI / 2.0));
        poses.add(new Matrix4d().rotateZ(Math.PI));
        poses.add(new Matrix4d().rotateX(-Math.PI / 4.0));
        poses.add(new Matrix4d().rotateY(Math.toRadians(-30)).rotateX(Math.toRadians(-45)));
        poses.add(new Matrix4d().rotateY(Math.toRadians(-110)).rotateZ(Math.toRadians(70))
                .rotateX(Math.toRadians(20)));
        for (Matrix4d pose : poses) {
            ShipAttitude attitude = ShipAttitude.fromShipToWorld(pose);
            assertAgreesWithNavPlot(frameOf(pose), attitude.headingDegrees(), attitude.toString());
        }
    }

    @Test
    @DisplayName("nose straight up or down there is no heading: north up, as NavPlot at heading 180, never NaN")
    void verticalHasNoHeading() {
        for (Matrix4d pose : new Matrix4d[] {new Matrix4d().rotateX(-Math.PI / 2.0),
            new Matrix4d().rotateX(Math.PI / 2.0), new Matrix4d().rotateY(1.0).rotateX(Math.toRadians(-88.5))}) {
            assertTrue(PlotRadar.headingOf(pose).isEmpty());
            PlotRadar.Frame frame = frameOf(pose);
            assertEquals(PlotRadar.Up.NORTH, frame.up());
            assertAgreesWithNavPlot(frame, 180.0, "vertical");
        }
        assertTrue(PlotRadar.headingOf(new Matrix4d().rotateX(Math.toRadians(-85))).isPresent(),
                "five degrees from vertical still has a heading");
    }

    @Test
    @DisplayName("a keeper holds her last heading while her bow is vertical or a few frames lack her transform")
    void keeperHoldsTheLastGoodHeading() {
        PlotRadar.Keeper keeper = new PlotRadar.Keeper();
        Optional<Long> ship = Optional.of(7L);
        Matrix4d east = new Matrix4d().rotateY(Math.PI / 2.0);
        assertEquals(270.0, keeper.frame(ship, Optional.of(east)).headingDegrees(), 1e-9);
        PlotRadar.Frame vertical = keeper.frame(ship, Optional.of(new Matrix4d().rotateX(-Math.PI / 2.0)));
        assertEquals(PlotRadar.Up.HEADING, vertical.up());
        assertEquals(270.0, vertical.headingDegrees(), 1e-9, "the last good heading, not north and not NaN");
        for (int i = 0; i < PlotRadar.Keeper.HOLD_FRAMES; i++) {
            assertEquals(PlotRadar.Up.HEADING, keeper.frame(ship, Optional.empty()).up(), "frame " + i);
        }
        assertEquals(PlotRadar.Up.NORTH, keeper.frame(ship, Optional.empty()).up(), "then north, and says so");
        assertEquals(270.0, keeper.frame(ship, Optional.of(east)).headingDegrees(), 1e-9);
        assertEquals(PlotRadar.Up.NORTH,
                keeper.frame(Optional.of(8L), Optional.of(new Matrix4d().rotateX(-Math.PI / 2.0))).up(),
                "another ship does not inherit her heading");
        assertEquals(PlotRadar.Up.NORTH, keeper.frame(Optional.empty(), Optional.empty()).up());
    }

    @Test
    @DisplayName("height is the world's up, and a climb does not move a contact off her heading")
    void heightIsTheWorlds() {
        PlotRadar.Mark above = only(PlotRadar.of(List.of(positioned(1, 0, 100, 100)), 0, 0, 0, AT_REST));
        assertTrue(above.height() > 0.0);
        PlotRadar.Frame climbing = frameOf(new Matrix4d().rotateX(Math.toRadians(-60)));
        PlotRadar.Mark level = only(PlotRadar.of(List.of(positioned(2, 0, 0, 200)), 0, 0, 0, climbing));
        assertEquals(0.0, level.height(), 1e-9, "level with her in the world is level on the disc");
        assertEquals(-0.8, level.y(), 1e-9, "and dead ahead on her heading");
        PlotRadar.Mark north = only(PlotRadar.of(List.of(positioned(3, 0, 0, -200)), 0, 0, 0, climbing));
        assertEquals(0.8, north.y(), 1e-9, "200 m north is astern of her, not on her own dart");
    }

    @Test
    @DisplayName("with no transform for her the disc is north up: east right, north ahead, north on the top rim")
    void northUpWithoutHer() {
        PlotRadar.Frame frame = new PlotRadar.Keeper().frame(Optional.empty(), Optional.empty());
        assertEquals(PlotRadar.Up.NORTH, frame.up());
        PlotRadar.Mark north = only(PlotRadar.of(List.of(positioned(1, 0, 0, -125)), 0, 0, 0, frame));
        assertEquals(-0.5, north.y(), 1e-9);
        PlotRadar.Mark east = only(PlotRadar.of(List.of(positioned(2, 125, 0, 0)), 0, 0, 0, frame));
        assertEquals(0.5, east.x(), 1e-9);
        assertArrayEquals(new double[] {0.0, -1.0}, PlotRadar.of(List.of(), 0, 0, 0, frame).north(), 1e-9);
    }

    @Test
    @DisplayName("its level rotation is a symmetric reflection, so reading it by rows or by columns is the same")
    void theFrameIsSymmetric() {
        // Why a transposed read of the frame is an equivalent mutant, not a missed one: the frame is a rotation about
        // the vertical composed with a mirror (right = heading + 90 on a y-down screen), and that is symmetric.
        for (int heading = 0; heading < 360; heading += 17) {
            double[] m = PlotRadar.headingUp(heading).worldToRadar();
            assertEquals(m[2], m[6], 1e-12);
            assertEquals(-1.0, m[0] * m[8] - m[2] * m[6], 1e-12, "a mirror: determinant -1");
        }
    }

    @Test
    @DisplayName("one scale on both axes, the globe's range steps, and past 10 km the rim; overhead keeps its sign")
    void rangeAndClipping() {
        PlotRadar.Picture near = PlotRadar.of(List.of(positioned(1, 0, 0, 106)), 0, 0, 0, AT_REST);
        assertEquals(250.0, near.rangeMetres(), "a drone 106 m off is on the 250 m disc, clear of the centre");
        PlotRadar.Mark diagonal = only(PlotRadar.of(List.of(positioned(2, -300, 0, 300)), 0, 0, 0, AT_REST));
        assertEquals(Math.abs(diagonal.x()), Math.abs(diagonal.y()), 1e-9, "45 degrees reads as 45 degrees");
        PlotRadar.Mark far = only(PlotRadar.of(List.of(positioned(3, 0, 0, -20_000)), 0, 0, 0, AT_REST));
        assertEquals(PlotRadar.Kind.CLIPPED, far.kind());
        assertEquals(1.0, far.y(), 1e-9, "astern, on the rim");
        PlotRadar.Mark overhead = only(PlotRadar.of(List.of(positioned(4, 1, 20_000, 0)), 0, 0, 0, AT_REST));
        assertEquals(PlotRadar.Kind.CLIPPED, overhead.kind());
        assertTrue(Math.hypot(overhead.x(), overhead.y()) < 0.05, "straight above: no bearing to point along");
        assertTrue(overhead.height() > 0.0, "so the projector points its chevron up by the height's sign");
        PlotRadar.Mark below = only(PlotRadar.of(List.of(positioned(5, 0, -20_000, 0)), 0, 0, 0, AT_REST));
        assertTrue(below.height() < 0.0);
    }

    @Test
    @DisplayName("a bearing-only contact is a strobe on the rim, with its sector's span, never at its band's distance")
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
        PlotRadar.Mark unbanded = only(PlotRadar.of(List.of(bearingOnly(4, 170, 190, 0, 0)), 0, 0, 0, AT_REST));
        assertEquals(PlotRadar.Kind.STROBE, unbanded.kind());
        assertEquals(0.0, unbanded.x(), 1e-9);
        assertEquals(-1.0, unbanded.y(), 1e-9, "south is dead ahead of her at rest");
        PlotRadar.Picture bandOnly = PlotRadar.of(List.of(bandOnly(5)), 0, 0, 0, AT_REST);
        assertTrue(bandOnly.marks().isEmpty());
        assertEquals(1, bandOnly.notOnDisc(), "and is counted as not on the disc");
    }

    @Test
    @DisplayName("a coarse sector is drawn as its whole span, clockwise, ending where NavPlot puts its far edge")
    void sectorSpan() {
        PlotRadar.Frame frame = PlotRadar.headingUp(40.0);
        PlotRadar.Mark quarter = only(PlotRadar.of(List.of(bearingOnly(6, 0, 90, 0, 4)), 0, 0, 0, frame));
        assertEquals(Math.PI / 2.0, quarter.sectorSweep(), 1e-9, "a 0 to 90 sector spans a quarter of the rim");
        for (double edge : new double[] {0.0, 90.0}) {
            double angle = edge == 0.0 ? quarter.sectorStart() : quarter.sectorStart() + quarter.sectorSweep();
            // The sector's edge as a world direction: bearings are clockwise from north (-Z).
            NavPlot.Mark helm = NavPlot.place(0, 0, 40.0, Math.sin(Math.toRadians(edge)),
                    -Math.cos(Math.toRadians(edge)), 1.0);
            assertEquals(helm.x(), Math.cos(angle), 1e-9, "edge " + edge);
            assertEquals(helm.y(), Math.sin(angle), 1e-9, "edge " + edge);
        }
    }

    @Test
    @DisplayName("on a full disc the designated and the locked strobes, banded or not, stay and the rest give way")
    void fullDiscKeepsTheDesignatedAndTheLocked() {
        List<OverlayContact> crowd = new ArrayList<>();
        for (int i = 0; i < RadarGlobe.MAX_BLIPS; i++) {
            crowd.add(positioned(100 + i, 10 + i, 0, 0));
        }
        OverlayContact designated = new OverlayContact(new ContactToken(6), ContactState.TRACKED, 0, false, 0, 0, 0,
                16, 0, 1, true, 10, 20, false, 0, 0, false, 0, 0, 0, Optional.empty(), Optional.empty(), 0, true,
                OverlayContact.Priority.SELECTED);
        OverlayContact lockedUnbanded = new OverlayContact(new ContactToken(9), ContactState.TRACKED, 0, false, 0, 0,
                0, 16, 0, 1, true, 200, 210, false, 0, 0, false, 0, 0, 0, Optional.empty(),
                Optional.of(LockState.LOCKED), 0, false, OverlayContact.Priority.LOCKED);
        crowd.add(lockedUnbanded);
        PlotRadar.Picture locked = PlotRadar.of(crowd, 0, 0, 0, AT_REST);
        assertEquals(RadarGlobe.MAX_BLIPS, locked.marks().size());
        assertEquals(PlotRadar.Kind.STROBE, locked.marks().get(0).kind(), "the locked strobe leads");
        assertEquals(PlotRadar.LockMark.LOCKED, locked.marks().get(0).lock());
        assertEquals(1, locked.notOnDisc(), "and the last of the rest is counted off the disc");
        crowd.add(designated);
        crowd.add(bearingOnly(10, 300, 320, 1, 4));
        PlotRadar.Picture full = PlotRadar.of(crowd, 0, 0, 0, AT_REST);
        assertTrue(full.marks().get(0).blip().selected());
        assertEquals(PlotRadar.LockMark.LOCKED, full.marks().get(1).lock());
        assertEquals(PlotRadar.LockMark.ACQUIRING, full.marks().get(2).lock(), "the banded strobe is acquiring");
        assertEquals(3, full.notOnDisc());
        assertFalse(full.targetOffDisc());
    }

    @Test
    @DisplayName("a designated contact the disc cannot place is named as off the disc")
    void designatedOffDisc() {
        OverlayContact bandOnly = new OverlayContact(new ContactToken(5), ContactState.TRACKED, 0, false, 0, 0, 0, 16,
                0, 1, false, 0, 0, true, 1, 4, false, 0, 0, 0, Optional.empty(), Optional.empty(), 0, true,
                OverlayContact.Priority.SELECTED);
        PlotRadar.Picture picture = PlotRadar.of(List.of(bandOnly, positioned(1, 0, 0, 50)), 0, 0, 0, AT_REST);
        assertTrue(picture.targetOffDisc());
        assertEquals(1, picture.notOnDisc());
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
    @DisplayName("the designated contact leads, and each lock is marked by its own state; UNLOCKED holds none")
    void designationAndLocks() {
        PlotRadar.Picture picture = PlotRadar.of(List.of(
                positioned(1, 50, 0, 0, ContactState.TRACKED, 0, Optional.of(LockState.UNLOCKED), false),
                positioned(2, 60, 0, 0, ContactState.TRACKED, 0, Optional.of(LockState.ACQUIRING), false),
                positioned(3, 70, 0, 0, ContactState.TRACKED, 0, Optional.of(LockState.LOCKED), true)),
                0, 0, 0, AT_REST);
        assertTrue(picture.marks().get(0).blip().selected(), "the designated first, drawn over the rest");
        assertEquals(PlotRadar.LockMark.LOCKED, picture.marks().get(0).lock());
        assertEquals(PlotRadar.LockMark.ACQUIRING, picture.marks().get(1).lock());
        assertEquals(PlotRadar.LockMark.NONE, picture.marks().get(2).lock());
        assertFalse(picture.marks().get(2).blip().locked(), "UNLOCKED is no lock record");
        assertEquals(PlotRadar.LockMark.DEGRADED, PlotRadar.LockMark.of(Optional.of(LockState.DEGRADED)));
        assertEquals(PlotRadar.LockMark.BROKEN, PlotRadar.LockMark.of(Optional.of(LockState.BROKEN)));
        assertEquals(PlotRadar.LockMark.NONE, PlotRadar.LockMark.of(Optional.of(LockState.RELEASED)));
    }

    @Test
    @DisplayName("a decoy reported with a contact's fields is drawn exactly as that contact")
    void decoyIndistinguishable() {
        PlotRadar.Mark ship = only(PlotRadar.of(List.of(positioned(4, 90, 5, -40)), 0, 0, 0, AT_REST));
        PlotRadar.Mark decoy = only(PlotRadar.of(List.of(positioned(5, 90, 5, -40)), 0, 0, 0, AT_REST));
        assertEquals(ship, decoy);
    }

    @Test
    @DisplayName("the cache folds again only for a new report, another frame or another block of the eye")
    void cache() {
        PlotRadar.Cache cache = new PlotRadar.Cache();
        AtomicInteger reads = new AtomicInteger();
        Object report = new Object();
        List<OverlayContact> contacts = List.of(positioned(1, 0, 0, 100));
        PlotRadar.Picture first = cache.picture(report, () -> {
            reads.incrementAndGet();
            return contacts;
        }, 0.2, 0.2, 0.2, AT_REST);
        assertSame(first, cache.picture(report, () -> {
            reads.incrementAndGet();
            return contacts;
        }, 0.9, 0.9, 0.9, AT_REST), "the same block, report and frame: the same picture");
        assertEquals(1, reads.get());
        assertNotSame(first, cache.picture(report, () -> contacts, 1.1, 0.2, 0.2, AT_REST), "another block");
        assertNotSame(first, cache.picture(report, () -> contacts, 1.1, 0.2, 0.2, PlotRadar.headingUp(10)));
        cache.picture(new Object(), () -> {
            reads.incrementAndGet();
            return contacts;
        }, 1.1, 0.2, 0.2, PlotRadar.headingUp(10));
        assertEquals(2, reads.get(), "a new report is read once");
        assertEquals(contacts, cache.contacts());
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
        assertSame(PlotRadar.rangeLabel(500), PlotRadar.rangeLabel(500), "kept once made");
    }

    /**
     * Positioned (with a height that must not matter), banded and unbanded strobes at each of twelve bearings land
     * where {@link NavPlot#place} puts the same point at {@code heading}.
     */
    private static void assertAgreesWithNavPlot(PlotRadar.Frame frame, double heading, String what) {
        for (int bearing = 15; bearing < 360; bearing += 30) {
            double sin = Math.sin(Math.toRadians(bearing));
            double cos = Math.cos(Math.toRadians(bearing));
            // NavPlot's compass is the Helm's (clockwise from +Z); a contact's bearing is clockwise from north (-Z).
            double helmBearing = (bearing + 180.0) % 360.0;
            double px = EYE_X + 150.0 * -Math.sin(Math.toRadians(helmBearing));
            double pz = EYE_Z + 150.0 * Math.cos(Math.toRadians(helmBearing));
            assertEquals(EYE_X + 150.0 * sin, px, 1e-9);
            assertEquals(EYE_Z - 150.0 * cos, pz, 1e-9);
            NavPlot.Mark helm = NavPlot.place(EYE_X, EYE_Z, heading, px, pz, 250.0);
            String at = what + ", bearing " + bearing;
            PlotRadar.Mark placed = only(PlotRadar.of(List.of(positioned(1, px, EYE_Y + 40.0, pz)), EYE_X, EYE_Y,
                    EYE_Z, frame));
            assertEquals(helm.x(), placed.x(), 1e-9, "positioned across, " + at);
            assertEquals(helm.y(), placed.y(), 1e-9, "positioned ahead, " + at);
            for (int count : new int[] {4, 0}) {
                PlotRadar.Mark strobe = only(PlotRadar.of(List.of(bearingOnly(2, bearing - 10, bearing + 10, 0,
                        count)), EYE_X, EYE_Y, EYE_Z, frame));
                assertEquals(helm.x() / 0.6, strobe.x(), 1e-9, "strobe across, band count " + count + ", " + at);
                assertEquals(helm.y() / 0.6, strobe.y(), 1e-9, "strobe ahead, band count " + count + ", " + at);
            }
        }
    }

    private static PlotRadar.Frame frameOf(Matrix4d pose) {
        return new PlotRadar.Keeper().frame(Optional.of(1L), Optional.of(pose));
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
