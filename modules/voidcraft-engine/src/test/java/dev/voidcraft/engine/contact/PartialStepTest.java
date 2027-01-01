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
