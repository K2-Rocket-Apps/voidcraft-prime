package dev.voidcraft.engine.contact;

import static dev.voidcraft.engine.contact.Small.ARMOR;
import static dev.voidcraft.engine.contact.Small.ONE;
import static dev.voidcraft.engine.contact.Small.TWO;
import static dev.voidcraft.engine.contact.Small.add;
import static dev.voidcraft.engine.contact.Small.box;
import static dev.voidcraft.engine.contact.Small.region;
import static dev.voidcraft.engine.contact.Small.run;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.body.Activity;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMass;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.body.BodyView;
import dev.voidcraft.engine.body.CarriedLoad;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.force.DragTable;
import dev.voidcraft.engine.force.Gravity;
import dev.voidcraft.engine.force.OutsideForce;
import dev.voidcraft.engine.force.OutsideLoad;
import dev.voidcraft.engine.lab.LabGround;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.Turn;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Soil holds more the more of it is packed. Each square metre of it holds 300 kN, and once more for every block above
 * that the same crash packed into it, up to the 8 MN that rock holds. A block of ARMOR weighs 1 t, so what lies on
 * one square metre is ten kilonewtons for each block of height.
 */
class PackedSoilTest {

    private static final WorldVector DOWN = new WorldVector(0, -1, 0);

    private static BodyMotion at(double height, double speed) {
        return BodyMotion.still(new WorldPoint(0, height, 0), Rotation.IDENTITY).moving(DOWN.scaled(speed));
    }

    private record Motor(double torque) implements OutsideForce {
        @Override
        public String name() {
            return "motor";
        }

        @Override
        public OutsideLoad on(BodyMotion motion, BodyMass mass) {
            return new OutsideLoad(WorldVector.ZERO, new WorldVector(0, 0, torque), DragTable.NONE);
        }
    }

    @Test
    void aSteadyTorqueFromRestTurnsThroughHalfTheFinalSpeedTimesTime() {
        var region = region(LabGround.soil(Small.TABLE), new Motor(2000));
        add(region, ONE, BodyKind.HULL, box(Small.PLATE, 1, 1, 1), at(1, 0));
        var result = region.step(StepInput.NONE);
        var body = result.view().bodies().get(ONE);
        double angle = 2 * Math.asin(body.motion().rotation().z());
        double spin = 2000 / body.mass().inertia().izz() / 60;
        assertEquals(spin, body.motion().spin().z(), 1e-10);
        assertEquals(spin / 120, angle, 1e-10);
        assertTrue(result.groups().isEmpty());
        double work = body.outside().get(0).joules();
        assertEquals(2000 * angle, work, 1e-7);
        assertEquals(0, work - 0.5 * body.mass().inertia().izz() * spin * spin, 1e-7);
    }

    private record Brake(double drag) implements OutsideForce {
        @Override
        public String name() {
            return "brake";
        }

        @Override
        public OutsideLoad on(BodyMotion motion, BodyMass mass) {
            var damping = new DragTable(ModelVector.ZERO, new ModelVector(0, 0, drag), Double.POSITIVE_INFINITY);
            return new OutsideLoad(WorldVector.ZERO, WorldVector.ZERO, damping);
        }
    }

    @Test
    void angularDragCannotTurnAMotorBackwardsFromRest() {
        for (int torque : List.of(2000, -2000)) {
            for (int drag : List.of(5000, 10000, 30000)) {
                var region = region(LabGround.soil(Small.TABLE), new Motor(torque), new Brake(drag));
                add(region, ONE, BodyKind.HULL, box(Small.PLATE, 1, 1, 1), at(1, 0));
                var body = region.step(StepInput.NONE).view().body(ONE);
                double angle = 2 * Math.asin(body.motion().rotation().z());
                double inertia = body.mass().inertia().izz();
                double spin = torque / (60 * inertia + drag);
                assertEquals(spin, body.motion().spin().z(), 1e-10);
                assertEquals(spin / 120, angle, 1e-10);
                double total = 0;
                for (var load : body.outside()) {
                    double applied = load.force().equals("motor") ? torque : -drag * spin;
                    assertEquals(applied * angle, load.joules(), 1e-7);
                    total += load.joules();
                }
                assertEquals(0.5 * inertia * spin * spin, total, 1e-7);
            }
        }
    }

    @Test
    void aMotorWorksThroughTheActualAngleDuringALateTouch() {
        for (int torque : List.of(2000, -2000)) {
            var region = region(LabGround.soil(Small.TABLE), Gravity.DOWN, new Motor(torque));
            add(region, ONE, BodyKind.HULL, box(Small.PLATE, 1, 1, 1), at(0.01, 1));
            var result = region.step(StepInput.NONE);
            var body = result.view().bodies().get(ONE);
            double angle = 2 * Math.asin(body.motion().rotation().z());
            var motor = body.outside().stream().filter(load -> load.force().equals("motor")).findFirst().orElseThrow();
            assertTrue(result.changes().stream().anyMatch(Change.GroundDamaged.class::isInstance));
            assertEquals(torque * angle, motor.joules(), 1e-7);
            assertEquals(0, result.groups().get(0).ledger().energyResidual(), 1e-7);
        }
    }

    @Test
    void aBlockedTiltReturnsTheWorkOfTheRejectedTurn() {
        var region = region(LabGround.soil(Small.TABLE), Gravity.DOWN, new Motor(2000));
        add(region, ONE, BodyKind.HULL, box(Small.PLATE, 2, 60, 1), at(0.02, 0));
        double last = 0;
        for (int i = 0; i < 110; i++) {
            var step = region.step(StepInput.NONE);
            var body = step.view().body(ONE);
            assertEquals(120, body.cells());
            double angle = 2 * Math.asin(body.motion().rotation().z());
            double work = body.outside().stream().filter(load -> load.force().equals("motor"))
                    .mapToDouble(load -> load.joules()).sum();
            assertEquals(2000 * (angle - last), work, 1e-7, "step " + step.step());
            for (var group : step.groups()) {
                assertEquals(0, group.ledger().energyResidual(), 1e-6);
            }
            last = angle;
        }
    }

    @Test
    void twoPressesOnTheSameGroundChargeOneWriteAndIncludeTheRetry() {
        var config = new RegionConfig(2, 1, 15, 2000, 200000, 800000, 4000, 24);
        var region = new EngineRegion(config, Small.TABLE, LabGround.soil(Small.TABLE), List.of(Gravity.DOWN));
        for (BodyId body : List.of(ONE, TWO)) {
            var start = BodyMotion.still(new WorldPoint(body.equals(ONE) ? -0.6 : 0.6, 0, 0), Rotation.IDENTITY);
            add(region, body, BodyKind.HULL, box(ARMOR, 1, 8, 1), start.moving(DOWN.scaled(20)));
        }
        var tick = region.tick(StepInput.NONE);
        var step = tick.steps().get(0);
        assertEquals(2, tick.work().size());
        assertEquals(3, step.changes().stream().filter(Change.GroundDamaged.class::isInstance).count());
        assertEquals(3, tick.work().stream().mapToInt(group -> group.worldBlocks()).sum());
        assertTrue(tick.work().get(0).solverWork() != tick.work().get(1).solverWork(),
                "the retried group did more work");
    }

    @Test
    void theFirstLayerOfSoilAccountsForTheWorkOfBothColumns() {
        var soil = LabGround.soil(Small.TABLE);
        var region = region(soil, Gravity.DOWN);
        var column = box(ARMOR, 1, 8, 1);
        for (BodyId body : List.of(ONE, TWO)) {
            var start = BodyMotion.still(new WorldPoint(body.equals(ONE) ? -0.6 : 0.6, 0, 0), Rotation.IDENTITY);
            add(region, body, BodyKind.HULL, column, start.moving(DOWN.scaled(20)));
        }
        var step = region.step(StepInput.NONE);
        double work = step.groups().stream().mapToDouble(group -> group.ledger().spent(EnergyLine.CRUSHING)).sum();
        double wear = 0.0;
        int cells = 0;
        for (Change change : step.changes()) {
            if (change instanceof Change.GroundDamaged dent) {
                assertEquals(-1, dent.cell().y());
                wear += dent.wear() * Small.TABLE.row(soil.material(dent.cell().x(), -1, 0)).crushWork();
                cells++;
            }
        }
        assertEquals(3, cells);
        assertTrue(work > 0.0);
        assertEquals(work, wear, 0.1, "three cells must account for both pushes");
    }

    @Test
    void twoColumnsCanDigInOneBlockWithoutPublishingItTwice() {
        var normal = sideBySide(1, ONE, TWO);
        for (int threads : List.of(1, 2)) {
            assertEquals(normal, sideBySide(threads, ONE, TWO));
            assertEquals(normal, sideBySide(threads, TWO, ONE));
        }
    }

    private static List<BodyMotion> sideBySide(int threads, BodyId left, BodyId right) {
        var config = RegionConfig.STANDARD.withWorkers(threads);
        var region = new EngineRegion(config, Small.TABLE, LabGround.soil(Small.TABLE), List.of(Gravity.DOWN));
        var column = box(ARMOR, 1, 8, 1);
        // A fifth of a metre between the two hulls. Both bear on the same soil at x = 0.
        for (BodyId body : List.of(ONE, TWO)) {
            double x = body.equals(left) ? -0.6 : 0.6;
            var start = BodyMotion.still(new WorldPoint(x, 0, 0), Rotation.IDENTITY);
            add(region, body, BodyKind.HULL, column, start.moving(DOWN.scaled(20)));
        }
        int shared = 0;
        for (var step : run(region, StepInput.NONE, 8)) {
            assertEquals(2, step.groups().size());
            var seen = new HashSet<BlockCell>();
            for (Change change : step.changes()) {
                BlockCell cell;
                if (change instanceof Change.GroundDamaged dent) {
                    cell = dent.cell();
                } else if (change instanceof Change.GroundLost gone) {
                    cell = gone.cell();
                } else {
                    continue;
                }
                assertTrue(seen.add(cell), "second edit at step " + step.step() + " for " + cell);
                if (cell.x() == 0) {
                    shared++;
                }
            }
        }
        assertTrue(shared > 0);
        return List.of(region.view().body(left).motion(), region.view().body(right).motion());
    }

    /** How deep the lowest side of a body is in the ground. */
    private static double depth(EngineRegion region) {
        return -region.view().body(ONE).motion().pivot().y();
    }

    /**
     * 90 blocks high: 900 kN on each square metre. At 1 m/s she brings 45 kJ. The first two blocks of soil hold 600 and
     * 300 kN less than she weighs, the third as much, and the next ones 300 and 600 kN more: after five blocks 45 kJ
     * are left again, and the sixth holds 900 kN more. 5.05 blocks. With one flat number she would never stop.
     */
    @Test
    void aTowerStopsWhereEnoughIsPackedUnderIt() {
        EngineRegion region = region(LabGround.soil(Small.TABLE), Gravity.DOWN);
        add(region, ONE, BodyKind.HULL, box(ARMOR, 3, 90, 3), at(0, 1));
        run(region, StepInput.NONE, 6 * 60);
        double deep = depth(region);
        assertEquals(5.05, deep, 0.4);
        assertEquals(Activity.RESTING, region.view().body(ONE).activity());
        run(region, StepInput.NONE, 60 * 60);
        assertEquals(deep, depth(region), 0.0, "she goes on sinking");
    }

    @Test
    void weightActsOverTheDistanceActuallyFallenWhenTheFirstContactIsLate() {
        var region = region(LabGround.soil(Small.TABLE), Gravity.DOWN);
        add(region, ONE, BodyKind.HULL, box(Small.PLATE, 1, 45, 1), at(0.02, 0));
        boolean touched = false;
        for (int i = 0; i < 20; i++) {
            var start = centre(region);
            var step = region.step(StepInput.NONE);
            var body = step.view().body(ONE);
            assertEquals(45, body.cells());
            double fall = start.y() - centre(region).y();
            double energy = 10 * body.mass().kilograms() * fall;
            assertEquals(energy, body.outside().get(0).joules(), 1e-6, "step " + step.step());
            for (var group : step.groups()) {
                assertEquals(energy, group.ledger().outsideWork(), 1e-6);
                assertEquals(0, group.ledger().energyResidual(), 1e-6);
            }
            touched |= !step.changes().isEmpty();
        }
        assertTrue(touched);
    }

    @Test
    void aBlockedFallCannotSpendTheWeightOfARevertedMove() {
        checkFall(45);
    }

    @Test
    void aLightStopCannotKeepThePartOfThePressurePaidByARevertedMove() {
        checkFall(60);
    }

    private static void checkFall(int height) {
        var region = region(LabGround.soil(Small.TABLE), Gravity.DOWN);
        add(region, ONE, BodyKind.HULL, box(Small.PLATE, 1, height, 1), at(0.02, 0));
        for (int i = 0; i < 150; i++) {
            var start = centre(region);
            var step = region.step(StepInput.NONE);
            var body = step.view().body(ONE);
            assertEquals(height, body.cells());
            double fall = start.y() - centre(region).y();
            double energy = 10 * body.mass().kilograms() * fall;
            double outside = body.outside().stream().mapToDouble(load -> load.joules()).sum();
            assertEquals(energy, outside, 1e-6, "gravity at step " + step.step());
            for (var group : step.groups()) {
                var ledger = group.ledger();
                assertEquals(energy, ledger.outsideWork(), 1e-6);
                assertEquals(ledger.motionBefore() + energy - ledger.motionAfter(), ledger.spentInAll(), 1e-6);
                assertTrue(ledger.spent().values().stream().allMatch(value -> value >= -1e-6));
            }
        }
    }

    @Test
    void everyColumnOfAWideFootMustReturnTheRejectedPartOfTheFall() {
        auditFootprint(2, 60, 1);
        auditFootprint(3, 60, 1);
        auditFootprint(2, 60, 2);
    }

    @Test
    void aBlockAlreadyRemovedCannotKeepThePriceOfTheCancelledFall() {
        auditFootprint(5, 45, 1);
    }

    private static void auditFootprint(int width, int height, int length) {
        var region = region(LabGround.soil(Small.TABLE), Gravity.DOWN);
        add(region, ONE, BodyKind.HULL, box(Small.PLATE, width, height, length), at(0.02, 0));
        for (int i = 0; i < 150; i++) {
            var start = centre(region);
            var step = region.step(StepInput.NONE);
            var body = step.view().body(ONE);
            assertEquals(width * height * length, body.cells());
            double energy = (start.y() - centre(region).y()) * 10 * body.mass().kilograms();
            for (var group : step.groups()) {
                var ledger = group.ledger();
                var when = "step " + step.step() + " for " + width + " by " + length;
                assertEquals(energy, ledger.outsideWork(), 1e-5, when);
                assertEquals(0, ledger.unpaidDamage(), 1e-5, when);
                assertEquals(0, ledger.energyResidual(), 1e-5, when);
                assertTrue(ledger.spent().values().stream().allMatch(value -> value >= -1e-6), when);
            }
        }
    }

    @Test
    void aSlackTowCannotMakeTheSecondHullPayForABlockedLanding() {
        var left = new Joint.Anchor(ONE, new BlockCell(0, 0, 0), new ModelPoint(0.5, 0.5, 0.5));
        var right = new Joint.Anchor(TWO, new BlockCell(0, 0, 0), new ModelPoint(0.5, 0.5, 0.5));
        var joined = StepInput.NONE.with(List.of(Joint.tow(left, right, 100, 1e6)));
        for (int width : List.of(2, 3, 5)) {
            var region = region(LabGround.soil(Small.TABLE), Gravity.DOWN);
            var hull = box(Small.PLATE, width, 60, 1);
            var untied = region(LabGround.soil(Small.TABLE), Gravity.DOWN);
            var other = BodyMotion.still(new WorldPoint(16, 0.02, 0), Rotation.IDENTITY);
            for (var scene : List.of(region, untied)) {
                add(scene, ONE, BodyKind.HULL, hull, at(0.02, 0));
                add(scene, TWO, BodyKind.HULL, hull, other);
            }
            boolean stopped = false;
            for (int i = 0; i < 100; i++) {
                var step = region.step(joined);
                var when = "width " + width + ", step " + step.step();
                var independent = untied.step(StepInput.NONE);
                assertEquals(independent.changes(), step.changes(), when);
                for (var group : step.groups()) {
                    var ledger = group.ledger();
                    assertEquals(0, ledger.energyResidual(), 1e-5, when);
                    assertEquals(0, ledger.unpaidDamage(), 1e-5, when);
                    if (ledger.motionBefore() > 1 && ledger.motionAfter() < 1e-6) {
                        stopped = true;
                        // Check uniform pressure directly under the two plates. A turning corner can
                        // also graze an adjacent cell, covered by the full comparison above.
                        var contacts = step.changes().stream().filter(Change.GroundDamaged.class::isInstance)
                                .map(Change.GroundDamaged.class::cast)
                                .filter(hit -> Math.floorMod(hit.cell().x(), 16) < width).toList();
                        assertEquals(2 * width, contacts.size(), when);
                        for (var contact : contacts) {
                            assertEquals(contacts.get(0).wear(), contact.wear(), 1e-6, when);
                        }
                    }
                }
            }
            assertTrue(stopped, "Both plates should come to a stop");
        }
    }

    @Test
    void identicalGroundColumnsKeepEqualWearWhenTheWholeFootStops() {
        var region = region(LabGround.soil(Small.TABLE), Gravity.DOWN);
        add(region, ONE, BodyKind.HULL, box(Small.PLATE, 2, 60, 1), at(0.02, 0));
        for (int i = 0; i < 150; i++) {
            var start = centre(region);
            var step = region.step(StepInput.NONE);
            var end = step.view().body(ONE);
            if (Math.abs(start.y() - centre(region).y()) > 1e-10 || step.groups().isEmpty()
                    || step.groups().get(0).ledger().motionBefore() < 1) {
                continue;
            }
            var contacts = step.changes().stream().filter(Change.GroundDamaged.class::isInstance)
                    .map(Change.GroundDamaged.class::cast).toList();
            assertEquals(2, contacts.size());
            assertEquals(contacts.get(0).wear(), contacts.get(1).wear(), 1e-6);
            assertEquals(0, end.motion().velocity().length(), 1e-6);
            var next = region.step(StepInput.NONE);
            assertTrue(next.changes().stream().noneMatch(Change.GroundDamaged.class::isInstance));
            return;
        }
        throw new AssertionError("The two columns never caught the falling plate");
    }

    /** 20 blocks high: 200 kN on each square metre, and soil holds 300 kN. 10 kJ go into 100 kN: a tenth of a block. */
    @Test
    void aLightBodyHardlyDigsIn() {
        EngineRegion region = region(LabGround.soil(Small.TABLE), Gravity.DOWN);
        add(region, ONE, BodyKind.HULL, box(ARMOR, 3, 20, 3), at(0, 1));
        run(region, StepInput.NONE, 6 * 60);
        assertEquals(0.1, depth(region), 0.05);
    }

    /**
     * What packed the soil must be the same crash. A second tower, 600 kN on each square metre, comes down in the hole
     * of the first one, which ends in the fifth block. That block holds 300 kN for her and has a fifteenth left. The
     * sixth holds as much as she weighs, so she comes through it with 1 m/s, and 0.1 of the seventh stops her.
     */
    @Test
    void aHoleThatSomebodyElseDugIsNotPackedForHer() {
        EngineRegion region = region(LabGround.soil(Small.TABLE), Gravity.DOWN);
        add(region, ONE, BodyKind.HULL, box(ARMOR, 3, 90, 3), at(0, 1));
        run(region, StepInput.NONE, 6 * 60);
        double first = depth(region);
        region.remove(ONE);
        add(region, TWO, BodyKind.HULL, box(ARMOR, 3, 60, 3), at(0.02 - first, 0));
        run(region, StepInput.NONE, 6 * 60);
        double second = -region.view().body(TWO).motion().pivot().y();
        assertEquals(6.1, second, 0.15, "the first one stood at " + first);
    }

    /**
     * A roof of soil one block thick. It has nothing below it and hangs on its four sides: 4 x 32 kN for each block.
     * It bears ten blocks of height and not twenty.
     */
    @Test
    void theRoofOfACaveHoldsOnlyWhatItsSidesCarry() {
        for (int high : new int[] {10, 20}) {
            EngineRegion region = region(LabGround.cave(Small.TABLE, 1), Gravity.DOWN);
            LabHull tower = box(ARMOR, 1, high, 1);
            add(region, ONE, BodyKind.HULL, tower, at(0, 0.05));
            List<StepResult> results = run(region, StepInput.NONE, 6 * 60);
            boolean broke = results.stream().flatMap(result -> result.changes().stream())
                    .anyMatch(Change.GroundLost.class::isInstance);
            assertEquals(high == 20, broke, high + " blocks on the roof of a cave");
        }
    }

    /** The same soil pushed from the side holds its plain row, however much of it is packed. */
    @Test
    void soilThatIsPushedFromTheSideHoldsItsPlainRow() {
        EngineRegion region = region(LabGround.wall(Small.TABLE, true));
        // 9 t at 20 m/s on one square metre that holds 300 kN, and each block is 1.25 t that has to come along:
        // ln((33.3 + 0.2778 x 200) / 33.3) / 0.2778 = 3.53 blocks.
        add(region, ONE, BodyKind.HULL, box(ARMOR, 1, 1, 9), new BodyMotion(new WorldPoint(0, -5, -9.01),
                Rotation.IDENTITY, new WorldVector(0, 0, 20), WorldVector.ZERO));
        run(region, StepInput.NONE, 2 * 60);
        assertEquals(3.53, region.view().body(ONE).motion().pivot().z() + 9, 0.3);
    }

    /**
     * 3 MN on each square metre, set down pitched by 15 degrees. She falls flat but for a few degrees, and lies on soil
     * that holds as much as she weighs. A slope of 9 degrees asks for a sixth of that sideways. Soil that is packed so
     * hard gives that easily, so she stays in the pit she made. When it does not, she slides out along her own keel,
     * always on to soil nobody packed, and goes down through all of it.
     */
    @Test
    void aHeavyBodyThatLeansStaysInItsPit() {
        EngineRegion region = region(LabGround.soil(Small.TABLE), Gravity.DOWN);
        double mass = 300e6 / 10;
        CarriedLoad cargo = new CarriedLoad("cargo", mass, new ModelPoint(2.5, 2, 10), new InertiaTensor(
                mass * (16 + 400) / 12, 0, 0, 0, mass * (25 + 400) / 12, 0, 0, 0, mass * (25 + 16) / 12));
        region.add(new BodyStart(ONE, BodyKind.HULL, box(ARMOR, 5, 4, 20).with(Small.TABLE),
                BodyMotion.still(new WorldPoint(0, 5.2, 0), Turn.about(1, 0, 0, 15)).moving(DOWN), List.of(cargo),
                List.of()));
        WorldPoint start = centre(region);
        run(region, StepInput.NONE, 12 * 60);
        WorldPoint end = centre(region);
        assertTrue(Math.abs(end.z() - start.z()) < 5.0, () -> "she slid from " + start + " to " + end);
        assertEquals(Activity.RESTING, region.view().body(ONE).activity());
    }

    private static WorldPoint centre(EngineRegion region) {
        BodyView body = region.view().body(ONE);
        return body.motion().toRegion(body.mass().centre());
    }
}
