package dev.voidcraft.client.seat.holo;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsPowerSummary;
import dev.voidcraft.contract.systems.SystemsShieldFace;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The seat's hologram rig, without a renderer (ADR-0131): its layout, its one conversion to ship space, its boot and
 * shutdown, its radar globe and its panels' values.
 */
class HoloRigTest {

    private static final double[] IDENTITY = {1, 0, 0, 0, 1, 0, 0, 0, 1};

    // ------------------------------------------------------------------ layout

    @Test
    @DisplayName("the own-ship miniature, in any attitude, sits over no sheet and stays in reach")
    void hullMiniatureClear() {
        double half = HoloRigLayout.hullHalfDegrees();
        for (RigPanel panel : RigPanel.values()) {
            boolean apartInYaw = Math.abs(panel.yawDegrees() - HoloRigLayout.HULL_YAW_DEGREES)
                    >= HoloRigLayout.halfWidthDegrees(panel) + half;
            boolean apartInPitch = Math.abs(panel.pitchDegrees() - HoloRigLayout.HULL_PITCH_DEGREES)
                    >= HoloRigLayout.halfHeightDegrees(panel) + half;
            assertTrue(apartInYaw || apartInPitch, "the miniature overlaps " + panel);
        }
        assertTrue(Math.abs(HoloRigLayout.HULL_YAW_DEGREES) + half < HoloRigLayout.YAW_CLAMP_DEGREES);
        assertTrue(-HoloRigLayout.HULL_PITCH_DEGREES + half < HoloRigLayout.PITCH_DOWN_DEGREES);
    }

    @Test
    @DisplayName("no two projections overlap as seen from the seated eye")
    void noOverlap() {
        RigPanel[] panels = RigPanel.values();
        for (int i = 0; i < panels.length; i++) {
            for (int j = i + 1; j < panels.length; j++) {
                RigPanel a = panels[i];
                RigPanel b = panels[j];
                boolean apartInYaw = Math.abs(a.yawDegrees() - b.yawDegrees())
                        >= HoloRigLayout.halfWidthDegrees(a) + HoloRigLayout.halfWidthDegrees(b);
                boolean apartInPitch = Math.abs(a.pitchDegrees() - b.pitchDegrees())
                        >= HoloRigLayout.halfHeightDegrees(a) + HoloRigLayout.halfHeightDegrees(b);
                assertTrue(apartInYaw || apartInPitch, a + " overlaps " + b);
            }
        }
    }

    @Test
    @DisplayName("the status strip and both glasses are in view looking ahead at 70 degrees; all are in head reach")
    void inViewAndReach() {
        double halfVertical = 35.0;
        double halfHorizontal = Math.toDegrees(Math.atan(Math.tan(Math.toRadians(halfVertical)) * 16.0 / 9.0));
        for (RigPanel panel : List.of(RigPanel.STATUS, RigPanel.OWN_SHIP, RigPanel.TARGET)) {
            assertTrue(Math.abs(panel.yawDegrees()) <= halfHorizontal, panel + " is in view ahead");
            assertTrue(Math.abs(panel.pitchDegrees()) + HoloRigLayout.halfHeightDegrees(panel) <= halfVertical,
                    panel + " is in view ahead");
        }
        for (RigPanel panel : RigPanel.values()) {
            assertTrue(Math.abs(panel.yawDegrees()) + HoloRigLayout.halfWidthDegrees(panel)
                    < HoloRigLayout.YAW_CLAMP_DEGREES, panel + " in yaw reach");
            assertTrue(panel.pitchDegrees() - HoloRigLayout.halfHeightDegrees(panel)
                    > -HoloRigLayout.PITCH_DOWN_DEGREES, panel + " in pitch reach");
        }
    }

    @Test
    @DisplayName("every point of a sheet is its distance from the eye, and its middle is where its angles say")
    void sheetsAreOnTheirCylinder() {
        double[] point = new double[3];
        for (RigPanel panel : RigPanel.values()) {
            if (!panel.sheet()) {
                continue;
            }
            for (double u : new double[] {0, 0.5, 1}) {
                HoloRigLayout.point(panel, u, 0.5, point);
                double dx = point[0];
                double dy = point[1] - HoloRigLayout.EYE_HEIGHT;
                double dz = point[2];
                assertEquals(panel.distanceMetres(), Math.sqrt(dx * dx + dy * dy + dz * dz), 1e-9, panel + " u=" + u);
            }
            double[] centre = HoloRigLayout.centre(panel);
            assertEquals(panel.yawDegrees(), Math.toDegrees(Math.atan2(centre[0], centre[2])), 1e-9);
            HoloRigLayout.point(panel, 0, 0, point);
            double[] bottom = new double[3];
            HoloRigLayout.point(panel, 0, 1, bottom);
            assertTrue(point[1] > bottom[1], "v runs top to bottom on " + panel);
            HoloRigLayout.point(panel, 1, 0, bottom);
            double rightOfLeft = (bottom[0] - point[0]) * Math.cos(Math.toRadians(panel.yawDegrees()))
                    - (bottom[2] - point[2]) * Math.sin(Math.toRadians(panel.yawDegrees()));
            assertTrue(rightOfLeft > 0, "u runs left to right on " + panel);
        }
    }

    @Test
    void exteriorCameraHasItsOwnPrivateProjection() {
        assertTrue(java.util.Arrays.stream(RigPanel.values()).anyMatch(panel -> panel.name().equals("CAMERA")
                && panel.sheet() && !panel.shared()), "the local exterior camera needs its own private sheet");
    }

    // ------------------------------------------------------------------ seat frame

    @Test
    @DisplayName("a chair facing south puts its pilot's right hand west and its front south")
    void seatFrameSouth() {
        SeatFrame frame = new SeatFrame(10, 64, -3, 0, 1);
        double[] out = new double[3];
        frame.toShip(new double[] {1, 0, 0}, out);
        assertArrayEquals(new double[] {9.5, 64, -2.5}, out, 1e-12);
        frame.toShip(new double[] {0, 2, 1}, out);
        assertArrayEquals(new double[] {10.5, 66, -1.5}, out, 1e-12);
    }

    @Test
    @DisplayName("each facing is a quarter-turn: front, right and up stay a right-handed set")
    void seatFrameEveryFacing() {
        int[][] facings = {{0, 1}, {1, 0}, {0, -1}, {-1, 0}};
        double[] right = new double[3];
        double[] up = new double[3];
        double[] forward = new double[3];
        for (int[] facing : facings) {
            SeatFrame frame = new SeatFrame(0, 0, 0, facing[0], facing[1]);
            frame.directionToShip(new double[] {1, 0, 0}, right);
            frame.directionToShip(new double[] {0, 1, 0}, up);
            frame.directionToShip(new double[] {0, 0, 1}, forward);
            assertArrayEquals(new double[] {facing[0], 0, facing[1]}, forward, 1e-12);
            // Block space (+x east, +y up, +z south) is right-handed, so right x forward points up.
            double crossY = right[2] * forward[0] - right[0] * forward[2];
            assertEquals(1.0, crossY, 1e-12, "facing " + facing[0] + "," + facing[1]);
            assertEquals(1.0, up[1], 1e-12);
        }
        assertThrows(IllegalArgumentException.class, () -> new SeatFrame(0, 0, 0, 1, 1));
    }

    // ------------------------------------------------------------------ lifecycle

    @Test
    @DisplayName("a boot runs lenses, ring, sweep, sheets, then hull and globe, and ends lit")
    void boot() {
        HoloRigLifecycle rig = new HoloRigLifecycle();
        rig.update(true, 1_000, false);
        assertEquals(HoloRigLifecycle.State.BOOTING, rig.state());
        HoloRigLifecycle.Frame start = rig.frame(1_000, false);
        assertEquals(0.0, start.lens(), 1e-9);
        assertEquals(0.0, start.content(), 1e-9);
        HoloRigLifecycle.Frame sweep = rig.frame(1_275, false);
        assertEquals(1.0, sweep.lens(), 1e-9);
        assertEquals(0.5, sweep.scan(), 1e-9);
        assertTrue(sweep.ring() > 0, "the ripple runs out");
        assertEquals(0.0, sweep.brackets(), 1e-9, "no sheet before 400 ms");
        HoloRigLifecycle.Frame flicker = rig.frame(1_620, false);
        assertTrue(flicker.content() == 0.3 || flicker.content() == 0.0, "first content is 30% with dropouts");
        HoloRigLifecycle.Frame late = rig.frame(1_950, false);
        assertEquals(1.0, late.content(), 1e-9);
        assertTrue(late.hull() > 0 && late.hull() < 1, "the hologram is still assembling");
        HoloRigLifecycle.Frame staggered = rig.sheet(rig.frame(1_450, false), 3, 1_450, false);
        assertEquals(0.0, staggered.brackets(), 1e-9, "the fourth sheet starts 180 ms later");
        rig.update(true, 1_000 + HoloRigLifecycle.BOOT_MS, false);
        assertEquals(HoloRigLifecycle.State.ON, rig.state());
        assertEquals(HoloRigLifecycle.Frame.LIT, rig.frame(2_400, false));
    }

    @Test
    @DisplayName("a shutdown collapses the content, retracts the frames and goes dark; a re-light boots again")
    void shutdown() {
        HoloRigLifecycle rig = new HoloRigLifecycle();
        rig.update(true, 0, false);
        rig.update(true, 2_000, false);
        rig.update(false, 3_000, false);
        assertEquals(HoloRigLifecycle.State.SHUTTING_DOWN, rig.state());
        assertEquals(1.0, rig.frame(3_200, false).collapse(), 1e-9);
        assertTrue(rig.frame(3_200, false).frames() > 0, "frames retract after the content");
        rig.update(false, 3_000 + HoloRigLifecycle.SHUTDOWN_MS, false);
        assertEquals(HoloRigLifecycle.State.OFF, rig.state());
        assertFalse(rig.visible());
        rig.update(true, 5_000, false);
        rig.update(false, 5_050, false);
        rig.update(true, 5_100, false);
        assertEquals(HoloRigLifecycle.State.BOOTING, rig.state(), "lit again mid-shutdown boots again");
    }

    @Test
    @DisplayName("a boot cut short shuts down from where it had got, never flashing to full first")
    void interruptedBoot() {
        HoloRigLifecycle rig = new HoloRigLifecycle();
        rig.update(true, 0, false);
        HoloRigLifecycle.Frame reached = rig.frame(300, false);
        assertEquals(0.0, reached.content(), 1e-9, "no content yet at 300 ms");
        rig.update(false, 300, false);
        for (long t = 300; t <= 300 + HoloRigLifecycle.SHUTDOWN_MS; t += 10) {
            HoloRigLifecycle.Frame frame = rig.frame(t, false);
            assertEquals(0.0, frame.content(), 1e-9, "at " + t);
            assertEquals(0.0, frame.hull(), 1e-9, "at " + t);
            assertEquals(0.0, frame.globe(), 1e-9, "at " + t);
            assertTrue(frame.brackets() <= reached.brackets() + 1e-9, "at " + t);
            assertTrue(frame.lens() <= reached.lens() + 1e-9, "at " + t);
        }
    }

    @Test
    @DisplayName("reduced flashing leaves the boot's content dropouts out")
    void reducedFlash() {
        HoloRigLifecycle rig = new HoloRigLifecycle();
        rig.update(true, 0, false, true);
        for (long t = 600; t < 660; t++) {
            assertEquals(0.3, rig.frame(t, false).content(), 1e-9, "at " + t);
        }
    }

    @Test
    @DisplayName("reduced motion is one short fade either way, with no ripple, sweep or dropout")
    void reducedMotion() {
        HoloRigLifecycle rig = new HoloRigLifecycle();
        rig.update(true, 0, true);
        HoloRigLifecycle.Frame mid = rig.frame(75, true);
        assertEquals(0.5, mid.content(), 1e-9);
        assertTrue(mid.ring() < 0 && mid.scan() < 0);
        rig.update(true, HoloRigLifecycle.REDUCED_FADE_MS, true);
        assertEquals(HoloRigLifecycle.State.ON, rig.state());
    }

    // ------------------------------------------------------------------ radar globe

    private static OverlayContact positioned(long token, double x, double y, double z, Optional<IffRelation> iff,
            boolean selected) {
        return new OverlayContact(new ContactToken(token), ContactState.TRACKED, 0, true, x, y, z, 16, 0, 1, false,
                0, 0, false, 0, 0, false, 0, 0, 0, iff, Optional.empty(), 0, selected,
                selected ? OverlayContact.Priority.SELECTED : OverlayContact.Priority.OTHER);
    }

    private static OverlayContact bearingOnly(long token, double from, double to, int bucket, int count) {
        return new OverlayContact(new ContactToken(token), ContactState.TRACKED, 0, false, 0, 0, 0, 16, 0, 1, true,
                from, to, true, bucket, count, false, 0, 0, 0, Optional.empty(), Optional.of(LockState.ACQUIRING), 0,
                false, OverlayContact.Priority.LOCKED);
    }

    @Test
    @DisplayName("a positioned contact stands at its position on the smallest range that holds it")
    void globePositioned() {
        RadarGlobe.Picture picture = RadarGlobe.of(List.of(positioned(1, 100, 64 + 300, -1_500,
                Optional.of(IffRelation.HOSTILE), true)), 100, 64, 0, IDENTITY);
        assertEquals(2_000.0, picture.rangeMetres());
        RadarGlobe.Blip blip = picture.blips().get(0);
        assertEquals(RadarGlobe.Kind.POSITIONED, blip.kind());
        assertEquals(0.0, blip.x(), 1e-9);
        assertEquals(0.15, blip.y(), 1e-9);
        assertEquals(-0.75, blip.z(), 1e-9);
        assertTrue(blip.selected());
        assertEquals(Optional.of(IffRelation.HOSTILE), blip.relation());
    }

    @Test
    @DisplayName("a bearing-only contact is a strobe on the equator, as far out as its band, and claims no height")
    void globeBearingOnly() {
        RadarGlobe.Picture picture = RadarGlobe.of(List.of(bearingOnly(2, 80, 100, 1, 4)), 0, 0, 0, IDENTITY);
        RadarGlobe.Blip blip = picture.blips().get(0);
        assertEquals(RadarGlobe.Kind.BEARING, blip.kind());
        assertEquals(0.0, blip.y());
        assertEquals(0.375, Math.hypot(blip.x(), blip.z()), 1e-9);
        assertEquals(0.375, blip.x(), 1e-9, "bearing 90 is east, which is +x in this unrotated frame");
        assertTrue(blip.locked(), "an acquiring lock is a lock that is not released");
        assertEquals(Optional.empty(), blip.relation(), "an undisclosed relation stays unknown");
    }

    @Test
    @DisplayName("a contact past ten kilometres is pinned to the shell and marked beyond")
    void globeBeyond() {
        RadarGlobe.Picture picture = RadarGlobe.of(List.of(positioned(3, 30_000, 0, 0, Optional.empty(), false)),
                0, 0, 0, IDENTITY);
        assertEquals(10_000.0, picture.rangeMetres());
        assertTrue(picture.blips().get(0).beyond());
        assertEquals(1.0, picture.blips().get(0).x(), 1e-9);
    }

    @Test
    @DisplayName("two contacts with the same disclosed fields are drawn the same, whatever is behind them")
    void globeDecoyIndistinguishable() {
        OverlayContact a = positioned(4, 500, 0, 0, Optional.of(IffRelation.HOSTILE), false);
        OverlayContact b = positioned(5, 500, 0, 0, Optional.of(IffRelation.HOSTILE), false);
        RadarGlobe.Blip one = RadarGlobe.of(List.of(a), 0, 0, 0, IDENTITY).blips().get(0);
        RadarGlobe.Blip two = RadarGlobe.of(List.of(b), 0, 0, 0, IDENTITY).blips().get(0);
        assertEquals(one, two);
    }

    // ------------------------------------------------------------------ panels' values

    @Test
    @DisplayName("before any report arrives every own-ship value is unknown, never a default")
    void ownShipUnknown() {
        SeatHudModel.OwnShip own = SeatHudModel.ownShip(Optional.empty(), Optional.empty(), OptionalInt.empty(),
                word -> new SeatHudModel.Pips(4, 4, 4));
        assertTrue(own.faces().isEmpty());
        assertTrue(own.power().isEmpty() && own.plant().isEmpty() && own.hull().isEmpty() && own.pips().isEmpty());
        assertTrue(own.shieldsPermille().isEmpty());
        assertEquals(SeatHudModel.OwnShip.UNKNOWN, own);
    }

    @Test
    @DisplayName("an empty systems report gives six unfitted faces and no shield figure")
    void ownShipEmptySystems() {
        ShipSystemsProjection empty = systems(List.of(), new SystemsPowerSummary(false, 0, 0, 0, 0, 0, 0, 0, 0));
        SeatHudModel.OwnShip own = SeatHudModel.ownShip(Optional.of(empty), Optional.empty(), OptionalInt.of(7),
                word -> new SeatHudModel.Pips(word, 4, 4));
        assertEquals(ShieldRegion.values().length, own.faces().size());
        assertTrue(own.faces().stream().noneMatch(SeatHudModel.Face::fitted));
        assertTrue(own.shieldsPermille().isEmpty());
        assertEquals(new SeatHudModel.Pips(7, 4, 4), own.pips().orElseThrow());
    }

    @Test
    @DisplayName("a fitted face reads its charge, a collapsed one reads none, and power reads the plant's own figures")
    void ownShipFromSystems() {
        ShipSystemsProjection report = systems(List.of(
                new SystemsShieldFace(ShieldRegion.FORWARD, 800, 100, true, false, 1),
                new SystemsShieldFace(ShieldRegion.AFT, 900, 100, true, true, 1),
                new SystemsShieldFace(ShieldRegion.PORT, 0, 0, false, false, 0),
                new SystemsShieldFace(ShieldRegion.STARBOARD, 0, 0, false, false, 0),
                new SystemsShieldFace(ShieldRegion.DORSAL, 0, 0, false, false, 0),
                new SystemsShieldFace(ShieldRegion.VENTRAL, 0, 0, false, false, 0)),
                new SystemsPowerSummary(true, 1, 0, 1152, 1038, 1038, 1038, 100, 500));
        SeatHudModel.OwnShip own = SeatHudModel.ownShip(Optional.of(report), Optional.empty(), OptionalInt.empty(),
                word -> new SeatHudModel.Pips(4, 4, 4));
        assertTrue(own.faces().get(ShieldRegion.FORWARD.ordinal()).fitted());
        assertEquals(400, own.shieldsPermille().getAsInt(), "the collapsed face counts as empty");
        assertEquals(new SeatHudModel.Power(1038, 1152, 1038, 1038, 500), own.power().orElseThrow());
        assertTrue(own.pips().isEmpty(), "no Helm page, no pips");
    }

    private static ShipSystemsProjection systems(List<SystemsShieldFace> faces, SystemsPowerSummary power) {
        return new ShipSystemsProjection(List.of(), List.of(), 0, faces, power, List.of(), 0, List.of(), 0,
                List.of(), 0, List.of(), 0, ShieldColour.BLUE, 0);
    }

    @Test
    @DisplayName("the contact stack lists the designated target first, then locks, at most five")
    void contactStack() {
        List<OverlayContact> contacts = List.of(positioned(9, 300, 0, 400, Optional.empty(), false),
                bearingOnly(8, 10, 20, 2, 4), positioned(7, 0, 0, 0, Optional.of(IffRelation.NEUTRAL), true),
                positioned(6, 1, 0, 0, Optional.empty(), false), positioned(5, 2, 0, 0, Optional.empty(), false),
                positioned(4, 3, 0, 0, Optional.empty(), false));
        List<SeatHudModel.ContactRow> rows = SeatHudModel.contacts(contacts, 0, 0, 0);
        assertEquals(SeatHudModel.CONTACT_ROWS, rows.size());
        assertEquals(7, rows.get(0).token());
        assertEquals(8, rows.get(1).token());
        assertTrue(rows.get(1).rangeMetres().isEmpty(), "no position, no range in metres");
        assertEquals(new SeatHudModel.Band(2, 4), rows.get(1).rangeBand().orElseThrow());
        assertEquals(500, rows.get(2).rangeMetres().getAsInt());
    }
}
