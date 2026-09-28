package dev.voidcraft.client.hud;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.lock.LockIndicatorLayout;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.KnowledgeField;
import java.util.List;
import java.util.OptionalDouble;
import org.joml.Vector3d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0078 D5, the lock-on overlay's second version, decided without an engine: the bracket's corners are
 * anchored to the disclosed hull's projected bounds and scale with range and zoom, whatever way the view
 * is turned or rolled; nearer marks are heavier; the lock ring closes as the lock fills and snaps at
 * LOCKED, and a viewer who reduced motion or flashing sees neither move.
 */
class TacticalOverlayLockOnTest {

    private static final AccessibilityConfig DEFAULTS = AccessibilityConfig.defaults();
    private static final OptionalDouble ROUND = OptionalDouble.of(400.0);
    /** A 104 m hull: bucket 6 of the 16-bucket size band. */
    private static final int SIZE_BUCKET = 6;

    @Test
    @DisplayName("the size band gives the hull's half-size on the scale the server bucketed with")
    void hullRadiusFromTheBand() {
        OverlayMark mark = markAt(OverlayFixtures.north(), new Vector3d(0, 0, -1_000), true);
        assertTrue(mark.hullBox());
        double expected = DisclosureMatrix.SIZE_SCALE_METRES * (SIZE_BUCKET + 0.5)
                / DisclosureMatrix.BANDED_BUCKETS / 2.0;
        assertEquals(104.0, expected, 1e-9);
        assertFalse(markAt(OverlayFixtures.north(), new Vector3d(0, 0, -1_000), false).hullBox(), "no band, no box");
    }

    @Test
    @DisplayName("the bracket encloses the projected hull at every turn and roll of the view")
    void theBracketEnclosesTheHull() {
        int checked = 0;
        for (int yaw = 0; yaw < 360; yaw += 45) {
            for (int pitch = -60; pitch <= 60; pitch += 30) {
                for (int roll = -90; roll <= 90; roll += 45) {
                    ViewPose pose = pose(yaw, pitch, roll, 1);
                    for (double[] across : new double[][] {{0, 0}, {150, 60}, {-200, -90}}) {
                        Vector3d target = ahead(pose, 900.0, across[0], across[1]);
                        OverlayMark mark = markAt(pose, target, true);
                        String at = "yaw " + yaw + " pitch " + pitch + " roll " + roll + " " + across[0];
                        assertEquals(OverlayMark.Kind.BRACKET, mark.kind(), at);
                        assertTrue(mark.hullBox(), at);
                        for (int corner = 0; corner < 8; corner++) {
                            assertTrue(Math.abs(mark.hullCornerX(corner) - mark.x()) <= mark.halfSize() + 1e-6,
                                    at + " corner " + corner + " across");
                            assertTrue(Math.abs(mark.hullCornerY(corner) - mark.y()) <= mark.halfSize() + 1e-6,
                                    at + " corner " + corner + " down");
                        }
                        checked++;
                    }
                }
            }
        }
        assertEquals(8 * 5 * 5 * 3, checked);
    }

    @Test
    @DisplayName("a roll of the view turns the hull box on the glass but never changes the bracket's size")
    void rollTurnsTheBoxNotTheBracket() {
        ViewPose level = pose(30, 10, 0, 1);
        ViewPose rolled = pose(30, 10, 40, 1);
        Vector3d target = ahead(level, 800.0, 0.0, 0.0);
        OverlayMark flat = markAt(level, target, true);
        OverlayMark tilted = markAt(rolled, target, true);
        // Within the centimetre the believed position is disclosed to.
        assertEquals(flat.x(), tilted.x(), 0.01, "the centre of the view is the centre either way");
        assertEquals(flat.y(), tilted.y(), 0.01);
        assertEquals(flat.halfSize(), tilted.halfSize(), 0.01, "the bracket is the same size, rolled");
        assertTrue(Math.abs(flat.hullCornerX(0) - tilted.hullCornerX(0)) > 1.0, "the box turned with the roll");
    }

    @Test
    @DisplayName("the bracket shrinks as the hull draws away, and grows by the zoom")
    void theBracketScalesWithRangeAndZoom() {
        ViewPose pose = OverlayFixtures.north();
        double previous = Double.POSITIVE_INFINITY;
        for (double range : new double[] {400, 800, 1_600, 3_200}) {
            double half = markAt(pose, new Vector3d(0, 0, -range), true).halfSize();
            assertTrue(half < previous, range + " m: " + half);
            previous = half;
        }
        double near = markAt(pose, new Vector3d(0, 0, -1_600), true).halfSize();
        double far = markAt(pose, new Vector3d(0, 0, -3_200), true).halfSize();
        assertEquals(2.0, near / far, 0.15, "twice as far, about half the size");
        for (int zoom = 2; zoom <= ViewZoom.maximum(); zoom *= 2) {
            double zoomed = markAt(pose(0, 0, 0, zoom), new Vector3d(0, 0, -3_200), true).halfSize();
            assertEquals(zoom, zoomed / far, 0.05 * zoom, "zoom " + zoom);
        }
    }

    @Test
    @DisplayName("a near mark is heavier and brighter than a far one, and the designated target never fades far")
    void depthCues() {
        assertEquals(1.0, TacticalOverlay.depthCueOf(10.0));
        assertEquals(1.0, TacticalOverlay.depthCueOf(TacticalOverlay.DEPTH_NEAR_METRES));
        assertEquals(0.0, TacticalOverlay.depthCueOf(TacticalOverlay.DEPTH_FAR_METRES));
        assertEquals(0.0, TacticalOverlay.depthCueOf(Double.NaN));
        double previous = 1.0;
        for (double metres = 200; metres < TacticalOverlay.DEPTH_FAR_METRES; metres *= 1.5) {
            double cue = TacticalOverlay.depthCueOf(metres);
            assertTrue(cue < previous && cue > 0.0, metres + " m: " + cue);
            previous = cue;
        }
        ScienceProjection report = OverlayFixtures.report()
                .with(OverlayFixtures.contact(1L).position(0, 0, -300).velocity(0, 0, 0)
                        .relation(IffRelation.HOSTILE).build(),
                        OverlayFixtures.contact(2L).position(40, 0, -3_000).velocity(0, 0, 0)
                                .relation(IffRelation.HOSTILE).build(),
                        OverlayFixtures.contact(3L).position(-40, 0, -9_000).velocity(0, 0, 0)
                                .relation(IffRelation.HOSTILE).build())
                .select(3L)
                .build();
        List<OverlayMark> marks = TacticalOverlay.marksOf(OverlayFixtures.north(), report, DEFAULTS, ROUND);
        OverlayMark near = OverlayFixtures.markOf(marks, 1L);
        OverlayMark far = OverlayFixtures.markOf(marks, 2L);
        OverlayMark target = OverlayFixtures.markOf(marks, 3L);
        assertTrue(near.depthCue() > far.depthCue());
        assertTrue(near.drawnOpacity() > far.drawnOpacity(), near.drawnOpacity() + " vs " + far.drawnOpacity());
        assertEquals(TacticalOverlay.DEPTH_OPACITY_FLOOR, far.depthOpacity(), 0.05);
        assertEquals(near.opacity(), far.opacity(), 1e-9, "depth is not trust: the mark's own opacity is untouched");
        assertEquals(0.0, target.depthCue());
        assertEquals(TacticalOverlay.DEPTH_OPACITY_FLOOR_SELECTED, target.depthOpacity(), 1e-9,
                "the designated target never fades below its floor");
    }

    @Test
    @DisplayName("the lock ring closes from outside as the lock fills and sits settled at LOCKED")
    void theLockRingCloses() {
        int base = 14;
        assertEquals(base + LockIndicatorLayout.CLOSE_REACH_PIXELS,
                LockIndicatorLayout.closingRadius(base, LockState.ACQUIRING, 0.0, false));
        int previous = Integer.MAX_VALUE;
        for (double progress = 0.0; progress <= 1.0; progress += 0.125) {
            int radius = LockIndicatorLayout.closingRadius(base, LockState.ACQUIRING, progress, false);
            assertTrue(radius <= previous && radius >= base, progress + ": " + radius);
            previous = radius;
        }
        assertEquals(base, LockIndicatorLayout.closingRadius(base, LockState.ACQUIRING, 1.0, false));
        assertEquals(base, LockIndicatorLayout.closingRadius(base, LockState.LOCKED, 0.0, false));
        assertEquals(base, LockIndicatorLayout.closingRadius(base, LockState.ACQUIRING, 0.0, true),
                "reduced motion: the ring stays put and only fills");
        assertEquals(base + LockIndicatorLayout.CLOSE_REACH_PIXELS,
                LockIndicatorLayout.closingRadius(base, LockState.ACQUIRING, Double.NaN, false));
    }

    @Test
    @DisplayName("the ring snaps with a flash only at LOCKED, and never for a viewer who reduced motion or flashing")
    void theSnapFlash() {
        assertEquals(1.0, LockIndicatorLayout.snapFlash(LockState.LOCKED, 1.0, false, false));
        assertEquals(0.4, LockIndicatorLayout.snapFlash(LockState.LOCKED, 0.4, false, false), 1e-12);
        assertEquals(0.0, LockIndicatorLayout.snapFlash(LockState.ACQUIRING, 1.0, false, false));
        assertEquals(0.0, LockIndicatorLayout.snapFlash(LockState.LOCKED, 1.0, true, false));
        assertEquals(0.0, LockIndicatorLayout.snapFlash(LockState.LOCKED, 1.0, false, true));
        assertEquals(0.0, LockIndicatorLayout.snapFlash(LockState.LOCKED, Double.NaN, false, false));
    }

    @Test
    @DisplayName("the range ladder is logarithmic from 50 m to 10 km with five labelled graduations")
    void theRangeLadder() {
        assertEquals(0.0, RangeLadder.fraction(RangeLadder.NEAR_METRES));
        assertEquals(0.0, RangeLadder.fraction(Double.NaN));
        assertEquals(1.0, RangeLadder.fraction(RangeLadder.FAR_METRES));
        assertEquals(1.0, RangeLadder.fraction(1.0e9));
        assertEquals(0.5, RangeLadder.fraction(Math.sqrt(RangeLadder.NEAR_METRES * RangeLadder.FAR_METRES)), 1e-9);
        String[] labels = {"100", "300", "1k", "3k", "10k"};
        assertEquals(labels.length, RangeLadder.graduations());
        double previous = 0.0;
        for (int index = 0; index < labels.length; index++) {
            assertEquals(labels[index], RangeLadder.graduationLabel(index));
            assertEquals(labels[index], (index < 2 ? "%s" : "%sk").replace("%s",
                    String.valueOf(RangeLadder.graduationValue(index))), "the translated label says the same");
            assertEquals(index < 2 ? OverlayKeys.LADDER_METRES : OverlayKeys.LADDER_KILOMETRES,
                    RangeLadder.graduationKey(index));
            double fraction = RangeLadder.fraction(RangeLadder.graduationMetres(index));
            assertTrue(fraction > previous, labels[index]);
            previous = fraction;
        }
    }

    private static OverlayMark markAt(ViewPose pose, Vector3d target, boolean sized) {
        OverlayFixtures.Contact contact = OverlayFixtures.contact(7L).position(target.x, target.y, target.z)
                .velocity(0, 0, 0).relation(IffRelation.HOSTILE);
        if (sized) {
            contact.field(KnowledgeField.SIZE_BAND,
                    new DisclosedValue.Bucket(SIZE_BUCKET, DisclosureMatrix.BANDED_BUCKETS));
        }
        ScienceProjection report = OverlayFixtures.report().with(contact.build()).select(7L).build();
        return OverlayFixtures.markOf(TacticalOverlay.marksOf(pose, report, DEFAULTS, ROUND), 7L);
    }

    /** A view from the origin, turned by yaw (from north, toward east), pitch (up) and roll (clockwise). */
    private static ViewPose pose(double yawDegrees, double pitchDegrees, double rollDegrees, int zoom) {
        double yaw = Math.toRadians(yawDegrees);
        double pitch = Math.toRadians(pitchDegrees);
        Vector3d forward = new Vector3d(Math.sin(yaw) * Math.cos(pitch), Math.sin(pitch),
                -Math.cos(yaw) * Math.cos(pitch));
        Vector3d up = new Vector3d(-Math.sin(yaw) * Math.sin(pitch), Math.cos(pitch),
                Math.cos(yaw) * Math.sin(pitch));
        up.rotateAxis(-Math.toRadians(rollDegrees), forward.x, forward.y, forward.z);
        return ViewPose.looking(0, 0, 0, forward.x, forward.y, forward.z, up.x, up.y, up.z,
                ViewZoom.fovDegrees(OverlayFixtures.FOV, zoom), OverlayFixtures.WIDTH, OverlayFixtures.HEIGHT)
                .withObserverVelocity(0, 0, 0);
    }

    /** A point {@code metres} ahead of a view, offset right and up in its own axes. */
    private static Vector3d ahead(ViewPose pose, double metres, double right, double up) {
        Vector3d forward = new Vector3d(pose.forwardX(), pose.forwardY(), pose.forwardZ());
        Vector3d upAxis = new Vector3d(pose.upX(), pose.upY(), pose.upZ());
        Vector3d rightAxis = new Vector3d(forward).cross(upAxis);
        return new Vector3d(forward).mul(metres).add(rightAxis.mul(right)).add(upAxis.mul(up));
    }
}
