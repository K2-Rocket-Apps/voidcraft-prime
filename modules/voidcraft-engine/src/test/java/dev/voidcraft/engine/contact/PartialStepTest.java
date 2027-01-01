package dev.voidcraft.engine.contact;

import static dev.voidcraft.engine.contact.Small.ARMOR;
import static dev.voidcraft.engine.contact.Small.ONE;
import static dev.voidcraft.engine.contact.Small.PLATE;
import static dev.voidcraft.engine.contact.Small.THREE;
import static dev.voidcraft.engine.contact.Small.TWO;
import static dev.voidcraft.engine.contact.Small.at;
import static dev.voidcraft.engine.contact.Small.box;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.live.LiveRegion;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import org.junit.jupiter.api.Test;

class PartialStepTest {

    private static EngineRegion scene() {
        long plenty = Long.MAX_VALUE / 4;
        var limits = new RegionConfig(1, 3, 15, 100, plenty, plenty, 1_000_000, 24);
        var region = new EngineRegion(limits, Small.TABLE, GroundSource.space(), List.of());
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 20, 20, 10), at(0, 0, -10.2, 40));
        Small.add(region, TWO, BodyKind.FIXED, box(ARMOR, 24, 24, 2), at(-2, -2, 0, 0));
        Small.add(region, THREE, BodyKind.HULL, box(PLATE, 1, 1, 1), at(150, 0, 0, 10));
        return region;
    }

    @Test
    void aSaveDuringTheFirstLayerKeepsUnpublishedChangesUntilTheyCanBeApplied() {
        EngineRegion region = scene();
        LiveRegion live = new LiveRegion(region, Runnable::run);
        live.seal(StepInput.NONE, true);
        live.open().orElseThrow();
        assertTrue(region.view().body(ONE).cells() < live.view().body(ONE).cells());
        var resumed = reload(region, live);
        assertEquals(live.view().body(ONE).cells(), resumed.view().body(ONE).cells());
        assertEquals(live.clock(), resumed.clock());
        int lost = 0;
        for (int tick = 0; tick < 10 && lost == 0; tick++) {
            live.seal(StepInput.NONE, true);
            resumed.seal(StepInput.NONE, true);
            var expected = live.open().orElseThrow();
            var actual = resumed.open().orElseThrow();
            assertEquals(expected, actual);
            assertEquals(live.clock(), resumed.clock());
            lost += actual.steps().stream().mapToInt(step -> (int) step.changes().stream()
                    .filter(change -> change instanceof Change.CellLost).count()).sum();
        }
        assertTrue(lost > 0);
    }

    private static LiveRegion reload(EngineRegion region, LiveRegion live) {
        var restored = new EngineRegion(region.config(), Small.TABLE, GroundSource.space(), List.of());
        for (var id : region.view().bodies().keySet()) {
            restored.add(region.start(id));
        }
        var left = new java.util.TreeSet<>(region.view().bodies().keySet());
        while (!left.isEmpty()) {
            var group = region.remember(left.first());
            restored.recall(group);
            left.removeAll(group.bodies());
        }
        return new LiveRegion(restored, Runnable::run, live.clock().times());
    }

    @Test
    void publishingOneImpactPreservesTheWorkOfItsSlicesAcrossASkippedTick() {
        EngineRegion solver = scene();
        LiveRegion live = new LiveRegion(scene(), Runnable::run);
        var pending = new ArrayList<Change>();
        var energy = new EnumMap<EnergyLine, Double>(EnergyLine.class);
        int patches = 0;
        int lost = 0;
        int slices = 0;
        boolean combined = false;
        for (int tick = 0; tick < 10 && !combined; tick++) {
            var expected = solver.tick(StepInput.NONE);
            live.seal(StepInput.NONE, true);
            var result = live.open().orElseThrow();
            assertEquals(expected.work(), result.work());
            assertEquals(expected.steps().size(), result.steps().size());
            for (int i = 0; i < result.steps().size(); i++) {
                var source = expected.steps().get(i);
                var step = result.steps().get(i);
                slices++;
                pending.addAll(source.changes());
                for (var group : source.groups()) {
                    group.ledger().spent().forEach((kind, value) -> energy.merge(kind, value, Double::sum));
                    patches += group.patches().size() + group.rest().patches();
                    lost += group.rest().cellsLost() + group.patches().stream().mapToInt(p -> p.cellsLost()).sum();
                }
                if (source.unfinished().contains(ONE)) {
                    assertTrue(step.view().body(ONE).fromContacts().isEmpty());
                    continue;
                }
                assertEquals(source.view().body(ONE).motion(), step.view().body(ONE).motion());
                assertEquals(pending.stream().map(change -> change.atStep(step.step())).toList(), step.changes());
                if (slices > 1) {
                    assertEquals(1, step.groups().size());
                    var report = step.groups().get(0);
                    assertEquals(energy, report.ledger().spent());
                    assertTrue(report.patches().size() <= solver.config().patchesPerGroup());
                    assertEquals(patches, report.patches().size() + report.rest().patches());
                    assertEquals(lost, report.rest().cellsLost()
                            + report.patches().stream().mapToInt(p -> p.cellsLost()).sum());
                    combined = true;
                }
                pending.clear();
                energy.clear();
                patches = 0;
                lost = 0;
                slices = 0;
            }
            var clock = live.clock();
            live.seal(StepInput.NONE, false);
            assertTrue(live.open().isEmpty());
            assertEquals(clock, live.clock());
        }
        assertTrue(combined);
    }

    @Test
    void aLayerPublishesWithItsFinishedPoseWhileTheOtherFlyerKeepsGoing() {
        EngineRegion region = scene();
        LiveRegion live = new LiveRegion(region, Runnable::run);
        var before = live.view();
        int waiting = 0;
        int lost = 0;
        for (int tick = 0; tick < 10 && lost < 400; tick++) {
            live.seal(StepInput.NONE, true);
            for (var step : live.open().orElseThrow().steps()) {
                var after = step.view();
                assertEquals(before.body(THREE).finishedSteps() + 1, after.body(THREE).finishedSteps());
                long gone = step.changes().stream().filter(change -> change instanceof Change.CellLost).count();
                if (before.body(ONE).finishedSteps() == after.body(ONE).finishedSteps()) {
                    waiting++;
                    assertEquals(0, gone, "half a step leaked damage");
                    assertEquals(before.body(ONE).motion(), after.body(ONE).motion());
                    assertEquals(before.body(ONE).cells(), after.body(ONE).cells());
                    assertTrue(step.groups().stream().noneMatch(group -> group.bodies().contains(ONE)));
                }
                assertTrue(step.changes().stream().allMatch(c -> c.step() == step.step()));
                for (var group : step.groups()) {
                    assertTrue(group.patches().stream().allMatch(p -> p.step() == step.step()));
                }
                lost += (int) gone;
                assertEquals(4000 - lost, after.body(ONE).cells());
                before = after;
            }
            assertEquals(before.body(ONE).cells(), live.view().body(ONE).cells());
            assertEquals(before.body(ONE).motion(), live.view().body(ONE).motion());
        }
        assertTrue(waiting > 0);
        assertTrue(lost >= 400);
    }
}
