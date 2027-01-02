package dev.voidcraft.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.body.BodyCells;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.body.BodyView;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.force.ForceFrame;
import dev.voidcraft.engine.force.Gravity;
import dev.voidcraft.engine.force.OutsideForce;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.lab.Approach;
import dev.voidcraft.engine.lab.LabBody;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.lab.Scene;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.Place;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import org.junit.jupiter.api.Test;

/** How a region moves bodies that touch nothing, and what it says about them. */
class EngineRegionTest {

    private static final MaterialTable TABLE = LabTables.named(LabTables.TODAY);
    private static final int PLATE = TABLE.number(LabTables.block("voidcraft:hull_plating"), Place.HULL);
    private static final int GLASS = TABLE.number(LabTables.block("minecraft:glass"), Place.HULL);
    private static final BodyId SHIP = new BodyId(1);

    /** A long box with some other blocks in one corner, so that it is not even in any direction. */
    private static BodyCells uneven() {
        return BodyCells.builder().box(0, 0, 0, 3, 1, 9, PLATE).box(0, 2, 0, 1, 4, 1, GLASS).build();
    }

    private static EngineRegion region(BodyMotion motion, OutsideForce... outside) {
        EngineRegion region = new EngineRegion(RegionConfig.STANDARD, TABLE, GroundSource.space(), List.of(outside));
        region.add(BodyStart.hull(SHIP, uneven(), motion));
        return region;
    }

    private static BodyMotion moving(double x, double y, double z, WorldVector spin) {
        return new BodyMotion(WorldPoint.ORIGIN, Rotation.IDENTITY, new WorldVector(x, y, z), spin);
    }

    private static BodyView run(EngineRegion region, int steps) {
        for (int step = 0; step < steps; step++) {
            region.step(StepInput.NONE);
        }
        return region.view().body(SHIP);
    }

    @Test
    void destroyingTheShipWithAForceFrameDoesNotShortenAnotherShipsTick() {
        EngineRegion region = region(new BodyMotion(new WorldPoint(100, 0, 0), Rotation.IDENTITY,
                new WorldVector(1, 0, 0), WorldVector.ZERO));
        Scene impact = Approach.noseToNose(LabHull.box("clod", LabTables.block("minecraft:dirt"), 1, 1, 1),
                LabHull.box("wall", LabTables.block("voidcraft:capital_armor"), 5, 5, 2), 60, TABLE);
        BodyId clod = new BodyId(2);
        for (int index = 0; index < impact.bodies().size(); index++) {
            LabBody body = impact.bodies().get(index);
            region.add(BodyStart.hull(new BodyId(index + 2), body.hull().with(TABLE), body.motion()));
        }
        region.step(StepInput.NONE);
        TickResult result = region.tick(StepInput.of(ForceFrame.of(clod, 1, WorldVector.ZERO)));
        assertFalse(result.steps().get(0).view().bodies().containsKey(clod));
        assertEquals(4, region.view().body(SHIP).finishedSteps());
        assertEquals(3, result.steps().size());
    }

    @Test
    void rejectingAnUnknownShipDoesNotLeaveAnImpulseForTheNextTick() {
        EngineRegion region = region(moving(0, 0, 0, WorldVector.ZERO));
        ForceFrame valid = new ForceFrame(SHIP, 1, WorldVector.ZERO, WorldVector.ZERO, new WorldVector(1000, 0, 0),
                WorldVector.ZERO);
        ForceFrame unknown = ForceFrame.of(new BodyId(2), 1, WorldVector.ZERO);
        assertThrows(IllegalArgumentException.class, () -> region.tick(StepInput.of(valid, unknown)));
        region.tick(StepInput.NONE);
        assertEquals(WorldVector.ZERO, region.view().body(SHIP).motion().velocity());
    }

    @Test
    void aBodyNothingPushesKeepsItsSpeed() {
        BodyView after = run(region(moving(30, -2, 100, WorldVector.ZERO)), 600);
        assertEquals(new WorldVector(30, -2, 100), after.motion().velocity());
        assertEquals(300, after.motion().pivot().x(), 1e-6);
        assertEquals(-20, after.motion().pivot().y(), 1e-6);
        assertEquals(1000, after.motion().pivot().z(), 1e-6);
        assertEquals(600, after.finishedSteps());
    }

    @Test
    void gravityGivesTheEnergyOfTheFallAndNoMore() {
        EngineRegion region = region(moving(0, 0, 0, WorldVector.ZERO), Gravity.DOWN);
        double work = 0;
        for (int step = 0; step < 120; step++) {
            work += region.step(StepInput.NONE).view().body(SHIP).outside().stream().mapToDouble(o -> o.joules()).sum();
        }
        BodyView after = region.view().body(SHIP);
        assertEquals(-20, after.motion().velocity().y(), 1e-9);
        assertEquals(-20, after.motion().pivot().y(), 1e-9);
        double motion = 0.5 * after.mass().kilograms() * 400;
        assertEquals(motion, work, 1e-9 * motion);
    }

    @Test
    void aTumblingHullKeepsItsTurningMomentumAndEnergy() {
        EngineRegion region = region(moving(0, 0, 0, new WorldVector(0.3, 1.1, -0.4)));
        WorldVector turning = turning(region.view().body(SHIP));
        double energy = turning.dot(region.view().body(SHIP).motion().spin());
        BodyView after = run(region, 3600);
        assertTrue(turning(after).minus(turning).length() < 1e-9 * turning.length(), "momentum " + turning(after));
        assertEquals(energy, turning(after).dot(after.motion().spin()), 1e-3 * energy);
        assertTrue(after.motion().spin().minus(new WorldVector(0.3, 1.1, -0.4)).length() > 0.05, "it does not tumble");
    }

    private static WorldVector turning(BodyView view) {
        return view.motion().rotation().rotate(view.mass().inertia().times(view.motion().rotation().unrotate(
                view.motion().spin())));
    }

    @Test
    void aOneTimePushCountsOnceHoweverOftenItIsSent() {
        EngineRegion region = region(moving(0, 0, 0, WorldVector.ZERO));
        double m = region.view().body(SHIP).mass().kilograms();
        ForceFrame frame = new ForceFrame(SHIP, 1, WorldVector.ZERO, WorldVector.ZERO, new WorldVector(5 * m, 0, 0),
                WorldVector.ZERO);
        for (int step = 0; step < 5; step++) {
            region.step(StepInput.of(frame));
        }
        assertEquals(5, region.view().body(SHIP).motion().velocity().x(), 1e-9);
    }

    @Test
    void theWorkOfTheEnginesIsReported() {
        EngineRegion region = region(moving(3, 0, 40, new WorldVector(0.1, 0.2, 0)));
        BodyView before = region.view().body(SHIP);
        double m = before.mass().kilograms();
        double work = 0;
        for (int step = 1; step <= 30; step++) {
            ForceFrame frame = new ForceFrame(SHIP, step, new WorldVector(0, 5 * m, 20 * m), new WorldVector(m, 0, m),
                    new WorldVector(-m, 0, 0), new WorldVector(0, m / 50, 0));
            work += region.step(StepInput.of(frame)).view().body(SHIP).outside().stream()
                    .filter(total -> total.force().startsWith(EngineRegion.ENGINES)).mapToDouble(o -> o.joules()).sum();
        }
        double gained = energy(region.view().body(SHIP)) - energy(before);
        assertTrue(gained > 400 * m, () -> "her engines gave her " + gained + " J");
        assertEquals(gained, work, 1e-3 * gained);
    }

    private static double energy(BodyView view) {
        WorldVector speed = view.motion().velocity();
        return 0.5 * view.mass().kilograms() * speed.dot(speed) + 0.5 * turning(view).dot(view.motion().spin());
    }

    @Test
    void aForceFrameEndsAfterFifteenStepsUnlessANewOneComes() {
        EngineRegion region = region(moving(0, 0, 0, WorldVector.ZERO));
        double m = region.view().body(SHIP).mass().kilograms();
        region.step(StepInput.of(ForceFrame.of(SHIP, 1, new WorldVector(60 * m, 0, 0))));
        assertEquals(15, run(region, 100).motion().velocity().x(), 1e-9);
        region.step(StepInput.of(ForceFrame.of(SHIP, 2, new WorldVector(-60 * m, 0, 0))));
        assertEquals(0, run(region, 100).motion().velocity().x(), 1e-9);
    }

    @Test
    void aBlockThatGoesMovesTheCentreOfMassAndNotThePivot() {
        EngineRegion region = region(moving(0, 0, 0, WorldVector.ZERO));
        BodyView before = region.view().body(SHIP);
        assertTrue(region.removeCell(SHIP, new BlockCell(3, 1, 9)));
        assertFalse(region.removeCell(SHIP, new BlockCell(3, 1, 9)));
        BodyView after = region.view().body(SHIP);
        assertEquals(1, region.goneTwice());
        assertEquals(before.cells() - 1, after.cells());
        assertEquals(before.motion().pivot(), after.motion().pivot());
        assertTrue(after.mass().centre().z() < before.mass().centre().z(), "the centre did not move");
        List<Change> changes = region.step(StepInput.NONE).changes();
        assertEquals(1, changes.stream().filter(change -> change instanceof Change.CellLost).count(),
                changes::toString);
    }

    @Test
    void aViewSomebodyHoldsDoesNotChange() {
        EngineRegion region = region(moving(10, 0, 0, WorldVector.ZERO));
        RegionView held = region.view();
        String asItWas = held.toString();
        run(region, 10);
        region.removeCell(SHIP, new BlockCell(0, 0, 0));
        assertEquals(asItWas, held.toString());
        assertTrue(region.view().body(SHIP).motion().pivot().x() > 1.0, "it did not move");
    }

    @Test
    void aNumberIsUsedOnce() {
        EngineRegion region = region(moving(0, 0, 0, WorldVector.ZERO));
        region.remove(SHIP);
        BodyStart again = BodyStart.hull(SHIP, uneven(), moving(0, 0, 0, WorldVector.ZERO));
        assertThrows(IllegalArgumentException.class, () -> region.add(again));
    }

    @Test
    void twoRegionsInOneProgramDoNotTouchEachOther() {
        String alone = run(region(moving(1, 2, 3, new WorldVector(0.3, 1.1, -0.4)), Gravity.DOWN), 100).toString();
        EngineRegion one = region(moving(1, 2, 3, new WorldVector(0.3, 1.1, -0.4)), Gravity.DOWN);
        EngineRegion other = region(moving(-9, 0, 3, WorldVector.ZERO));
        for (int step = 0; step < 100; step++) {
            one.step(StepInput.NONE);
            other.step(StepInput.NONE);
        }
        assertEquals(alone, one.view().body(SHIP).toString());
        assertTrue(one.view().body(SHIP).motion().pivot().y() < -1.0, "it did not fall");
    }
}
