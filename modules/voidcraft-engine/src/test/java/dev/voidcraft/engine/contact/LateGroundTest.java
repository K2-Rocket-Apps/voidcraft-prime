package dev.voidcraft.engine.contact;

import static dev.voidcraft.engine.contact.Small.ARMOR;
import static dev.voidcraft.engine.contact.Small.ONE;
import static dev.voidcraft.engine.contact.Small.PLATE;
import static dev.voidcraft.engine.contact.Small.THREE;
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
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyView;
import dev.voidcraft.engine.body.HeldReason;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.force.ForceFrame;
import dev.voidcraft.engine.force.Gravity;
import dev.voidcraft.engine.lab.LabGround;
import dev.voidcraft.engine.lab.LateGround;
import dev.voidcraft.engine.rule.BreakRules;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** Ground that has not been read yet is neither solid nor empty. Whoever would touch it waits for it in her place. */
class LateGroundTest {

    @Test
    void waitingForTheSecondLayerLeavesTheFirstLayerIntact() {
        var soil = LabGround.wall(Small.TABLE, true);
        var late = new LateGround(soil, z -> z >= 1);
        var waiting = region(late);
        var ready = region(soil);
        for (var region : List.of(waiting, ready)) {
            add(region, ONE, BodyKind.HULL, box(ARMOR, 1, 1, 9), at(0, -5, -9.01, 200));
        }
        var held = waiting.step(StepInput.NONE);
        assertEquals(HeldReason.GROUND_UNKNOWN, held.view().body(ONE).held());
        assertTrue(held.changes().stream().noneMatch(Change.GroundLost.class::isInstance));
        late.comes();
        var expected = ready.step(StepInput.NONE);
        var actual = waiting.step(StepInput.NONE);
        assertTrue(expected.changes().stream().anyMatch(Change.GroundLost.class::isInstance));
        assertEquals(expected.view().body(ONE).motion(), actual.view().body(ONE).motion());
        assertEquals(expected.groups().get(0).ground(), actual.groups().get(0).ground());
    }

    /** What lies from z = 40 on comes late. */
    private static LateGround late() {
        return new LateGround(LabGround.rock(Small.TABLE), z -> z >= 40);
    }

    private static BodyMotion at(double x, double y, double z, double speed) {
        return Small.at(x, y, z, speed);
    }

    private static EngineRegion flight(int workers, LateGround ground) {
        EngineRegion region = new EngineRegion(RegionConfig.STANDARD.withWorkers(workers), Small.TABLE, ground,
                List.of());
        // Level flight, one block above the rock.
        add(region, ONE, BodyKind.HULL, box(PLATE, 9, 4, 12), at(0, 1, -20.3, 200));
        return region;
    }

    /** Runs until she has flown so many steps. Returns every step. */
    private static List<StepResult> fly(EngineRegion region, LateGround ground, int lateBy, int steps) {
        List<StepResult> results = new ArrayList<>();
        int waited = 0;
        while (region.view().body(ONE).finishedSteps() < steps) {
            results.addAll(run(region, StepInput.NONE, 1));
            waited += region.view().body(ONE).held() == HeldReason.GROUND_UNKNOWN ? 1 : 0;
            if (waited == lateBy) {
                ground.comes();
            }
            assertTrue(results.size() < 1000, "she waits for ever");
        }
        assertEquals(steps + lateBy, results.size(), "she did not wait for " + lateBy + " steps");
        return results;
    }

    @Test
    void aFastShipWaitsForTheGroundAndFliesOnAsIfItHadBeenThere() {
        LateGround known = late();
        known.comes();
        EngineRegion inTime = flight(1, known);
        run(inTime, StepInput.NONE, 60);
        BodyMotion expected = inTime.view().body(ONE).motion();
        for (int lateBy : new int[] {1, 20, 200}) {
            for (int workers = 1; workers <= 8; workers++) {
                LateGround ground = late();
                EngineRegion region = flight(workers, ground);
                List<StepResult> results = fly(region, ground, lateBy, 60);
                String run = lateBy + " steps late, " + workers + " workers";
                assertEquals(expected, region.view().body(ONE).motion(), run);
                assertEquals(0, Small.lost(results, ONE), run);
                assertTrue(results.stream().allMatch(result -> result.groups().isEmpty()), run);
            }
        }
    }

    /** She waits where her last finished step left her, and she keeps her speed. */
    @Test
    void sheWaitsWhereSheIs() {
        LateGround ground = late();
        EngineRegion region = flight(1, ground);
        List<StepResult> results = run(region, StepInput.NONE, 40);
        BodyView view = region.view().body(ONE);
        assertEquals(HeldReason.GROUND_UNKNOWN, view.held());
        assertEquals(200.0, Small.speed(region, ONE), 0.0);
        // Her nose is less than one step in front of the first cell nobody knows.
        double nose = view.motion().pivot().z() + 12;
        assertTrue(nose <= 40.0 && nose > 40.0 - 200.0 / 60.0, "her nose is at " + nose);
        assertTrue(results.stream().allMatch(result -> result.changes().stream()
                .allMatch(Change.Added.class::isInstance)));
    }

    /** Engines go on burning while she waits, and nothing of that is lost: a push at once comes when she moves on. */
    @Test
    void aPushAtOnceIsKeptForHer() {
        LateGround ground = late();
        EngineRegion region = flight(1, ground);
        run(region, StepInput.NONE, 40);
        double kilograms = region.view().body(ONE).mass().kilograms();
        ForceFrame first = new ForceFrame(ONE, 1, WorldVector.ZERO, WorldVector.ZERO,
                new WorldVector(0, 3 * kilograms, 0), WorldVector.ZERO);
        region.step(StepInput.of(first));
        region.step(StepInput.of(ForceFrame.of(ONE, 2, WorldVector.ZERO)));
        assertEquals(0.0, region.view().body(ONE).motion().velocity().y());
        ground.comes();
        region.step(StepInput.of(ForceFrame.of(ONE, 3, WorldVector.ZERO)));
        assertEquals(3.0, region.view().body(ONE).motion().velocity().y(), 1e-9);
        run(region, StepInput.NONE, 5);
        assertEquals(3.0, region.view().body(ONE).motion().velocity().y(), 1e-9, "she got the push twice");
    }

    /** A wreck that coasts looks ahead for unknown ground too. It waits in front of it, and then flies on. */
    @Test
    void whoeverCoastsWaitsToo() {
        LateGround ground = late();
        EngineRegion region = region(ground);
        add(region, ONE, BodyKind.WRECK, box(PLATE, 3, 3, 3), at(0, 100, -60, 20));
        StepInput alone = new StepInput(List.of(), BreakRules.ALL_BREAK, List.of(), Set.of(ONE), new TreeMap<>());
        run(region, alone, 60);
        assertEquals(Activity.COASTING, region.view().body(ONE).activity());
        run(region, alone, 540);
        assertEquals(HeldReason.GROUND_UNKNOWN, region.view().body(ONE).held());
        assertEquals(37.0, region.view().body(ONE).motion().pivot().z(), 20.0 / 60);
        ground.comes();
        run(region, alone, 60);
        assertEquals(57.0, region.view().body(ONE).motion().pivot().z(), 20.0 / 60);
        assertEquals(20.0, Small.speed(region, ONE), 1e-9);
    }

    /** Somebody who lies on her waits with her, and somebody who flies into her from behind waits behind her. */
    @Test
    void whoeverTouchesHerWaitsToo() {
        LateGround ground = late();
        EngineRegion region = region(ground, Gravity.DOWN);
        add(region, ONE, BodyKind.HULL, box(PLATE, 6, 2, 12), at(0, 0, 0, 30));
        add(region, TWO, BodyKind.HULL, box(PLATE, 4, 2, 4), at(1, 2, 4, 30));
        add(region, THREE, BodyKind.HULL, box(PLATE, 4, 2, 4), at(1, 0.5, -9, 60));
        List<StepResult> results = run(region, StepInput.NONE, 180);
        for (var id : List.of(ONE, TWO, THREE)) {
            assertEquals(HeldReason.GROUND_UNKNOWN, region.view().body(id).held(), id + " does not wait");
        }
        assertEquals(0, Small.lost(results.subList(60, 180), ONE));
        Map<?, ?> before = Map.of(ONE, region.view().body(ONE).motion(), TWO, region.view().body(TWO).motion());
        run(region, StepInput.NONE, 60);
        assertEquals(before, Map.of(ONE, region.view().body(ONE).motion(), TWO, region.view().body(TWO).motion()));
        ground.comes();
        run(region, StepInput.NONE, 20);
        assertEquals(HeldReason.NONE, region.view().body(ONE).held());
    }

    /** Ground that comes solid is hit with the speed she had. */
    @Test
    void groundThatComesAsAWallIsHitAtFullSpeed() {
        LateGround ground = new LateGround(LabGround.mountain(Small.TABLE), z -> z >= 0);
        EngineRegion region = region(ground);
        add(region, ONE, BodyKind.HULL, box(ARMOR, 2, 2, 9), new BodyMotion(new WorldPoint(0, 4, -20),
                Rotation.IDENTITY, new WorldVector(0, 0, 60), WorldVector.ZERO));
        run(region, StepInput.NONE, 60);
        assertEquals(60.0, Small.speed(region, ONE), 0.0);
        ground.comes();
        List<StepResult> results = run(region, StepInput.NONE, 60);
        Optional<FirstTouch> touch = results.stream().flatMap(result -> result.groups().stream())
                .flatMap(group -> group.touches().stream()).findFirst();
        assertEquals(60.0, touch.orElseThrow().closingSpeed(), 0.5);
        assertTrue(Small.speed(region, ONE) < 1.0, "the mountain did not stop her");
    }

    @Test
    void aHoleOutlivesTheOnlyShipThatDugItEvenAcrossARestart() {
        var soil = LabGround.wall(Small.TABLE, true);
        var current = region(soil);
        var column = box(ARMOR, 1, 1, 9);
        var motion = at(0, -5, -9.01, 200);
        add(current, ONE, BodyKind.HULL, column, motion);
        assertTrue(current.step(StepInput.NONE).changes().stream().anyMatch(Change.GroundLost.class::isInstance));
        current.remove(ONE);
        var loaded = current.snapshot().restore(Small.TABLE, soil, List.of());
        for (var scene : List.of(current, loaded)) {
            add(scene, TWO, BodyKind.HULL, column, motion);
        }
        var expected = current.step(StepInput.NONE);
        var actual = loaded.step(StepInput.NONE);
        assertEquals(expected.view().body(TWO).motion(), actual.view().body(TWO).motion());
        assertEquals(expected.changes(), actual.changes());
    }

    @Test
    void workOwedByADepartedShipStillDelaysASurvivorAfterRestart() {
        var soil = LabGround.wall(Small.TABLE, true);
        var config = new RegionConfig(1, 1, 15, 1000, 100000, 1000000, 1, 32);
        var current = new EngineRegion(config, Small.TABLE, soil, List.of());
        for (var ship : List.of(ONE, TWO)) {
            add(current, ship, BodyKind.HULL, box(ARMOR, 1, 1, 9), at(50 * ship.value(), -5, -9.01, 200));
        }
        var hit = current.tick(StepInput.NONE);
        assertEquals(2, hit.work().size());
        assertTrue(hit.work().stream().allMatch(group -> group.worldBlocks() > 0));
        current.remove(ONE);
        var loaded = current.snapshot().restore(Small.TABLE, soil, List.of());
        for (int count = 0; count < 12; count++) {
            var expected = current.tick(StepInput.NONE);
            var actual = loaded.tick(StepInput.NONE);
            assertEquals(expected.work(), actual.work());
            assertEquals(current.view().body(TWO).finishedSteps(), loaded.view().body(TWO).finishedSteps());
        }
    }
}
