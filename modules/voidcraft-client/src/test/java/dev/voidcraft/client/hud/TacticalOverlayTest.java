package dev.voidcraft.client.hud;

import static dev.voidcraft.client.hud.OverlayFixtures.contact;
import static dev.voidcraft.client.hud.OverlayFixtures.markOf;
import static dev.voidcraft.client.hud.OverlayFixtures.north;
import static dev.voidcraft.client.hud.OverlayFixtures.report;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.contract.sensor.ContactPayloadCodec;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.ScanTier;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalDouble;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #216: marker selection for every disclosure combination, bracket sizing, the lead pip, off-screen
 * chevrons, declutter and priority, staleness, and the accessibility variants.
 */
class TacticalOverlayTest {

    private static final AccessibilityConfig DEFAULTS = AccessibilityConfig.defaults();
    private static final AccessibilityConfig COLOUR_SAFE =
            new AccessibilityConfig(false, false, false, 1.0, true, true);
    private static final AccessibilityConfig STILL = new AccessibilityConfig(true, false, false, 1.0, false, true);
    private static final OptionalDouble NO_MOUNT = OptionalDouble.empty();
    private static final OptionalDouble RAILGUN = OptionalDouble.of(200.0);

    private static List<OverlayMark> marks(ScienceProjection report) {
        return TacticalOverlay.marksOf(north(), report, DEFAULTS, NO_MOUNT);
    }

    // ------------------------------------------------------------------------------- marker selection

    @Test
    @DisplayName("a disclosed position is a bracket, centred where the believed position projects")
    void aPositionIsABracket() {
        OverlayMark mark = marks(report().with(OverlayFixtures.hostileAt(1, 50, 20, -800)).build()).get(0);

        assertEquals(OverlayMark.Kind.BRACKET, mark.kind());
        ViewProjection.ViewPoint expected = new ViewProjection.ViewPoint();
        assertTrue(ViewProjection.toView(north(), 50, 20, -800, expected));
        assertEquals(expected.screenX(), mark.x(), 1e-9);
        assertEquals(expected.screenY(), mark.y(), 1e-9);
        assertTrue(mark.halfSize() >= TacticalOverlay.MINIMUM_HALF_SIZE);
    }

    @Test
    @DisplayName("the bracket follows the uncertainty band: a tight fix is a small crisp box, a wide one big and fuzzy")
    void bracketSizeFollowsTheBand() {
        ContactProjection tight = contact(1).bearing(0, 16).position(0, 0, -320).build();
        ContactProjection wide = contact(2).bearing(0, 16).position(0, 0, -320).build();
        List<OverlayMark> marks = marks(report().with(tight, wide).band(1, 0).band(2, 4).build());
        OverlayMark tightMark = markOf(marks, 1);
        OverlayMark wideMark = markOf(marks, 2);

        assertEquals(OverlayMark.Kind.BRACKET, tightMark.kind());
        assertEquals(OverlayMark.Kind.BRACKET, wideMark.kind());
        assertEquals(16.0, wideMark.halfSize() / tightMark.halfSize(), 1e-6,
                "the loosest band's box is sixteen times the tightest's at the same depth");
        assertFalse(tightMark.fuzzy());
        assertTrue(wideMark.fuzzy());
        double expectedTight = ViewProjection.pixelsAt(north(), TacticalOverlay.TIGHTEST_ERROR_METRES, 320);
        assertEquals(expectedTight, tightMark.halfSize(), 1e-6);
    }

    @Test
    @DisplayName("a bracket never shrinks below visible nor grows past 30 % of the view's height")
    void bracketSizeIsClamped() {
        List<OverlayMark> marks = marks(report()
                .with(contact(1).bearing(0, 16).position(0, 0, -30000).build(),
                        contact(2).bearing(0, 16).position(0, 0, -20).build())
                .band(1, 0).band(2, 4).build());
        assertEquals(TacticalOverlay.MINIMUM_HALF_SIZE, markOf(marks, 1).halfSize(), 1e-9);
        assertEquals(OverlayFixtures.HEIGHT * TacticalOverlay.MAXIMUM_HALF_SIZE_FRACTION, markOf(marks, 2).halfSize(),
                1e-9);
    }

    @Test
    @DisplayName("a bearing without a position is a strobe through the view, never a box")
    void aBearingOnlyContactIsAStrobe() {
        // Bucket 0 of 4 is 0°–90°: its 0° edge runs straight up the middle of a north-looking view.
        OverlayMark mark = marks(report().with(OverlayFixtures.bearingOnly(1, 0)).build()).get(0);

        assertEquals(OverlayMark.Kind.STROBE, mark.kind());
        assertEquals(0.0, mark.halfSize());
        assertFalse(mark.pip());
        assertTrue(mark.fromEdgeVisible(), "the 0° edge crosses a north-looking view");
        assertEquals(OverlayFixtures.WIDTH / 2.0, mark.fromX1(), 1e-6);
        assertEquals(OverlayFixtures.WIDTH / 2.0, mark.fromX2(), 1e-6);
        assertEquals(0.0, Math.min(mark.fromY1(), mark.fromY2()), 1e-6, "it runs the whole height of the view");
        assertEquals(OverlayFixtures.HEIGHT, Math.max(mark.fromY1(), mark.fromY2()), 1e-6);
        assertFalse(mark.toEdgeVisible(), "the 90° edge is due east, outside a 70° view");
        assertEquals(OverlayMark.Range.BAND, mark.range());
        assertEquals(1, mark.rangeBucket());
    }

    @Test
    @DisplayName("a bearing sector wider than the view that the view looks into is still a strobe, labelled mid-view")
    void aWideSectorAroundTheViewIsAStrobe() {
        ViewPose northEast = ViewPose.looking(0, 0, 0, 1, 0, -1, 0, 1, 0, OverlayFixtures.FOV,
                OverlayFixtures.WIDTH, OverlayFixtures.HEIGHT);
        OverlayMark mark = TacticalOverlay.marksOf(northEast,
                report().with(contact(1).tier(ScanTier.BASIC).bearing(0, 4).build()).build(), DEFAULTS, NO_MOUNT)
                .get(0);
        assertEquals(OverlayMark.Kind.STROBE, mark.kind());
    }

    @Test
    @DisplayName("a sector wider than the view with no edge and no middle in it is a strobe labelled mid-view")
    void aSectorAroundTheWholeViewIsStillAStrobe() {
        // Heading 20°, a narrow 20° view: the sector 0°–90° contains the heading, yet both its edges and its
        // middle bearing (45°) fall outside the view. The contact could be anywhere in front.
        double heading = Math.toRadians(20.0);
        ViewPose narrow = ViewPose.looking(0, 0, 0, Math.sin(heading), 0, -Math.cos(heading), 0, 1, 0, 20.0,
                OverlayFixtures.WIDTH, OverlayFixtures.HEIGHT);
        OverlayMark mark = TacticalOverlay.marksOf(narrow,
                report().with(contact(1).tier(ScanTier.BASIC).bearing(0, 4).build()).build(), DEFAULTS, NO_MOUNT)
                .get(0);
        assertEquals(OverlayMark.Kind.STROBE, mark.kind());
        assertFalse(mark.fromEdgeVisible());
        assertFalse(mark.toEdgeVisible());
        assertEquals(OverlayFixtures.WIDTH / 2.0, mark.x(), 1e-9, "labelled at the middle, not at a guessed point");
        assertEquals(OverlayFixtures.HEIGHT / 2.0, mark.y(), 1e-9);
        // Turned away from the sector, the same contact is a hollow chevron.
        ViewPose south = ViewPose.looking(0, 0, 0, 0, 0, 1, 0, 1, 0, 20.0, OverlayFixtures.WIDTH,
                OverlayFixtures.HEIGHT);
        OverlayMark behind = TacticalOverlay.marksOf(south,
                report().with(contact(1).tier(ScanTier.BASIC).bearing(0, 4).build()).build(), DEFAULTS, NO_MOUNT)
                .get(0);
        assertEquals(OverlayMark.Kind.CHEVRON, behind.kind());
    }

    @Test
    @DisplayName("clipping keeps exactly the part of a segment inside the view")
    void clippingIsExact() {
        double[] out = new double[4];
        assertTrue(TacticalOverlay.clip(-100, -50, 740, 410, 640, 360, out), "a diagonal across the whole view");
        assertEquals(0.0, Math.min(out[0], out[2]), 1e-9);
        assertEquals(640.0, Math.max(out[0], out[2]), 1e-9);
        assertEquals((410.0 + 50.0) / 840.0, (out[3] - out[1]) / (out[2] - out[0]), 1e-9, "the slope is kept");
        assertFalse(TacticalOverlay.clip(-100, -10, 700, -1, 640, 360, out), "entirely above the view");
        assertFalse(TacticalOverlay.clip(700, 0, 700, 360, 640, 360, out), "entirely right of the view");
        assertTrue(TacticalOverlay.clip(640, -20, 640, 400, 640, 360, out), "along the right edge itself");
        assertEquals(0.0, out[1], 1e-9);
        assertEquals(360.0, out[3], 1e-9);
        assertTrue(TacticalOverlay.clip(10, 10, 20, 20, 640, 360, out), "entirely inside is untouched");
        assertEquals(10.0, out[0], 1e-9);
        assertEquals(20.0, out[3], 1e-9);
    }

    @Test
    @DisplayName("a presence with no bearing and no position draws nothing, and is only listed")
    void aBarePresenceIsNotDrawn() {
        ScienceProjection report = report().with(contact(1).tier(ScanTier.NONE).state(ContactState.DEGRADED).build())
                .build();
        assertTrue(marks(report).isEmpty());
        assertEquals(1, OverlayListing.linesOf(OverlayContacts.of(report)).size());
        assertEquals(OverlayListing.Shape.UNPLACED,
                OverlayListing.linesOf(OverlayContacts.of(report)).get(0).shape());
    }

    @Test
    @DisplayName("a lost contact is not drawn, because the server no longer plots it")
    void aLostContactIsNotDrawn() {
        ContactProjection lost = contact(1).state(ContactState.LOST).bearing(0, 16).position(0, 0, -500).build();
        assertTrue(marks(report().with(lost).build()).isEmpty());
    }

    // ------------------------------------------------------------------------------------------- IFF

    @Test
    @DisplayName("an undisclosed relation is UNKNOWN, never neutral, and each disclosed relation has its own colour")
    void relationColoursOnlyWhenDisclosed() {
        List<OverlayMark> marks = marks(report()
                .with(contact(1).bearing(0, 16).position(-40, 0, -500).build(),
                        contact(2).bearing(0, 16).position(-20, 0, -500).relation(IffRelation.HOSTILE).build(),
                        contact(3).bearing(0, 16).position(0, 0, -500).relation(IffRelation.SUSPECT).build(),
                        contact(4).bearing(0, 16).position(20, 0, -500).relation(IffRelation.NEUTRAL).build(),
                        contact(5).bearing(0, 16).position(40, 0, -500).relation(IffRelation.FRIENDLY).build())
                .build());
        OverlayMark unknown = markOf(marks, 1);
        assertFalse(unknown.identified());
        assertEquals(ConsoleState.UNKNOWN_AFFILIATION, unknown.colourState());
        assertEquals(ConsolePalette.stateArgb(ConsoleState.UNKNOWN_AFFILIATION, DEFAULTS), unknown.argb());
        assertEquals(ConsoleState.HOSTILE, markOf(marks, 2).colourState());
        assertEquals(ConsoleState.WARNING, markOf(marks, 3).colourState());
        assertEquals(ConsoleState.NEUTRAL, markOf(marks, 4).colourState());
        assertEquals(ConsoleState.FRIENDLY, markOf(marks, 5).colourState());
        assertNotEquals(markOf(marks, 4).argb(), markOf(marks, 5).argb(), "neutral never reads as friendly");
        assertNotEquals(markOf(marks, 4).argb(), unknown.argb(), "neutral never reads as unknown");
    }

    // -------------------------------------------------------------------------------------- lead pip

    @Test
    @DisplayName("the pip sits on the analytic intercept when velocity, round speed and own velocity are all known")
    void thePipIsTheAnalyticIntercept() {
        ContactProjection crossing = contact(1).bearing(0, 16).position(0, 0, -1000).velocity(100, 0, 0).build();
        OverlayMark mark = TacticalOverlay.marksOf(north(), report().with(crossing).build(), DEFAULTS, RAILGUN).get(0);

        assertTrue(mark.pip());
        double seconds = Math.sqrt(1e6 / 3e4);
        ViewProjection.ViewPoint aim = new ViewProjection.ViewPoint();
        assertTrue(ViewProjection.toView(north(), 100 * seconds, 0, -1000, aim));
        assertEquals(aim.screenX(), mark.pipX(), 1e-6);
        assertEquals(aim.screenY(), mark.pipY(), 1e-6);
        assertTrue(mark.pipX() > mark.x(), "a target crossing to the right is led to the right");
    }

    @Test
    @DisplayName("the pip leads the target relative to the shooter's own motion")
    void thePipIsRelativeToTheShooter() {
        ContactProjection pacing = contact(1).bearing(0, 16).position(0, 0, -1000).velocity(100, 0, 0).build();
        ViewPose pacingShooter = north().withObserverVelocity(100, 0, 0);
        OverlayMark mark = TacticalOverlay.marksOf(pacingShooter, report().with(pacing).build(), DEFAULTS, RAILGUN)
                .get(0);
        assertTrue(mark.pip());
        assertEquals(mark.x(), mark.pipX(), 1e-6, "a target pacing the shooter needs no lead");
        assertEquals(0.0, mark.closingMetresPerSecond(), 1e-9);
    }

    @Test
    @DisplayName("no velocity, no round speed or no own velocity means no pip, never a guess")
    void noPipWithoutEveryInput() {
        ContactProjection still = contact(1).bearing(0, 16).position(0, 0, -1000).build();
        ContactProjection moving = contact(2).bearing(0, 16).position(0, 0, -1000).velocity(50, 0, 0).build();
        assertFalse(TacticalOverlay.marksOf(north(), report().with(still).build(), DEFAULTS, RAILGUN).get(0).pip(),
                "no disclosed velocity");
        assertFalse(TacticalOverlay.marksOf(north(), report().with(moving).build(), DEFAULTS, NO_MOUNT).get(0).pip(),
                "no selected mount");
        ViewPose unknownOwnMotion = ViewPose.looking(0, 0, 0, 0, 0, -1, 0, 1, 0, OverlayFixtures.FOV,
                OverlayFixtures.WIDTH, OverlayFixtures.HEIGHT);
        OverlayMark blind = TacticalOverlay.marksOf(unknownOwnMotion, report().with(moving).build(), DEFAULTS, RAILGUN)
                .get(0);
        assertFalse(blind.pip(), "own velocity unknown");
        assertFalse(blind.closing(), "no closing rate without own velocity either");
    }

    @Test
    @DisplayName("for an energy weapon the pip is the believed position carried forward over its age (Issue #224)")
    void aHitscanPipIsTheExtrapolatedPosition() {
        OptionalDouble beam = OptionalDouble.of(LeadSolution.HITSCAN);
        ContactProjection fresh = contact(1).bearing(0, 16).position(0, 0, -1000).velocity(100, 0, 0).build();
        OverlayMark now = TacticalOverlay.marksOf(north(), report().with(fresh).build(), DEFAULTS, beam).get(0);
        assertTrue(now.pip());
        assertEquals(now.x(), now.pipX(), 1e-6, "a fresh contact under a hitscan weapon is aimed at where it is");
        assertEquals(now.y(), now.pipY(), 1e-6);

        ContactProjection aged = contact(1).bearing(0, 16).position(0, 0, -1000).velocity(100, 0, 0).age(40).build();
        OverlayMark later = TacticalOverlay.marksOf(north(), report().with(aged).build(), DEFAULTS, beam).get(0);
        ViewProjection.ViewPoint aim = new ViewProjection.ViewPoint();
        assertTrue(ViewProjection.toView(north(), 200, 0, -1000, aim), "two seconds at 100 m/s east");
        assertTrue(later.pip());
        assertEquals(aim.screenX(), later.pipX(), 1e-6);
        assertEquals(aim.screenY(), later.pipY(), 1e-6);
        // ADR-0065 D5: the bracket is carried forward with the pip, so it sits where the contact is
        // believed to be now rather than trailing it by the age of the fix.
        assertEquals(aim.screenX(), later.x(), 1e-6, "the bracket is carried forward over the fix's age too");
        assertEquals(aim.screenY(), later.y(), 1e-6);

        ViewPose unknownOwnMotion = ViewPose.looking(0, 0, 0, 0, 0, -1, 0, 1, 0, OverlayFixtures.FOV,
                OverlayFixtures.WIDTH, OverlayFixtures.HEIGHT);
        assertTrue(TacticalOverlay.marksOf(unknownOwnMotion, report().with(aged).build(), DEFAULTS, beam).get(0).pip(),
                "an immediate intercept does not depend on the shooter's own motion");
        ContactProjection still = contact(2).bearing(0, 16).position(0, 0, -1000).age(40).build();
        assertFalse(TacticalOverlay.marksOf(north(), report().with(still).build(), DEFAULTS, beam).get(0).pip(),
                "no disclosed velocity is still no pip, even for a hitscan weapon");
    }

    @Test
    @DisplayName("the time the client has held the report is carried forward too, up to a cap")
    void theHeldReportIsCarriedForward() {
        ContactProjection crossing =
                contact(1).bearing(0, 16).position(0, 0, -1000).velocity(100, 0, 0).age(20).build();
        OverlayContacts contacts = OverlayContacts.of(report().with(crossing).build());
        OverlayFrame frame = new OverlayFrame();
        ViewProjection.ViewPoint aim = new ViewProjection.ViewPoint();

        TacticalOverlay.compute(north(), contacts, DEFAULTS, LeadSolution.HITSCAN, 0L, 20, frame);
        assertTrue(ViewProjection.toView(north(), 200, 0, -1000, aim), "one second on the server, one on the client");
        assertEquals(aim.screenX(), frame.mark(0).pipX(), 1e-6);

        TacticalOverlay.compute(north(), contacts, DEFAULTS, LeadSolution.HITSCAN, 0L, 10_000, frame);
        double capped = 100 * (20 + TacticalOverlay.MAXIMUM_REPORT_HOLD_TICKS) / LeadSolution.TICKS_PER_SECOND;
        assertTrue(ViewProjection.toView(north(), capped, 0, -1000, aim));
        assertEquals(aim.screenX(), frame.mark(0).pipX(), 1e-6, "a stalled stream is not led into the dark");
    }

    @Test
    @DisplayName("a degraded or stale track is not led: the server has said its estimate is going bad")
    void aDashedTrackHasNoPip() {
        OptionalDouble beam = OptionalDouble.of(LeadSolution.HITSCAN);
        for (ContactState state : new ContactState[] {ContactState.DEGRADED, ContactState.STALE}) {
            ContactProjection fading = contact(1).state(state).bearing(0, 16).position(0, 0, -1000)
                    .velocity(100, 0, 0).age(60).build();
            OverlayMark mark = TacticalOverlay.marksOf(north(), report().with(fading).build(), DEFAULTS, beam).get(0);
            assertEquals(OverlayMark.Kind.BRACKET, mark.kind(), state + " is still bracketed");
            assertFalse(mark.pip(), state + " is not led");
        }
    }

    @Test
    @DisplayName("a finite round is solved from the carried-forward position, not the stale one")
    void aFiniteRoundLeadsFromWhereTheTargetIsNow() {
        // One second old, crossing east at 100 m/s: now at (100, 0, -1000). A 200 m/s round meets it at
        // |(100 + 100 t, 0, -1000)| = 200 t, that is 3e4 t^2 - 2e4 t - 1.01e6 = 0.
        ContactProjection aged = contact(1).bearing(0, 16).position(0, 0, -1000).velocity(100, 0, 0).age(20).build();
        OverlayMark mark = TacticalOverlay.marksOf(north(), report().with(aged).build(), DEFAULTS, RAILGUN).get(0);
        double seconds = (2e4 + Math.sqrt(4e8 + 4 * 3e4 * 1.01e6)) / 6e4;
        ViewProjection.ViewPoint aim = new ViewProjection.ViewPoint();
        assertTrue(ViewProjection.toView(north(), 100 + 100 * seconds, 0, -1000, aim));
        assertTrue(mark.pip());
        assertEquals(aim.screenX(), mark.pipX(), 1e-6);
        assertEquals(aim.screenY(), mark.pipY(), 1e-6);
    }

    @Test
    @DisplayName("the closing rate is relative: a still target closes at the observer's own speed towards it")
    void closingIsRelativeToTheObserver() {
        ViewPose advancing = north().withObserverVelocity(0, 0, -50);
        OverlayMark mark = TacticalOverlay.marksOf(advancing,
                report().with(contact(1).bearing(0, 16).position(0, 0, -1000).velocity(0, 0, 0).build()).build(),
                DEFAULTS, NO_MOUNT).get(0);
        assertTrue(mark.closing());
        assertEquals(50.0, mark.closingMetresPerSecond(), 1e-9);
    }

    @Test
    @DisplayName("the closing rate is positive when closing and negative when opening")
    void closingRateSign() {
        List<OverlayMark> marks = marks(report()
                .with(contact(1).bearing(0, 16).position(0, 0, -1000).velocity(0, 0, 120).build(),
                        contact(2).bearing(0, 16).position(10, 0, -1000).velocity(0, 0, -40).build())
                .build());
        assertEquals(120.0, markOf(marks, 1).closingMetresPerSecond(), 1e-6);
        assertEquals(-40.0, markOf(marks, 2).closingMetresPerSecond(), 0.1);
        assertEquals(OverlayMark.Range.METRES, markOf(marks, 1).range());
        assertEquals(1000.0, markOf(marks, 1).rangeMetres(), 1e-9);
    }

    // ------------------------------------------------------------------------------------- lock ring

    @Test
    @DisplayName("a contact this seat holds a lock on carries the lock's state and progress for the shared ring")
    void locksAreCarried() {
        List<OverlayMark> marks = marks(report()
                .with(OverlayFixtures.hostileAt(1, 0, 0, -500), OverlayFixtures.hostileAt(2, 30, 0, -500),
                        OverlayFixtures.hostileAt(3, 60, 0, -500))
                .lock(1, LockState.ACQUIRING, 400).lock(2, LockState.LOCKED, 1000).lock(3, LockState.BROKEN, 0)
                .build());
        assertEquals(LockState.ACQUIRING, markOf(marks, 1).lock().orElseThrow());
        assertEquals(400, markOf(marks, 1).lockProgressPermille());
        assertEquals(LockState.LOCKED, markOf(marks, 2).lock().orElseThrow());
        assertEquals(LockState.BROKEN, markOf(marks, 3).lock().orElseThrow());
    }

    // ---------------------------------------------------------------------------- off-screen chevrons

    @Test
    @DisplayName("off-screen chevrons point the right way for contacts behind, above, and beside the view")
    void chevronsPointTheWayToTurn() {
        List<OverlayMark> marks = marks(report()
                .with(contact(1).bearing(0, 16).position(0, 0, 900).build(),
                        contact(2).bearing(0, 16).position(0, 2000, -500).build(),
                        contact(3).bearing(0, 16).position(-2000, 0, -100).build(),
                        contact(4).bearing(0, 16).position(2000, 0, -100).build(),
                        contact(5).bearing(0, 16).position(300, 0, 900).build())
                .build());
        OverlayMark behind = markOf(marks, 1);
        assertEquals(OverlayMark.Kind.CHEVRON, behind.kind());
        assertTrue(behind.chevronBehind());
        assertTrue(behind.chevronPositional());
        assertEquals(Math.PI / 2, behind.chevronAngle(), 1e-9, "dead astern points down: turn around");

        OverlayMark above = markOf(marks, 2);
        assertEquals(OverlayMark.Kind.CHEVRON, above.kind());
        assertFalse(above.chevronBehind());
        assertEquals(-Math.PI / 2, above.chevronAngle(), 1e-9, "above points up");
        assertEquals(TacticalOverlay.EDGE_INSET, above.y(), 1e-9, "clamped to the top edge");

        OverlayMark left = markOf(marks, 3);
        assertEquals(Math.PI, Math.abs(left.chevronAngle()), 1e-9, "beside to the left points left");
        assertEquals(TacticalOverlay.EDGE_INSET, left.x(), 1e-9, "clamped to the left edge");

        OverlayMark right = markOf(marks, 4);
        assertEquals(0.0, right.chevronAngle(), 1e-9, "beside to the right points right");
        assertEquals(OverlayFixtures.WIDTH - TacticalOverlay.EDGE_INSET, right.x(), 1e-9);

        OverlayMark behindRight = markOf(marks, 5);
        assertTrue(behindRight.chevronBehind());
        assertTrue(Math.cos(behindRight.chevronAngle()) > 0.99, "behind and to the right: turn right");
    }

    @Test
    @DisplayName("a bearing-only contact outside the view gets a hollow chevron")
    void aBearingOnlyContactOffScreenGetsAHollowChevron() {
        // Bucket 2 of 4 is 180°–270°: south to west, all behind a north-looking view.
        OverlayMark mark = marks(report().with(OverlayFixtures.bearingOnly(1, 2)).build()).get(0);
        assertEquals(OverlayMark.Kind.CHEVRON, mark.kind());
        assertFalse(mark.chevronPositional());
        assertTrue(mark.chevronBehind());
        assertTrue(Math.cos(mark.chevronAngle()) < -0.99, "south-west of a north-looking view: turn left");
    }

    @Test
    @DisplayName("every chevron sits inside the view, whatever the direction")
    void chevronsStayInsideTheView() {
        List<ContactProjection> ring = new ArrayList<>();
        for (int degrees = 0; degrees < 360; degrees += 15) {
            double radians = Math.toRadians(degrees);
            ring.add(contact(degrees + 1).bearing(0, 16)
                    .position(Math.cos(radians) * 1000, Math.sin(radians) * 700, 900).build());
        }
        for (OverlayMark mark : marks(report().with(ring.toArray(ContactProjection[]::new)).build())) {
            assertEquals(OverlayMark.Kind.CHEVRON, mark.kind());
            assertTrue(mark.x() >= TacticalOverlay.EDGE_INSET - 1e-9
                    && mark.x() <= OverlayFixtures.WIDTH - TacticalOverlay.EDGE_INSET + 1e-9, mark.toString());
            assertTrue(mark.y() >= TacticalOverlay.EDGE_INSET - 1e-9
                    && mark.y() <= OverlayFixtures.HEIGHT - TacticalOverlay.EDGE_INSET + 1e-9, mark.toString());
        }
    }

    // ---------------------------------------------------------------------------- declutter, priority

    @Test
    @DisplayName("the draw cap holds at the contact ceiling, and the rest are counted, not dropped silently")
    void theDrawCapHoldsAtTheCeiling() {
        ContactProjection[] contacts = new ContactProjection[ContactPayloadCodec.MAXIMUM_CONTACTS];
        for (int index = 0; index < contacts.length; index++) {
            contacts[index] = contact(index + 1).bearing(0, 16).position(index % 40 * 5.0 - 100, 0, -800).build();
        }
        OverlayFrame frame = new OverlayFrame();
        TacticalOverlay.compute(north(), OverlayContacts.of(report().with(contacts).build()), DEFAULTS, Double.NaN, 0L,
                frame);
        assertEquals(OverlayFrame.DRAW_CAP, frame.size());
        assertEquals(ContactPayloadCodec.MAXIMUM_CONTACTS - OverlayFrame.DRAW_CAP, frame.hidden());
    }

    @Test
    @DisplayName("priority: the designated target, then locked, then hostile, then unknown, then the rest")
    void priorityOrder() {
        List<ContactProjection> contacts = new ArrayList<>();
        // Thirty friendlies first in the report, so report order alone would crowd everything else out.
        for (int index = 0; index < 30; index++) {
            contacts.add(contact(100 + index).bearing(0, 16).position(index, 0, -900).relation(IffRelation.FRIENDLY)
                    .build());
        }
        contacts.add(contact(5).bearing(0, 16).position(5, 0, -900).build());
        contacts.add(contact(4).bearing(0, 16).position(4, 0, -900).relation(IffRelation.HOSTILE).build());
        contacts.add(contact(3).bearing(0, 16).position(3, 0, -900).relation(IffRelation.FRIENDLY).build());
        contacts.add(contact(2).bearing(0, 16).position(2, 0, -900).relation(IffRelation.NEUTRAL).build());
        List<OverlayMark> marks = marks(report().with(contacts.toArray(ContactProjection[]::new))
                .lock(3, LockState.LOCKED, 1000).select(2).build());

        assertEquals(OverlayFrame.DRAW_CAP, marks.size());
        assertEquals(2, marks.get(0).token().value(), "the designated target comes first, whatever its relation");
        assertEquals(3, marks.get(1).token().value(), "then a locked contact");
        assertEquals(4, marks.get(2).token().value(), "then a hostile");
        assertEquals(5, marks.get(3).token().value(), "then an unknown");
        assertEquals(100, marks.get(4).token().value(), "then the rest, in the report's order");
        assertEquals(OverlayMark.Emphasis.SELECTED, marks.get(0).emphasis());
        for (OverlayMark mark : marks.subList(1, marks.size())) {
            assertEquals(OverlayMark.Emphasis.MUTED, mark.emphasis(), "everything else steps back");
        }
    }

    @Test
    @DisplayName("a designation the view cannot draw mutes nothing: a LOST target leaves the others as they were")
    void anUndrawableDesignationMutesNothing() {
        ContactProjection lost = contact(1).state(ContactState.LOST).bearing(0, 16).position(0, 0, -600).build();
        List<OverlayMark> marks = marks(report().with(lost, OverlayFixtures.hostileAt(2, 0, 0, -500)).select(1)
                .build());
        assertEquals(1, marks.size());
        assertEquals(OverlayMark.Emphasis.NORMAL, marks.get(0).emphasis());
        assertEquals(1.0, marks.get(0).opacity(), 1e-9);
    }

    @Test
    @DisplayName("with nothing designated, nothing is muted")
    void nothingDesignatedNothingMuted() {
        for (OverlayMark mark : marks(report().with(OverlayFixtures.hostileAt(1, 0, 0, -500)).build())) {
            assertEquals(OverlayMark.Emphasis.NORMAL, mark.emphasis());
            assertEquals(1.0, mark.opacity(), 1e-9);
        }
    }

    @Test
    @DisplayName("contacts that cannot be drawn do not use up the draw cap")
    void undrawableContactsDoNotUseTheCap() {
        List<ContactProjection> contacts = new ArrayList<>();
        for (int index = 0; index < 40; index++) {
            contacts.add(contact(index + 1).tier(ScanTier.NONE).state(ContactState.DEGRADED).build());
        }
        contacts.add(OverlayFixtures.hostileAt(99, 0, 0, -500));
        OverlayFrame frame = new OverlayFrame();
        TacticalOverlay.compute(north(), OverlayContacts.of(report().with(contacts.toArray(ContactProjection[]::new))
                .build()), DEFAULTS, Double.NaN, 0L, frame);
        assertEquals(1, frame.size());
        assertEquals(0, frame.hidden());
    }

    // ------------------------------------------------------------------------------------ staleness

    @Test
    @DisplayName("a stale or degraded track is dashed, and an older one is fainter")
    void staleFadesAndDashes() {
        List<OverlayMark> marks = marks(report()
                .with(contact(1).bearing(0, 16).position(-30, 0, -500).build(),
                        contact(2).state(ContactState.DEGRADED).age(100).bearing(0, 16).position(0, 0, -500).build(),
                        contact(3).state(ContactState.STALE).age(300).bearing(0, 16).position(30, 0, -500).build())
                .build());
        assertFalse(markOf(marks, 1).dashed());
        assertTrue(markOf(marks, 2).dashed());
        assertTrue(markOf(marks, 3).dashed());
        assertTrue(markOf(marks, 1).opacity() > markOf(marks, 2).opacity());
        assertTrue(markOf(marks, 2).opacity() > markOf(marks, 3).opacity());
    }

    // -------------------------------------------------------------------------------- accessibility

    @Test
    @DisplayName("the colour-safe palette reaches every mark's colour")
    void colourSafeReachesTheMarks() {
        ScienceProjection report = report().with(OverlayFixtures.hostileAt(1, 0, 0, -500),
                contact(2).bearing(0, 16).position(20, 0, -500).build()).build();
        List<OverlayMark> plain = TacticalOverlay.marksOf(north(), report, DEFAULTS, NO_MOUNT);
        List<OverlayMark> safe = TacticalOverlay.marksOf(north(), report, COLOUR_SAFE, NO_MOUNT);
        for (int index = 0; index < plain.size(); index++) {
            assertEquals(ConsolePalette.stateArgb(safe.get(index).colourState(), COLOUR_SAFE), safe.get(index).argb());
            assertNotEquals(plain.get(index).argb(), safe.get(index).argb());
        }
    }

    @Test
    @DisplayName("reduced motion holds the jamming noise still and steps the fade instead of animating it")
    void reducedMotionHoldsStill() {
        ScienceProjection report = report().jammed(InterferenceBand.SEVERE)
                .with(contact(1).state(ContactState.DEGRADED).age(40).bearing(0, 16).position(0, 0, -500).build(),
                        contact(2).state(ContactState.DEGRADED).age(250).bearing(0, 16).position(30, 0, -500).build())
                .build();
        OverlayContacts contacts = OverlayContacts.of(report);
        OverlayFrame early = new OverlayFrame();
        OverlayFrame late = new OverlayFrame();
        TacticalOverlay.compute(north(), contacts, STILL, Double.NaN, 3L, early);
        TacticalOverlay.compute(north(), contacts, STILL, Double.NaN, 900L, late);
        assertEquals(early.noiseSeed(), late.noiseSeed(), "the wash does not move for a viewer who reduced motion");
        AccessibilityConfig noFlash = new AccessibilityConfig(false, true, false, 1.0, false, true);
        TacticalOverlay.compute(north(), contacts, noFlash, Double.NaN, 3L, early);
        TacticalOverlay.compute(north(), contacts, noFlash, Double.NaN, 900L, late);
        assertEquals(early.noiseSeed(), late.noiseSeed(), "nor for one who reduced flashing");
        TacticalOverlay.compute(north(), contacts, DEFAULTS, Double.NaN, 3L, early);
        TacticalOverlay.compute(north(), contacts, DEFAULTS, Double.NaN, 900L, late);
        assertNotEquals(early.noiseSeed(), late.noiseSeed(), "and does move for everyone else");

        List<OverlayMark> still = TacticalOverlay.marksOf(north(), report, STILL, NO_MOUNT);
        assertEquals(markOf(still, 1).opacity(), markOf(still, 2).opacity(), 1e-12,
                "two degraded tracks of different ages hold the same step");
        List<OverlayMark> moving = TacticalOverlay.marksOf(north(), report, DEFAULTS, NO_MOUNT);
        assertNotEquals(markOf(moving, 1).opacity(), markOf(moving, 2).opacity());
    }

    @Test
    @DisplayName("the text alternative lists every contact with its bearing, range, relation, lock and state")
    void theTextAlternativeListsEveryContact() {
        ScienceProjection report = report()
                .with(OverlayFixtures.hostileAt(1, 0, 0, -500), OverlayFixtures.bearingOnly(2, 1),
                        contact(3).state(ContactState.LOST).bearing(3, 16).build(),
                        contact(4).tier(ScanTier.NONE).state(ContactState.DEGRADED).build())
                .lock(1, LockState.LOCKED, 1000).select(1).build();
        List<OverlayListing.Line> lines = OverlayListing.linesOf(OverlayContacts.of(report));
        assertEquals(4, lines.size(), "every contact is listed, drawn or not");
        OverlayListing.Line first = lines.get(0);
        assertEquals(1, first.token().value());
        assertTrue(first.selected());
        assertEquals(OverlayListing.Shape.POSITION, first.shape());
        assertEquals(IffRelation.HOSTILE, first.relation().orElseThrow());
        assertEquals(LockState.LOCKED, first.lock().orElseThrow());
        OverlayListing.Line strobe = lines.stream().filter(line -> line.token().value() == 2).findFirst().orElseThrow();
        assertEquals(OverlayListing.Shape.BEARING, strobe.shape());
        assertEquals(90, strobe.bearingFromDegrees());
        assertEquals(180, strobe.bearingToDegrees());
        assertEquals(OverlayKeys.RELATION_UNKNOWN, strobe.relationKey());
        OverlayListing.Line lost = lines.stream().filter(line -> line.token().value() == 3).findFirst().orElseThrow();
        assertEquals(OverlayListing.Shape.LOST, lost.shape());
        assertEquals(67, lost.bearingFromDegrees(), "67.5° is rounded outward, down");
        assertEquals(90, lost.bearingToDegrees(), "and 90° stays 90°");
    }

    // ------------------------------------------------------------------------------------------ cost

    @Test
    @DisplayName("a frame at the contact ceiling allocates nothing, whatever kinds of mark it draws")
    void aFrameAllocatesNothing() {
        com.sun.management.ThreadMXBean threads = threadBean();
        ContactProjection[] contacts = new ContactProjection[ContactPayloadCodec.MAXIMUM_CONTACTS];
        for (int index = 0; index < contacts.length; index++) {
            // All unknown, so priority leaves the report's order: brackets, chevrons and strobes interleave.
            contacts[index] = switch (index % 3) {
                case 0 -> contact(index + 1).bearing(0, 16).position(index * 3.0 - 300, index % 7, -800 + index)
                        .velocity(10, 0, 0).build();
                case 1 -> contact(index + 1).bearing(0, 16).position(index - 100.0, 40, 900).velocity(0, 0, 5)
                        .build();
                default -> OverlayFixtures.bearingOnly(index + 1, index % 4);
            };
        }
        OverlayContacts decoded = OverlayContacts.of(report().jammed(InterferenceBand.SEVERE).with(contacts).build());
        OverlayFrame frame = new OverlayFrame();
        ViewPose pose = north();
        for (int warm = 0; warm < 20_000; warm++) {
            TacticalOverlay.compute(pose, decoded, DEFAULTS, 200.0, warm, frame);
        }
        long thread = Thread.currentThread().getId();
        long before = threads.getThreadAllocatedBytes(thread);
        for (int frameIndex = 0; frameIndex < 2_000; frameIndex++) {
            TacticalOverlay.compute(pose, decoded, DEFAULTS, 200.0, frameIndex, frame);
        }
        long allocated = threads.getThreadAllocatedBytes(thread) - before;
        assertEquals(OverlayFrame.DRAW_CAP, frame.size());
        boolean[] kinds = new boolean[OverlayMark.Kind.values().length];
        for (int index = 0; index < frame.size(); index++) {
            kinds[frame.mark(index).kind().ordinal()] = true;
        }
        for (OverlayMark.Kind kind : OverlayMark.Kind.values()) {
            assertTrue(kinds[kind.ordinal()], "the measured frame draws a " + kind);
        }
        assertTrue(allocated < 16 * 1024, "2,000 frames at the ceiling allocated " + allocated + " bytes");
    }

    private static com.sun.management.ThreadMXBean threadBean() {
        java.lang.management.ThreadMXBean bean = ManagementFactory.getThreadMXBean();
        Assumptions.assumeTrue(bean instanceof com.sun.management.ThreadMXBean,
                "this JVM cannot measure per-thread allocation");
        com.sun.management.ThreadMXBean threads = (com.sun.management.ThreadMXBean) bean;
        Assumptions.assumeTrue(threads.isThreadAllocatedMemorySupported());
        threads.setThreadAllocatedMemoryEnabled(true);
        return threads;
    }
}
