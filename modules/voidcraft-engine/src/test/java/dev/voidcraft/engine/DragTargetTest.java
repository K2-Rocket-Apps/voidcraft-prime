package dev.voidcraft.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMass;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.body.BodyView;
import dev.voidcraft.engine.body.OutsideTotal;
import dev.voidcraft.engine.force.DragTable;
import dev.voidcraft.engine.force.OutsideForce;
import dev.voidcraft.engine.force.OutsideLoad;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.material.Place;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * P2-13: a target that has no blocks, only a drag number and a most it can push. It starts at z = 0 and has no end.
 */
class DragTargetTest {

    private static final MaterialTable TABLE = LabTables.named(LabTables.TODAY);
    private static final BodyId SHIP = new BodyId(1);

    private record Target(double drag, double mostPush) implements OutsideForce {

        @Override
        public String name() {
            return "target";
        }

        @Override
        public OutsideLoad on(BodyMotion motion, BodyMass mass) {
            boolean in = motion.toRegion(mass.centre()).z() >= 0;
            return !in ? OutsideLoad.NONE : new OutsideLoad(WorldVector.ZERO, WorldVector.ZERO, new DragTable(
                    new ModelVector(drag, drag, drag), ModelVector.ZERO, mostPush));
        }
    }

    /** What is left of the ship after a second and a half, and what the target says it took. */
    private record After(double speed, double lostMotion, double saidToBeTaken, double mostPush, double leastSpeed) {
    }

    private static After fly(double speed, Target target) {
        LabHull box = LabHull.box("box", LabTables.block("voidcraft:hull_plating"), 5, 5, 20);
        EngineRegion region = new EngineRegion(RegionConfig.STANDARD, TABLE, GroundSource.space(), List.of(target));
        region.add(BodyStart.hull(SHIP, box.with(TABLE), BodyMotion.still(new WorldPoint(0, 0, -10.5),
                Rotation.IDENTITY).moving(new WorldVector(0, 0, speed))));
        double before = energy(region.view().body(SHIP));
        double taken = 0;
        double most = 0;
        double least = speed;
        for (int step = 0; step < 90; step++) {
            BodyView now = region.step(StepInput.NONE).view().body(SHIP);
            for (OutsideTotal total : now.outside()) {
                taken -= total.joules();
                most = Math.max(most, total.impulse().length() / RegionConfig.STEP);
            }
            least = Math.min(least, now.motion().velocity().z());
        }
        BodyView end = region.view().body(SHIP);
        return new After(end.motion().velocity().z(), before - energy(end), taken, most, least);
    }

    private static double energy(BodyView body) {
        return 0.5 * body.mass().kilograms() * body.motion().velocity().dot(body.motion().velocity());
    }

    private static double kilograms() {
        return 500 * TABLE.row(TABLE.number(LabTables.block("voidcraft:hull_plating"),
                Place.HULL)).kilograms();
    }

    @Test
    void itSlowsHerByTheMostItCanPushAndNoMore() {
        double push = 20 * kilograms();
        After after = fly(100, new Target(1e12, push));
        // Twenty metres a second each second, for a second and a half less the first half metre.
        assertEquals(70, after.speed(), 0.6);
        assertEquals(push, after.mostPush(), 1e-6 * push);
    }

    @Test
    void whatItTakesIsCountedOnce() {
        After after = fly(100, new Target(1e12, 20 * kilograms()));
        assertTrue(after.lostMotion() > 0.4 * 0.5 * kilograms() * 1e4, () -> "she lost only " + after.lostMotion());
        assertEquals(after.lostMotion(), after.saidToBeTaken(), 0.01 * after.lostMotion());
    }

    @Test
    void aSoftTargetTakesAShareOfHerSpeed() {
        // Half her weight for each metre a second: her speed falls by the factor e in two seconds.
        After after = fly(100, new Target(0.5 * kilograms(), 1e15));
        assertEquals(100 * Math.exp(-0.5 * 1.495), after.speed(), 1);
    }

    @Test
    void anUnendingDragStopsHerAndNeverTurnsHerRound() {
        After after = fly(200, new Target(600 * kilograms(), Double.POSITIVE_INFINITY));
        assertTrue(after.leastSpeed() >= 0, () -> "she was thrown back at " + after.leastSpeed());
        assertTrue(after.speed() < 1e-3, () -> "she still does " + after.speed() + " m/s");
        assertEquals(after.lostMotion(), after.saidToBeTaken(), 0.01 * after.lostMotion());
    }
}
