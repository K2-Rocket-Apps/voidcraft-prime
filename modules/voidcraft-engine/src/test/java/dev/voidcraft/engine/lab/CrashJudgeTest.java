package dev.voidcraft.engine.lab;

import static dev.voidcraft.engine.lab.HandMadeRun.A;
import static dev.voidcraft.engine.lab.HandMadeRun.B;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.CellDepth;
import dev.voidcraft.engine.contact.EnergyLine;
import dev.voidcraft.engine.contact.LossCause;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** The judge is fed runs that cannot be right, one wrong thing at a time, and has to refuse each for that thing. */
class CrashJudgeTest {

    @Test
    void breakingOnAThirdShipDoesNotStartThePlannedCrash() {
        CrashReport report = HandMadeRun.cutIn().judge.finish();
        assertEquals(4e6, report.damage());
        assertEquals(2, report.meetings().size());
        for (MeetingReport meeting : report.meetings()) {
            assertEquals(-1, meeting.touchedAt(), meeting.meeting().toString());
            assertEquals(0.0, meeting.damage());
        }
    }

    private static List<Fault.Kind> faults(HandMadeRun run) {
        return run.judge.finish().faults().stream().map(Fault::kind).toList();
    }

    @Test
    void debrisTravelsWithTheWreckEvenWhenThatMotionIsAbsentFromTheClosingEnergy() {
        // 125 t at 80 m/s into 125 t at rest. Two 100 t wrecks keep moving at 40 m/s.
        // 400 MJ in, 160 MJ retained, 200 MJ crushing and 40 MJ carried by 50 t of debris.
        CrashReport report = HandMadeRun.fair(0).judge.finish();
        assertEquals(List.of(), report.faults(), report::text);
        assertEquals(200e6, report.atStake(), 1);
        assertEquals(0.20, report.debrisShare(), 1e-9);
        assertTrue(report.text().contains("40.0 MJ charged to debris of 240.0 MJ removed (16.7%)"), report::text);
        assertTrue(report.text().contains("20.0% of pair reference"), report::text);
        assertTrue(report.with(new Fault(Fault.Kind.ORDER, 1, "test")).text()
                .contains("40.0 MJ charged to debris of 240.0 MJ removed (16.7%)"));
    }

    @Test
    void leavingTheSceneIsNotEnergySpentAndAnEmptyLedgerHasNoPercentage() {
        CrashReport report = HandMadeRun.fair(0).takeOut(B).step().judge.finish();
        assertEquals(240e6, report.removedJoules(), 1);
        assertEquals(40e6, report.debrisJoules(), 1);
        CrashReport empty = new HandMadeRun(80).judge.finish();
        assertEquals(0, empty.removedJoules());
        assertFalse(empty.text().contains("MJ removed ("), empty::text);
    }

    @Test
    void aCrashThatAddsUpIsAccepted() {
        CrashReport report = HandMadeRun.fair(0).judge.finish();
        assertEquals(List.of(), report.faults(), report::text);
        assertEquals(2, report.meeting().touchedAt());
        assertEquals(80, report.meeting().closingSpeed(), 1e-9);
        assertEquals(0, report.meeting().separationSpeed(), 1e-9);
        assertEquals(2, report.meeting().depth(), 1e-9);
        assertEquals(50, report.blocksLost());
        assertEquals(List.of(0, 50, 0), report.lostByStep());
        assertEquals(200e6, report.damage(), 1);
        assertEquals(200e6, report.meeting().damageClosing(), 1);
        assertTrue(report.energyError() < 1e-9 && report.momentumError() < 1e-9, report::text);
    }

    /** The half block between them at the start is no crash: a layer of each breaks, and they are two blocks deep. */
    @Test
    void depthIsCountedFromWhereTheyMeet() {
        HandMadeRun run = new HandMadeRun(80).breakLayer(A, 4).breakLayer(B, 0).spend(EnergyLine.CRUSHING, 200e6)
                .throwOff(50_000, 40).move(A, -3, 40).move(B, 0, 40).step();
        assertEquals(2, run.judge.finish().meeting().depth(), 0.01);
    }

    @Test
    void aBounceIsRefused() {
        assertEquals(List.of(), faults(HandMadeRun.fair(3.9)));
        assertEquals(List.of(Fault.Kind.BOUNCED), faults(HandMadeRun.fair(4.1)));
        assertEquals(List.of(Fault.Kind.BOUNCED), faults(HandMadeRun.fair(40)));
    }

    @Test
    void thePeakNamesTheFirstStepAtTheMaximumAndTheBodyThatPushedFromOutside() {
        CrashReport report = HandMadeRun.withOtherPush(4.1).judge.finish();
        assertEquals(List.of(Fault.Kind.BOUNCED), report.faults().stream().map(Fault::kind).toList());
        assertTrue(report.text().contains("peak step 2"), report::text);
        assertTrue(report.text().contains("the ground on a +2.50 m/s"), report::text);
        assertEquals(4.1, report.meeting().separationSpeed(), 1e-9);
    }

    @Test
    void aContactEntryWithNoImpulseCannotBeReportedAsAnOutwardPush() {
        var hit = HandMadeRun.fair(4.1, true).judge.finish();
        assertTrue(hit.text().contains("direct change +0.000 m/s"), hit::text);
        assertTrue(hit.text().contains("first over limit step 2"), hit::text);
        assertTrue(hit.has(Fault.Kind.BOUNCED));
        var quiet = HandMadeRun.fair(3.9, true).judge.finish();
        assertFalse(quiet.text().contains("first over limit"), quiet::text);
    }

    @Test
    void aFragmentNamesTheSpeedThatItsPercentageUses() {
        var pair = HandMadeRun.fair(3.9).judge.finish().meeting().meeting();
        var hit = new MeetingReport(pair, 2, 18.7, 23.6, 2.83, 3.07, 1, 100, 100, Optional.empty());
        assertTrue(hit.toString().contains("12.0% of 23.60 m/s"), hit::toString);
        assertTrue(hit.toString().contains("met at 18.7 m/s"), hit::toString);
    }

    @Test
    void aRotationOnlyCountsFromTheStepOnWhichTheyPart() {
        CrashReport report = HandMadeRun.turning(3, 75, 3).judge.finish();
        assertEquals(List.of(Fault.Kind.BOUNCED), report.faults().stream().map(Fault::kind).toList());
        assertTrue(report.text().contains("peak step 78"), report::text);
        assertTrue(report.text().contains("no direct push"), report::text);
    }

    /**
     * She breaks in two, and each part is that ship. What is left at the other one's side does not come apart, and the
     * part behind it flies back at a tenth of the speed they met at.
     */
    @Test
    void aPartOfASnappedShipThatFliesBackIsABounce() {
        assertEquals(List.of(), faults(HandMadeRun.snapped(2, 0, 0)));
        assertEquals(List.of(), faults(HandMadeRun.snapped(2, 0, 3.9)));
        for (double back : new double[] {4.1, 8}) {
            CrashReport report = HandMadeRun.snapped(2, 0, back).judge.finish();
            assertEquals(List.of(Fault.Kind.BOUNCED), report.faults().stream().map(Fault::kind).toList(),
                    report::text);
            assertEquals(back / report.meeting().closingSpeed(), report.meeting().separationShare(), 1e-9);
        }
    }

    /** That the two parts of one ship move apart is what snapping is. */
    @Test
    void theTwoPartsOfOneShipMayMoveApart() {
        CrashReport report = HandMadeRun.snapped(2, 40, 0).judge.finish();
        assertEquals(List.of(), report.faults(), report::text);
        assertEquals(0, report.meeting().separationSpeed(), 1e-9);
    }

    /** A fifth of the ship is a wreck and not the ship. */
    @Test
    void aPieceOfLessThanAQuarterIsNotTheShip() {
        assertEquals(List.of(), faults(HandMadeRun.snapped(1, 0, 8)));
    }

    /** Her back drives on for a step and the rest does not: together they are as deep as before. */
    @Test
    void aPartThatDrivesOnByItselfMakesTheCrashNoDeeper() {
        assertEquals(2, HandMadeRun.snapped(2, 0, 0).judge.finish().meeting().depth(), 1e-9);
        assertEquals(2, HandMadeRun.snapped(2, 0, -30).judge.finish().meeting().depth(), 1e-9);
        assertEquals(2, HandMadeRun.snapped(3, 0, -30).judge.finish().meeting().depth(), 1e-9);
    }

    /** How fast the middles of the two come apart while they turn as one, 75 steps at three radians a second. */
    private static final double TURNED = 12 * -Math.sin(3 * 75 / 60.0);

    /** They hang together and tumble. One of them goes back the way it came for a while, and nothing comes apart. */
    @Test
    void twoThatHangTogetherAndTurnAreNoBounce() {
        CrashReport report = HandMadeRun.turning(3, 75, 0).judge.finish();
        assertEquals(List.of(), report.faults(), report::text);
        assertEquals(0, report.meeting().separationSpeed(), 1e-9);
        assertEquals(TURNED, report.meeting().centresApart(), 1e-9, "6.9 m/s");
    }

    /** When nothing changes any more they coast, and the engine reports no push. They hang together as before. */
    @Test
    void twoThatCoastAsOneStillHangTogether() {
        assertEquals(List.of(), faults(HandMadeRun.turning(3, 10, 75, 0)));
        assertEquals(List.of(Fault.Kind.BOUNCED), faults(HandMadeRun.turning(3, 10, 75, 1)));
    }

    /** Turning as one would bring their middles nearer here, at 8.6 m/s. That they do not is no coming apart. */
    @Test
    void twoWhoseMiddlesStayWhereTheyAreHaveNotComeApart() {
        CrashReport report = HandMadeRun.turning(3, 16, 0).sideBySide().judge.finish();
        assertEquals(List.of(), report.faults(), report::text);
        assertEquals(0, report.meeting().separationSpeed(), 1e-9);
    }

    /**
     * Two that hang together and turn may still let go. So the lab looks on while they would fly apart too fast if
     * they did. At one radian a second that is 4 m/s, and they may.
     */
    @Test
    void theCrashIsNotOverWhileTheyTurnFastEnoughToFlyApart() {
        assertFalse(HandMadeRun.turning(3, 75, 0).judge.over());
        assertTrue(HandMadeRun.turning(3, 75, 1).judge.over());
        assertTrue(HandMadeRun.turning(1, 200, 0).judge.over());
    }

    /** The same two let go of each other. From then on that is the speed they fly apart with. */
    @Test
    void twoThatLetGoWhileTheyTurnAreABounceAtTheSpeedTheyHad() {
        CrashReport report = HandMadeRun.turning(3, 75, 1).judge.finish();
        assertEquals(List.of(Fault.Kind.BOUNCED), report.faults().stream().map(Fault::kind).toList(), report::text);
        assertEquals(TURNED, report.meeting().separationSpeed(), 1e-9);
        assertEquals(TURNED, report.meeting().centresApart(), 1e-9);
    }

    /** That they still touch is no excuse for two that come apart and do not turn. */
    @Test
    void twoThatTouchAndDoNotTurnAreJudgedAsBefore() {
        assertEquals(List.of(), faults(HandMadeRun.fair(3.9, true)));
        assertEquals(List.of(Fault.Kind.BOUNCED), faults(HandMadeRun.fair(4.1, true)));
        assertEquals(4.1, HandMadeRun.fair(4.1, true).judge.finish().meeting().separationSpeed(), 1e-9);
    }

    /** She hits the rock flat at 60 m/s and stops there. */
    private static HandMadeRun onRock() {
        return HandMadeRun.overRock(60).rock(-0.05, 0, 0);
    }

    /** Her middle rises at a tenth of the speed she hit with, and all the time she lies on one edge. */
    private static HandMadeRun rolled() {
        return onRock().rock(-0.01, 10, 6).rock(-0.01, 20, 6).rock(-0.01, 30, 6).rock(-0.01, 40, 6);
    }

    @Test
    void rollingOverAnEdgeOnTheGroundIsNoBounce() {
        HandMadeRun run = rolled().rock(-0.01, 60, -6).rock(-0.01, 90, 0);
        assertEquals(List.of(), faults(run));
        assertEquals(0, run.judge.finish().meeting().separationShare(), 1e-9);
        assertEquals(60, run.judge.finish().meeting().closingSpeed(), 1e-9);
    }

    @Test
    void leavingTheGroundIsABounce() {
        assertEquals(List.of(), faults(onRock().rock(0.05, 0, 2.9).rock(0.1, 0, 2.9)));
        HandMadeRun run = onRock().rock(0.05, 0, 3.6).rock(0.1, 0, 3.6);
        assertEquals(List.of(Fault.Kind.BOUNCED), faults(run));
        assertEquals(0.06, run.judge.finish().meeting().separationShare(), 1e-9);
    }

    @Test
    void leavingTheGroundTwoStepsAfterARollIsABounce() {
        HandMadeRun run = rolled().rock(0.05, 42, 2.9).rock(0.1, 42, 3.6);
        assertEquals(List.of(Fault.Kind.BOUNCED), faults(run));
        assertEquals(0.06, run.judge.finish().meeting().separationShare(), 1e-9);
    }

    /** What counts is how fast she came down the last time, not how fast she fell at first. */
    @Test
    void aSecondFallIsMeasuredByItsOwnSpeed() {
        HandMadeRun hop = onRock().rock(0.05, 0, 2).rock(0.05, 0, -2).rock(-0.01, 0, 0);
        assertEquals(List.of(), faults(hop.rock(0.05, 0, 0.08)));
        assertEquals(List.of(Fault.Kind.BOUNCED), faults(hop.rock(0.1, 0, 0.12)));
        assertEquals(0.06, hop.judge.finish().meeting().separationShare(), 1e-9);
    }

    @Test
    void aBriefSecondImpactBetweenSamplesUsesItsOwnClosingSpeed() {
        var hop = onRock().rock(0.05, 0, 2).rock(0.01, 0, -2).hitRock(0.001, 0.12);
        assertEquals(List.of(Fault.Kind.BOUNCED), faults(hop));
        assertEquals(0.06, hop.judge.finish().meeting().separationShare(), 1e-9);
        var quiet = onRock().rock(0.05, 0, 2).rock(0.01, 0, -2).hitRock(0.001, 0.08);
        assertEquals(List.of(), faults(quiet));
    }

    @Test
    void aSmallerSecondHopCanBeTheWorstShareOfItsOwnLandingSpeed() {
        CrashReport report = onRock().rock(0.05, 0, 2).rock(0.05, 0, -2).rock(-0.01, 0, 0)
                .rock(0.05, 0, 0.12).judge.finish();
        assertEquals(0.06, report.meeting().separationShare(), 1e-9);
        assertEquals(5, report.meeting().peak().orElseThrow().step());
    }

    /** A dent is told in whole quarters, so of the last quarter nobody knows how much is still there. */
    @Test
    void aDentedShipHasLeftWhenTheLastQuarterIsClearOfTheGround() {
        for (double lowest : new double[] {-0.3, -0.2}) {
            HandMadeRun run = onRock();
            for (int x = 0; x < 5; x++) {
                for (int z = 0; z < 5; z++) {
                    run.dent(new BlockCell(x, 0, z), CellDepth.of(BlockFacing.DOWN, 2));
                }
            }
            run.rock(-0.4, 0, 0).rock(lowest, 0, 3.6);
            assertEquals(lowest > -0.25, run.judge.finish().has(Fault.Kind.BOUNCED), () -> run.judge.finish().text());
        }
    }

    @Test
    void goingThroughStepByStepIsRefused() {
        HandMadeRun run = new HandMadeRun(60);
        for (double z = -4.5; z < 6 && !run.judge.hopeless(); z++) {
            run.move(A, z, 60).step();
        }
        assertTrue(run.judge.finish().has(Fault.Kind.WENT_THROUGH), () -> run.judge.finish().text());
    }

    @Test
    void jumpingThroughInOneStepIsRefused() {
        HandMadeRun run = new HandMadeRun(660).move(A, 5.5, 660).step();
        assertEquals(List.of(Fault.Kind.WENT_THROUGH), faults(run));
    }

    /**
     * A wreck keeps the zero point of the ship it came from, which can be far away. This one spins fast beside a wall
     * and never comes closer than a tenth of a block. Its middle stays where it is, and its zero point flies in a wide
     * circle.
     */
    @Test
    void aWreckThatSpinsBesideAWallIsNotInIt() {
        LabHull.Builder far = LabHull.builder("wreck");
        for (int cell = 0; cell < 27; cell++) {
            far.put(60 + cell % 3, cell / 3 % 3, cell / 9, HandMadeRun.PLATE);
        }
        LabHull wall = LabHull.box("wall", HandMadeRun.PLATE, 1, 5, 9);
        CrashRun run = CrashLab.run(Scene.inSpace("a wreck beside a wall", HandMadeRun.TABLE, List.of(
                new LabBody("wreck", BodyKind.WRECK, far.build(), new BodyMotion(new WorldPoint(-61.5, -1.5, -1.5),
                        Rotation.IDENTITY, WorldVector.ZERO, new WorldVector(0, 20, 0)), List.of()),
                new LabBody("wall", BodyKind.FIXED, wall, BodyMotion.still(new WorldPoint(1.5 * Math.sqrt(2) + 0.1,
                        -2.5, -4.5), Rotation.IDENTITY), List.of())), List.of(), 60), CrashLab.Script.NONE, false);
        assertEquals(60, run.report().steps(), run.report()::text);
        assertEquals(List.of(), run.report().faults(), run.report()::text);
    }

    @Test
    void overlapThatIsLeftIsRefusedAndWhatIsVisiblyCrushedIsNot() {
        assertEquals(List.of(), faults(new HandMadeRun(6).move(A, -4.76, 6).step()));
        assertEquals(List.of(Fault.Kind.OVERLAP), faults(new HandMadeRun(6).move(A, -4.6, 6).step()));
        // Two quarters of a block are pushed in on the side that was hit. That takes 100 MJ, so the speed has to go.
        double before = Math.sqrt(2 * 50e6 * 2 / 62_500.0);
        HandMadeRun crushed = new HandMadeRun(before).pushIn(A, 4, CellDepth.of(BlockFacing.SOUTH, 2))
                .spend(EnergyLine.CRUSHING, 50e6).move(A, -4.4, before / 2).move(B, 0, before / 2);
        crushed.step();
        assertTrue(!crushed.judge.finish().has(Fault.Kind.OVERLAP), () -> crushed.judge.finish().text());
        HandMadeRun wrongSide = new HandMadeRun(6).pushIn(A, 4, CellDepth.of(BlockFacing.UP, 2)).move(A, -4.4, 6)
                .step();
        assertTrue(wrongSide.judge.finish().has(Fault.Kind.OVERLAP), () -> wrongSide.judge.finish().text());
    }

    @Test
    void markedOverlapIsCountedAndNotRefused() {
        HandMadeRun run = new HandMadeRun(6).mark(B, 0, Optional.of(A)).move(A, -4.4, 6).step();
        assertEquals(List.of(), faults(run));
        assertEquals(25, run.judge.finish().marked());
    }

    @Test
    void aGroundMarkCannotHideAnOverlapWithAnotherShip() {
        HandMadeRun run = new HandMadeRun(6).mark(B, 0, Optional.empty()).move(A, -4.4, 6).step();
        assertTrue(run.judge.finish().has(Fault.Kind.OVERLAP));
    }

    @Test
    void liftingTheExemptionRechecksEvenAStationaryPair() {
        HandMadeRun run = new HandMadeRun(6).mark(B, 0, Optional.of(A)).move(A, -4.4, 6).step();
        run.unmark().step();
        assertTrue(run.judge.finish().has(Fault.Kind.OVERLAP));
    }

    @Test
    void aDifferentExemptionForTheSameBlockIsADifferentStory() {
        Story ground = new HandMadeRun(6).mark(B, 0, Optional.empty()).step().judge.story();
        Story ship = new HandMadeRun(6).mark(B, 0, Optional.of(A)).step().judge.story();
        assertEquals(Optional.of(Fault.Kind.ORDER), ground.differsFrom(ship).map(Fault::kind));
    }

    @Test
    void payingForCrushingAloneDoesNotPayForAnIntactCut() {
        var run = new HandMadeRun(80).move(A, -5, 80).step().breakLayer(A, 4).breakLayer(B, 0)
                .spend(EnergyLine.CRUSHING, 200e6).throwOff(50_000, 40)
                .move(A, -3, 40).move(B, 0, 40).split(A, HandMadeRun.BACK, 0, 2).step();
        var report = run.judge.finish();
        assertTrue(report.has(Fault.Kind.UNPAID_DAMAGE), report::text);
        assertTrue(report.faults().stream().anyMatch(f -> f.text().contains("40.0 MJ of intact joints")), report::text);
    }

    @Test
    void theSameTearingWorkCannotPayForTwoCutPlanes() {
        // A middle layer has a face on each side. Charge neither crushing nor detached cells for these joints.
        var run = new HandMadeRun(80).move(A, -5, 80).step().breakLayer(A, 4).breakLayer(B, 0)
                .spend(EnergyLine.CRUSHING, 160e6).spend(EnergyLine.TEARING, 40e6).throwOff(50_000, 40)
                .move(A, -3, 40).move(B, 0, 40).split(A, HandMadeRun.BACK, 1, 2).step();
        var report = run.judge.finish();
        assertTrue(report.faults().stream().anyMatch(f -> f.text().contains("80.0 MJ of intact joints")), report::text);
    }

    @Test
    void anIslandAlreadyCutLooseHasNoIntactJointsLeftToPayFor() {
        var run = new HandMadeRun(80).move(A, -5, 80).step().breakLayer(A, 2).breakLayer(B, 0)
                .spend(EnergyLine.CRUSHING, 200e6).throwOff(50_000, 40)
                .move(A, -5, 40).move(B, 0, 40).split(A, HandMadeRun.BACK, 0, 2).step();
        var report = run.judge.finish();
        assertFalse(report.has(Fault.Kind.UNPAID_DAMAGE), report::text);
    }

    @Test
    void workOnACutCannotAlsoPayForCrushedCells() {
        // The 25 cut plating joints need 40 MJ. The ledger balances, but only
        // 160 of the 200 MJ of cell damage has a payment of its own.
        HandMadeRun run = new HandMadeRun(80).move(A, -5, 80).step().breakLayer(A, 4).breakLayer(B, 0)
                .spend(EnergyLine.CRUSHING, 160e6).spend(EnergyLine.TEARING, 40e6).throwOff(50_000, 40)
                .move(A, -3, 40).move(B, 0, 40).split(A, HandMadeRun.BACK, 0, 2).step();
        CrashReport report = run.judge.finish();
        assertTrue(report.has(Fault.Kind.UNPAID_DAMAGE), report::text);
        assertEquals(0.2, report.unpaidShare(), 1e-9);
    }

    @Test
    void overlapTurnedIntoDamageThatSlowsNobodyIsRefused() {
        HandMadeRun run = new HandMadeRun(80).move(A, -5, 80).step().breakLayer(A, 4).breakLayer(B, 0);
        // The broken blocks leave with the speed they had, and nobody is slower.
        run.throwOff(25_000, 80).move(A, -3, 80).step();
        assertEquals(List.of(Fault.Kind.UNPAID_DAMAGE), faults(run));
        assertEquals(1, run.judge.finish().unpaidShare(), 1e-9);
    }

    @Test
    void damageAfterTheShipsHaveStoppedIsRefused() {
        double speed = 80;
        HandMadeRun run = new HandMadeRun(speed).move(A, -5, speed).step()
                .move(A, -5 + 40 / 60.0, 40).move(B, 40 / 60.0, 40).spend(EnergyLine.CRUSHING, 200e6).step()
                .breakLayer(A, 4).breakLayer(B, 0).throwOff(50_000, 40).move(A, -5 + 80 / 60.0, 40)
                .move(B, 80 / 60.0, 40).step();
        assertEquals(List.of(Fault.Kind.BROKE_TOO_LATE), faults(run));
    }

    @Test
    void energyAndMomentumFromNowhereAreRefused() {
        assertEquals(List.of(Fault.Kind.ENERGY, Fault.Kind.MOMENTUM),
                faults(new HandMadeRun(80).move(A, -5.4, 80).step().move(A, -5.3, 82).step()));
        // As much momentum as before, and a tenth of the energy gone without a word.
        double left = Math.sqrt(0.8);
        assertEquals(List.of(Fault.Kind.ENERGY), faults(new HandMadeRun(80).move(A, -5, 80).step()
                .move(A, -5, 40 + 40 * left).move(B, 0, 40 - 40 * left).step()));
    }

    @Test
    void whatPushedABodyInHerLastStepIsCountedOnce() {
        double gained = 0.5 * 125_000 * (81 * 81 - 80 * 80);
        HandMadeRun run = new HandMadeRun(80).move(A, -5.4, 81).pushed(A, 125_000, gained).step();
        assertEquals(List.of(), faults(run));
        // Two more steps of the region, and she waits for her share of the server's time in both.
        run.hold(A).step().step();
        assertEquals(List.of(), faults(run));
    }

    @Test
    void aBodyTheCallerTakesOutIsNoLoss() {
        HandMadeRun run = HandMadeRun.fair(0).takeOut(B).step();
        assertEquals(List.of(), faults(run));
        assertTrue(run.judge.over(), "there is nothing more to see");
        assertEquals(80, run.judge.finish().meeting().closingSpeed(), 1e-9);
    }

    /** At 200 m/s 18 blocks of stone are gone within one step, and the step shows no such ship at its end. */
    @Test
    void aShipThatIsGoneInHerFirstStepHasMetTheGroundAndFellUntilThen() {
        LabHull stone = LabHull.box("stone", LabTables.block("minecraft:stone"), 3, 2, 3);
        CrashReport report = CrashLab.run(Landing.one("stone into rock", LabFeet.none(stone), Rotation.IDENTITY, 200,
                LabGround.rock(HandMadeRun.TABLE), HandMadeRun.TABLE, 100)).report();
        assertEquals(List.of(18), report.lostByStep(), report::text);
        assertEquals(List.of(), report.faults(), report::text);
        assertEquals(1, report.meeting().touchedAt());
        assertEquals(200, report.meeting().closingSpeed(), 1e-9);
        assertEquals(report.damage(), report.meeting().damageClosing(), 1);
        assertTrue(report.energyError() < 1e-9 && report.momentumError() < 1e-9, report::text);
    }

    @Test
    void aNumberThatIsNoneIsRefused() {
        HandMadeRun run = new HandMadeRun(80).spend(EnergyLine.HEAT, Double.NaN).move(A, -5, 80).step();
        assertEquals(List.of(Fault.Kind.NOT_A_NUMBER), faults(run));
        assertTrue(run.judge.hopeless());
        assertEquals(List.of(Fault.Kind.NOT_A_NUMBER), faults(new HandMadeRun(80)
                .spend(EnergyLine.CRUSHING, Double.POSITIVE_INFINITY).step()));
    }

    @Test
    void cellsThatDoNotFitTheListOfChangesAreRefused() {
        Change ghost = new Change.CellLost(1, A, new BlockCell(9, 9, 9), HandMadeRun.PLATE, LossCause.CRUSHED,
                Optional.empty(), Optional.empty());
        assertEquals(List.of(Fault.Kind.CELLS_AND_WEIGHT), faults(new HandMadeRun(6).change(ghost).move(A, -5.4, 6)
                .step()));
        // The engine says one block is gone, and its own body still has it.
        Change untrue = new Change.CellLost(1, A, new BlockCell(0, 0, 0), HandMadeRun.PLATE, LossCause.TAKEN,
                Optional.empty(), Optional.empty());
        assertTrue(new HandMadeRun(6).change(untrue).move(A, -5.4, 6).step().judge.finish()
                .has(Fault.Kind.CELLS_AND_WEIGHT));
    }

    @Test
    void takingOrTearingOneCellCannotUndoThreeMegajoulesOfEarlierWork() {
        var cell = new BlockCell(1, 4, 4);
        for (var cause : List.of(LossCause.TORN, LossCause.TAKEN)) {
            var run = new HandMadeRun(6).dent(cell, CellDepth.of(BlockFacing.UP, 3)).step();
            assertEquals(3e6, run.judge.finish().damage(), 1);
            var report = run.loseCell(cell, cause).step().judge.finish();
            assertEquals(3e6, report.damage(), 1, cause.name());
            assertTrue(report.has(Fault.Kind.UNPAID_DAMAGE), report::text);
        }
    }

    @Test
    void earlierWearOnTheGroundAlsoSurvivesATear() {
        var cell = new BlockCell(0, -1, 0);
        var rock = LabGround.rock(HandMadeRun.TABLE);
        var row = HandMadeRun.TABLE.row(rock.material(0, -1, 0));
        var run = HandMadeRun.overRock(6).change(new Change.GroundDamaged(1, A, cell, 0.75,
                CellDepth.of(BlockFacing.UP, 3))).step();
        var report = run.change(new Change.GroundLost(2, A, cell, row.block(), LossCause.TORN, Optional.empty()))
                .step().judge.finish();
        assertEquals(Math.max(0.75 * row.crushWork(), row.tearWork()), report.damage(), 1);
    }

    @Test
    void wearStillNeedsPayingForWhenTheDentedRowFliesOff() {
        HandMadeRun run = new HandMadeRun(6).dent(new BlockCell(1, 4, 4), CellDepth.of(BlockFacing.UP, 2)).step();
        assertEquals(2e6, run.judge.finish().damage(), 1);
        CrashReport report = run.chipOff(A, 4, 4, 6).step().judge.finish();
        assertEquals(5, report.blocksLost());
        assertEquals(2e6, report.damage(), 1);
        assertTrue(report.has(Fault.Kind.UNPAID_DAMAGE), report::text);
    }

    @Test
    void takingOutTheShipDoesNotEraseHerEarlierDents() {
        HandMadeRun run = new HandMadeRun(6).dent(new BlockCell(1, 4, 4), CellDepth.of(BlockFacing.UP, 2)).step();
        CrashReport report = run.takeOut(A).step().judge.finish();
        assertEquals(0, report.blocksLost());
        assertEquals(2e6, report.damage(), 1);
        assertTrue(report.has(Fault.Kind.UNPAID_DAMAGE), report::text);
    }

    @Test
    void aLoosePieceThatFliesOffIsLostAndIsNoDamage() {
        CrashReport report = HandMadeRun.fair(0).chipOff(B, 4, 4, 40).move(B, 80 / 60.0, 40).step().judge.finish();
        assertEquals(List.of(), report.faults(), report::text);
        assertEquals(55, report.blocksLost());
        assertEquals(200e6, report.damage(), 1);
        // The same blocks cannot come off twice.
        HandMadeRun twice = HandMadeRun.fair(0).chipOff(B, 4, 4, 40).chipOff(B, 4, 4, 40);
        assertTrue(twice.move(B, 80 / 60.0, 40).step().judge.finish().has(Fault.Kind.CELLS_AND_WEIGHT));
    }

    @Test
    void aReverseOrderFailureCannotDisappearBehindEqualPoses() {
        Scene scene = Approach.noseToNose(LabHull.box("one", HandMadeRun.PLATE, 1, 1, 1),
                LabHull.box("two", HandMadeRun.PLATE, 1, 1, 1), 1, HandMadeRun.TABLE);
        CrashRun one = CrashLab.run(scene);
        CrashRun other = CrashLab.run(scene.swapped());
        assertTrue(one.report().faults().isEmpty());
        assertFalse(CrashLab.compare(one, other).report().has(Fault.Kind.ORDER));
        CrashRun refused = other.with(new Fault(Fault.Kind.OVERLAP, 1, "reverse overlap"));
        assertTrue(CrashLab.compare(one, refused).report().has(Fault.Kind.ORDER));
        CrashReport r = other.report();
        CrashReport marked = new CrashReport(r.title(), r.table(), r.steps(), r.meetings(), r.lost(), r.lostByStep(),
                r.groundLost(), r.worstOverlap(), 1, r.atStake(), r.damage(), r.unpaidShare(), r.debrisShare(),
                r.debrisJoules(), r.removedJoules(), r.energyError(), r.momentumError(), r.faults());
        CrashRun hidden = new CrashRun(other.scene(), marked, other.recording(), other.story(),
                other.ticks(), other.end());
        assertTrue(CrashLab.compare(one, hidden).report().has(Fault.Kind.ORDER));
    }

    @Test
    void anotherOrderThatGivesAnotherCrashIsRefused() {
        Story one = HandMadeRun.fair(0).judge.story();
        assertEquals(Optional.empty(), one.differsFrom(HandMadeRun.fair(0).judge.story()));
        Optional<Fault> fault = one.differsFrom(HandMadeRun.fair(1e-6).judge.story());
        assertEquals(Optional.of(Fault.Kind.ORDER), fault.map(Fault::kind));
        assertEquals(Optional.of(2L), fault.map(Fault::step));
    }
}
