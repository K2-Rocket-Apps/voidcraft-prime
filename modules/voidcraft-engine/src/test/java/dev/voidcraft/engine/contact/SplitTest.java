package dev.voidcraft.engine.contact;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.body.BodyView;
import dev.voidcraft.engine.body.CarriedLoad;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.lab.CrashRun;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.Scene;
import dev.voidcraft.engine.lab.Turn;
import dev.voidcraft.engine.rule.BreakRule;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** What happens when a body breaks in two: one of the pieces is still her, and nothing gets lost. */
class SplitTest {

    private static final BodyMotion TUMBLING = new BodyMotion(new WorldPoint(3, -4, 5), Turn.about(1, 2, -1, 37),
            new WorldVector(12, -3, 40), new WorldVector(0.7, -0.4, 1.1));

    private static LabHull bar(int length) {
        return Small.box(Small.PLATE, 1, 1, length);
    }

    private static BlockCell z(int z) {
        return new BlockCell(0, 0, z);
    }

    private static EngineRegion region(LabHull hull, BodyMotion motion) {
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, Small.ONE, BodyKind.HULL, hull, motion);
        return region;
    }

    private static List<Change.Split> splits(StepResult... results) {
        List<Change.Split> splits = new ArrayList<>();
        for (StepResult result : results) {
            for (Change change : result.changes()) {
                if (change instanceof Change.Split split) {
                    splits.add(split);
                }
            }
        }
        return splits;
    }

    private static List<Change.Debris> debris(StepResult result) {
        List<Change.Debris> list = new ArrayList<>();
        for (Change change : result.changes()) {
            if (change instanceof Change.Debris debris) {
                list.add(debris);
            }
        }
        return list;
    }

    private static WorldVector momentum(BodyView body) {
        return body.motion().velocity().scaled(body.mass().kilograms());
    }

    private static WorldPoint centre(BodyView body) {
        return body.motion().toRegion(body.mass().centre());
    }

    /** The turning of a body about the origin of the region. */
    private static WorldVector turning(BodyView body) {
        Rotation turn = body.motion().rotation();
        return turn.rotate(body.mass().inertia().times(turn.unrotate(body.motion().spin())))
                .plus(centre(body).minus(WorldPoint.ORIGIN).cross(momentum(body)));
    }

    @Test
    void aLateGlancingHitPreservesAngularMomentum() {
        EngineRegion region = Small.region(GroundSource.space());
        LabHull plate = Small.box(Small.PLATE, 1, 1, 1);
        // The free path reaches the face 80% of the way through the step. Both the
        // normal impulse and its grip act at the contact, not half a step earlier.
        Small.add(region, Small.ONE, BodyKind.HULL, plate,
                new BodyMotion(new WorldPoint(-0.005, 0, -1.008), Rotation.IDENTITY,
                        new WorldVector(0.6, 0, 0.6), WorldVector.ZERO));
        Small.add(region, Small.TWO, BodyKind.HULL, plate, BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY));
        WorldVector before = turning(region.view().body(Small.ONE)).plus(turning(region.view().body(Small.TWO)));
        region.step(Small.rules(Map.of(Small.ONE, BreakRule.HOLDS, Small.TWO, BreakRule.HOLDS)));
        assertTrue(region.view().body(Small.TWO).motion().velocity().z() > 0.1);
        WorldVector after = turning(region.view().body(Small.ONE)).plus(turning(region.view().body(Small.TWO)));
        assertEquals(0, before.minus(after).length(), 1e-6);
    }

    @Test
    void twoLateImpactsOnOnePlatePreserveAngularMomentum() {
        EngineRegion region = Small.region(GroundSource.space());
        LabHull plate = Small.box(Small.PLATE, 1, 1, 1);
        // Both faces meet 80% through the step, but the middle plate bears a push
        // from each side. One pair's impulse alone would more than stop its approach.
        Small.add(region, Small.ONE, BodyKind.HULL, plate,
                new BodyMotion(new WorldPoint(-0.005, 0, -1.008), Rotation.IDENTITY,
                        new WorldVector(0.6, 0, 0.66), WorldVector.ZERO));
        Small.add(region, Small.TWO, BodyKind.HULL, plate, Small.at(0, 0, 0, 0.06));
        Small.add(region, Small.THREE, BodyKind.HULL, plate, Small.at(0, 0, 1.0008, 0));
        WorldVector before = turning(region.view().body(Small.ONE)).plus(turning(region.view().body(Small.TWO)))
                .plus(turning(region.view().body(Small.THREE)));
        region.step(Small.rules(Map.of(Small.ONE, BreakRule.HOLDS, Small.TWO, BreakRule.HOLDS,
                Small.THREE, BreakRule.HOLDS)));
        assertTrue(region.view().body(Small.THREE).motion().velocity().z() > 0.1);
        WorldVector after = turning(region.view().body(Small.ONE)).plus(turning(region.view().body(Small.TWO)))
                .plus(turning(region.view().body(Small.THREE)));
        assertEquals(0, before.minus(after).length(), 1e-6);
    }

    private static double energy(BodyView body) {
        ModelVector spin = body.motion().rotation().unrotate(body.motion().spin());
        ModelVector turning = body.mass().inertia().times(spin);
        return 0.5 * body.mass().kilograms() * body.motion().velocity().dot(body.motion().velocity())
                + 0.5 * (spin.x() * turning.x() + spin.y() * turning.y() + spin.z() * turning.z());
    }

    private static void near(WorldVector expected, WorldVector found) {
        assertTrue(expected.minus(found).length() <= 1e-9 * Math.max(1.0, expected.length()),
                () -> expected + " and " + found);
    }

    @Test
    void aBarCutInTwoIsTwoBodies() {
        EngineRegion region = region(bar(31), TUMBLING);
        // The same bar with the same hole, that is not looked at for loose pieces because it always had the hole.
        LabHull.Builder holed = LabHull.builder("with a hole");
        for (int z = 0; z < 31; z++) {
            if (z != 10) {
                holed.put(0, 0, z, Small.PLATE);
            }
        }
        region.removeCell(Small.ONE, z(10));
        EngineRegion whole = region(holed.build(), region.view().body(Small.ONE).motion());
        BodyView one = whole.step(StepInput.NONE).view().body(Small.ONE);
        StepResult result = region.step(StepInput.NONE);

        List<Change.Split> splits = splits(result);
        assertEquals(1, splits.size());
        Change.Split split = splits.get(0);
        assertEquals(Small.ONE, split.parent());
        assertEquals(new BodyId(2), split.child());
        assertEquals(Optional.empty(), split.brokenBy());
        assertEquals(10, split.cells().count());
        assertTrue(split.cells().contains(z(0)) && split.cells().contains(z(9)));

        BodyView parent = result.view().body(Small.ONE);
        BodyView child = result.view().body(split.child());
        assertEquals(20, parent.cells());
        assertEquals(10, child.cells());
        assertEquals(BodyKind.WRECK, child.kind());
        assertEquals(one.mass().kilograms(), parent.mass().kilograms() + child.mass().kilograms());
        assertEquals(one.motion().spin(), parent.motion().spin());
        assertEquals(one.motion().spin(), child.motion().spin());
        // Same cell numbers and same pivot, so no block moved.
        assertEquals(one.motion().pivot(), child.motion().pivot());
        assertEquals(one.motion().rotation(), child.motion().rotation());
        assertEquals(child.motion().velocity(), split.velocity());
        assertEquals(child.motion().spin(), split.spin());
        near(momentum(one), momentum(parent).plus(momentum(child)));
        near(turning(one), turning(parent).plus(turning(child)));
        assertEquals(energy(one), energy(parent) + energy(child), 1e-9 * energy(one));
        assertEquals(parent.finishedSteps(), child.finishedSteps());
        assertEquals(List.of(), child.outside());
    }

    @Test
    void theTwoFlyApartAsTheyWereTurning() {
        EngineRegion region = region(bar(31), new BodyMotion(WorldPoint.ORIGIN, Rotation.IDENTITY,
                WorldVector.ZERO, new WorldVector(0, 2, 0)));
        region.removeCell(Small.ONE, z(10));
        assertEquals(1, splits(region.step(StepInput.NONE)).size());
        double before = centre(region.view().body(Small.ONE)).distanceTo(centre(region.view().body(Small.TWO)));
        Small.run(region, StepInput.NONE, 59);
        double after = centre(region.view().body(Small.ONE)).distanceTo(centre(region.view().body(Small.TWO)));
        assertTrue(after > before + 5, "they are " + after + " apart, and were " + before);
    }

    @Test
    void theBiggestPieceIsStillHer() {
        EngineRegion region = region(bar(60), TUMBLING);
        region.removeCell(Small.ONE, z(10));
        region.removeCell(Small.ONE, z(42));
        StepResult result = region.step(StepInput.NONE);
        List<Change.Split> splits = splits(result);
        assertEquals(2, splits.size());
        // 0 to 9, 11 to 41 and 43 to 59. The pieces come in the order of their first cells.
        assertEquals(31, result.view().body(Small.ONE).cells());
        assertEquals(List.of(10, 17), splits.stream().map(split -> split.cells().count()).toList());
        assertEquals(List.of(Small.TWO, Small.THREE), splits.stream().map(Change.Split::child).toList());
    }

    @Test
    void ofTwoPiecesOfTheSameSizeTheOneWithTheFirstCellIsHer() {
        EngineRegion region = region(bar(21), TUMBLING);
        region.removeCell(Small.ONE, z(10));
        List<Change.Split> splits = splits(region.step(StepInput.NONE));
        assertEquals(1, splits.size());
        assertTrue(splits.get(0).cells().contains(z(20)));
    }

    @Test
    void detachedCellsCostTheSameWorkWhetherTheyFallTogetherOrApart() {
        EngineRegion region = region(bar(31), TUMBLING);
        region.removeCell(Small.ONE, z(7));
        var tick = region.tick(StepInput.NONE);
        assertEquals(7, debris(tick.steps().get(0)).get(0).cells().count());
        assertEquals(1, tick.work().size());
        assertEquals(7, tick.work().get(0).solverWork());
    }

    @Test
    void theWorkOfSplittingCountsCellsInBothWrecksAndDebris() {
        EngineRegion region = new EngineRegion(RegionConfig.STANDARD.withWrecks(3, 32), Small.TABLE,
                GroundSource.space(), List.of());
        Small.add(region, Small.ONE, BodyKind.HULL, bar(31), TUMBLING);
        region.removeCell(Small.ONE, z(3));
        region.removeCell(Small.ONE, z(28));
        var tick = region.tick(StepInput.NONE);
        StepResult first = tick.steps().get(0);
        assertEquals(3, splits(first).get(0).cells().count());
        assertEquals(2, debris(first).get(0).cells().count());
        assertEquals(1, tick.work().size());
        assertEquals(5, tick.work().get(0).solverWork());
    }

    @Test
    void aSmallPieceIsDebrisAndSaysWhereItFlies() {
        EngineRegion region = region(bar(31), TUMBLING);
        region.removeCell(Small.ONE, z(7));
        BodyView before = region.view().body(Small.ONE);
        StepResult result = region.step(StepInput.NONE);
        assertEquals(List.of(), splits(result));
        assertEquals(1, result.view().bodies().size());
        assertEquals(1, debris(result).size());
        Change.Debris piece = debris(result).get(0);
        assertEquals(Small.ONE, piece.parent());
        assertEquals(7, piece.cells().count());
        BodyView after = result.view().body(Small.ONE);
        assertEquals(23, after.cells());
        // The two together still have the momentum of before.
        near(momentum(before), momentum(after).plus(piece.velocity().scaled(7_000)));
        assertEquals(after.motion().spin(), piece.spin());
        WorldVector arm = after.motion().toRegion(new ModelPoint(0.5, 0.5, 3.5)).minus(centre(after));
        near(after.motion().velocity().plus(after.motion().spin().cross(arm)), piece.velocity());
        assertEquals(1, result.groups().size());
        StepLedger ledger = result.groups().get(0).ledger();
        assertTrue(ledger.spent(EnergyLine.DEBRIS) > 0);
        assertEquals(0, ledger.energyResidual(), 1e-9 * ledger.motionBefore());
        assertTrue(ledger.momentumResidual().length() < 1e-9 * ledger.momentumBefore().length());
    }

    @Test
    void aNewSplitRestartsTheQuietPeriodEvenAfterTwoSecondsAlone() {
        EngineRegion region = region(bar(32), TUMBLING);
        region.removeCell(Small.ONE, z(31));
        for (int step = 0; step < 120; step++) {
            region.step(StepInput.NONE);
        }
        region.removeCell(Small.ONE, z(15));
        StepResult split = region.step(StepInput.NONE);
        assertEquals(1, splits(split).size());
        assertEquals(2, region.remember(Small.ONE).bodies().size());
    }

    @Test
    void theSmallestWreckIsANumberOfTheRegion() {
        EngineRegion region = new EngineRegion(RegionConfig.STANDARD.withWrecks(3, 32), Small.TABLE,
                GroundSource.space(), List.of());
        Small.add(region, Small.ONE, BodyKind.HULL, bar(31), TUMBLING);
        region.removeCell(Small.ONE, z(3));
        region.removeCell(Small.ONE, z(28));
        StepResult result = region.step(StepInput.NONE);
        assertEquals(List.of(3), splits(result).stream().map(split -> split.cells().count()).toList());
        assertEquals(List.of(2), debris(result).stream().map(piece -> piece.cells().count()).toList());
    }

    @Test
    void aPartThatWasLooseFromTheStartIsLeftAlone() {
        LabHull.Builder ship = LabHull.builder("with a loose part");
        for (int z = 0; z < 31; z++) {
            ship.put(0, 0, z, Small.PLATE);
        }
        for (int z = 0; z < 25; z++) {
            ship.put(2, 0, z, Small.PLATE);
        }
        EngineRegion region = region(ship.build(), TUMBLING);
        assertEquals(List.of(), splits(region.step(StepInput.NONE)));
        region.removeCell(Small.ONE, z(30));
        assertEquals(List.of(), splits(region.step(StepInput.NONE)));
        // The loose part itself is cut in two: the bigger half stays loose, and the other goes.
        region.removeCell(Small.ONE, new BlockCell(2, 0, 10));
        StepResult result = region.step(StepInput.NONE);
        assertEquals(List.of(10), splits(result).stream().map(split -> split.cells().count()).toList());
        assertEquals(30 + 14, result.view().body(Small.ONE).cells());
    }

    @Test
    void blocksThatTouchOnlyAlongAnEdgeDoNotHold() {
        LabHull.Builder ship = LabHull.builder("two bars");
        for (int z = 0; z < 20; z++) {
            ship.put(0, 0, z, Small.PLATE);
            ship.put(1, 1, z, Small.PLATE);
        }
        ship.put(1, 0, 19, Small.PLATE);
        EngineRegion region = region(ship.build(), TUMBLING);
        region.removeCell(Small.ONE, new BlockCell(1, 0, 19));
        assertEquals(1, splits(region.step(StepInput.NONE)).size());
    }

    @Test
    void wearAndLoadsGoWithTheirPiece() {
        EngineRegion region = region(bar(31), TUMBLING);
        CarriedLoad cargo = new CarriedLoad("cargo", 5_000, new ModelPoint(0.5, 1.5, 4.5),
                InertiaTensor.rowMajor(900, 0, 0, 0, 900, 0, 0, 0, 900));
        CarriedLoad water = new CarriedLoad("water", 3_000, new ModelPoint(0.5, 1.5, 20.5),
                InertiaTensor.rowMajor(500, 0, 0, 0, 500, 0, 0, 0, 500));
        region.loads(Small.ONE, List.of(cargo, water));
        region.wear(Small.ONE, z(4), 0.75);
        region.removeCell(Small.ONE, z(10));
        BodyView before = region.view().body(Small.ONE);
        StepResult result = region.step(StepInput.NONE);
        assertEquals(1, splits(result).size());
        BodyView child = result.view().body(Small.TWO);
        BodyView parent = result.view().body(Small.ONE);
        assertEquals(15_000, child.mass().kilograms(), 1e-9);
        assertEquals(23_000, parent.mass().kilograms(), 1e-9);
        near(momentum(before), momentum(parent).plus(momentum(child)));
        assertEquals(0.75, region.wear(Small.TWO, z(4)));
        assertEquals(0, region.wear(Small.TWO, z(5)));
    }

    @Test
    void theRoomsThatAreShutInGoWithThePiece() {
        LabHull.Builder ship = LabHull.builder("two rooms on a bar");
        for (int side = 0; side < 2; side++) {
            for (int x = 0; x < 5; x++) {
                for (int y = 0; y < 5; y++) {
                    for (int z = 0; z < 5 + 2 * side; z++) {
                        if (x % 4 == 0 || y % 4 == 0 || z % (4 + 2 * side) == 0) {
                            ship.put(x, y, z + 20 * side, Small.PLATE);
                        }
                    }
                }
            }
        }
        for (int z = 5; z < 20; z++) {
            ship.put(2, 2, z, Small.PLATE);
        }
        EngineRegion region = region(ship.build(), TUMBLING);
        region.removeCell(Small.ONE, new BlockCell(2, 2, 12));
        List<Change.Split> splits = splits(region.step(StepInput.NONE));
        assertEquals(1, splits.size());
        Change.Split split = splits.get(0);
        assertEquals(5 * 5 * 5 - 27 + 7, split.cells().count());
        assertEquals(27, split.rooms().count());
        assertTrue(split.rooms().contains(new BlockCell(1, 1, 1)) && split.rooms().contains(new BlockCell(3, 3, 3)));
    }

    /** A long bar lies across the way of a heavy bolt that goes right through its middle. */
    private static Scene bolt(BlockTypeId bolt, double speed) {
        return Small.into("a bolt through a bar", Small.box(bolt, 3, 3, 9), Small.at(19, -1, -9.4, speed),
                BodyKind.HULL, Small.box(Small.PLATE, 41, 1, 1), BodyMotion.still(WorldPoint.ORIGIN,
                        Rotation.IDENTITY));
    }

    @Test
    void whatAnotherBodyBreaksOffIsToldWithHerNumber() {
        CrashRun run = Small.clean(bolt(Small.ARMOR, 60));
        List<Change> changes = run.recording().steps().stream().flatMap(step -> step.changes().stream()).toList();
        List<Change.Split> splits = changes.stream().filter(Change.Split.class::isInstance)
                .map(Change.Split.class::cast).toList();
        assertEquals(1, splits.size(), changes::toString);
        assertEquals(Small.TWO, splits.get(0).parent());
        assertEquals(Optional.of(Small.ONE), splits.get(0).brokenBy());
        assertEquals(19, splits.get(0).cells().count());
    }

    @Test
    void onlySoManyPiecesOfOneCrashAreWrecks() {
        LabHull.Builder comb = LabHull.builder("a comb");
        for (int x = 0; x < 41; x++) {
            comb.put(x, 0, 0, Small.PLATE);
            for (int z = 1; x % 4 == 0 && z < 10 + x / 4; z++) {
                comb.put(x, 0, z, Small.PLATE);
            }
        }
        // The back of the comb goes, and its teeth of 9 to 19 blocks are left.
        EngineRegion region = new EngineRegion(RegionConfig.STANDARD.withWrecks(8, 4), Small.TABLE,
                GroundSource.space(), List.of());
        Small.add(region, Small.ONE, BodyKind.HULL, comb.build(), TUMBLING);
        for (int x = 0; x < 41; x++) {
            region.removeCell(Small.ONE, new BlockCell(x, 0, 0));
        }
        StepResult result = region.step(StepInput.NONE);
        assertEquals(19, result.view().body(Small.ONE).cells());
        assertEquals(List.of(15, 16, 17, 18), splits(result).stream().map(split -> split.cells().count()).toList());
        assertEquals(List.of(9, 10, 11, 12, 13, 14), debris(result).stream().map(piece -> piece.cells().count())
                .toList());
    }

    /** A body that is added later still gets a number of its own. */
    @Test
    void theNextNumberComesAfterThoseOfThePieces() {
        EngineRegion region = region(bar(31), TUMBLING);
        region.removeCell(Small.ONE, z(10));
        region.step(StepInput.NONE);
        assertEquals(Small.THREE, region.nextId());
        region.add(BodyStart.hull(Small.THREE, bar(3).with(Small.TABLE), Small.at(100, 0, 0, 0)));
        assertEquals(3, region.view().bodies().size());
    }
}
