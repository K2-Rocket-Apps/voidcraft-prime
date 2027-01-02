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
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.force.ForceFrame;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.rule.BreakRule;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** A piece that breaks off in a crash is still in that crash. Hooks, marks and rules go with their blocks. */
class WreckContactTest {

    /**
     * Two bars of 40 plates. The first flies into the second at 60 m/s. The 36 MJ they have against each other crush
     * nine blocks, four or five of each.
     */
    private static EngineRegion bars(RegionConfig config, StepInput rules, int steps) {
        return bars(config, PLATE, rules, steps);
    }

    private static EngineRegion bars(RegionConfig config, BlockTypeId ram, StepInput rules, int steps) {
        EngineRegion region = new EngineRegion(config, Small.TABLE, GroundSource.space(), List.of());
        Small.add(region, ONE, BodyKind.HULL, box(ram, 1, 1, 40), at(0, 0, -40.2, 60));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 1, 1, 40), at(0, 0, 0, 0));
        Small.run(region, rules, steps);
        return region;
    }

    private static StepResult cut(EngineRegion region, BodyId body, int z, StepInput rules) {
        region.removeCell(body, new BlockCell(0, 0, z));
        return region.step(rules);
    }

    private static long count(StepResult result, Class<? extends Change> kind) {
        return result.changes().stream().filter(kind::isInstance).count();
    }

    private static List<List<BodyId>> groups(StepResult result) {
        return result.groups().stream().map(ContactGroup::bodies).toList();
    }

    @Test
    void aHookGoesWithThePieceItsBlockIsOn() {
        EngineRegion region = bars(RegionConfig.STANDARD, StepInput.NONE, 60);
        assertEquals(Small.speed(region, TWO), Small.speed(region, ONE), 0.01);
        assertEquals(List.of(List.of(ONE, TWO)), groups(region.step(StepInput.NONE)), "they are hooked");
        // What is left of the end that was hit has 15 or 16 blocks, the rest behind the cut has 19.
        assertEquals(1, count(cut(region, TWO, 20, StepInput.NONE), Change.Split.class));
        double before = Small.speed(region, TWO);
        assertEquals(List.of(List.of(ONE, THREE)), groups(region.step(StepInput.NONE)));
        // Pulled back, the first bar takes the piece along that is stuck in it, and not the rest.
        for (int step = 0; step < 60; step++) {
            region.step(StepInput.of(ForceFrame.of(ONE, region.view().step() + 1, new WorldVector(0, 0, -100_000))));
        }
        assertEquals(Small.speed(region, ONE), Small.speed(region, THREE), 0.05);
        assertTrue(Small.speed(region, THREE) < before - 1.0, "nobody pulled the piece back");
        assertEquals(before, Small.speed(region, TWO), 1e-9);
    }

    @Test
    void aHookStaysWhenAnotherPieceGoes() {
        EngineRegion region = bars(RegionConfig.STANDARD, StepInput.NONE, 60);
        assertEquals(1, count(cut(region, TWO, 30, StepInput.NONE), Change.Split.class));
        assertEquals(List.of(List.of(ONE, TWO)), groups(region.step(StepInput.NONE)));
    }

    /** The caller has no rule for a piece he has not heard of. The answer of the first touch holds for it. */
    @Test
    void aPieceGoesOnWithTheRuleOfTheFirstTouch() {
        StepInput holds = Small.rules(Map.of(TWO, BreakRule.HOLDS));
        EngineRegion region = bars(RegionConfig.STANDARD, ARMOR, holds, 2);
        // A wide gap, so that the piece does not run into the rest of its own ship.
        for (int z = 13; z < 23; z++) {
            region.removeCell(TWO, new BlockCell(0, 0, z));
        }
        assertEquals(1, count(cut(region, TWO, 12, holds), Change.Split.class));
        // The armor pushes the piece ahead with 9 MN. That is twice what crushes a plate, unless it may not break.
        for (int step = 0; step < 5; step++) {
            StepResult result = region.step(new StepInput(List.of(ForceFrame.of(ONE, region.view().step() + 1,
                    new WorldVector(0, 0, 40e6))), holds.rules(), List.of(), Set.of(), new TreeMap<>()));
            assertEquals(List.of(), result.changes());
        }
        assertEquals(12, region.view().body(THREE).cells());
        assertEquals(Small.speed(region, ONE), Small.speed(region, THREE), 0.1);
    }

    /** The second bar appears with its end in the first one. Nobody pushes and nothing breaks, also after a cut. */
    @Test
    void aMarkGoesWithItsBlock() {
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 1, 1, 40), at(0, 0, -39.5, 0));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 1, 1, 40), at(0, 0, 0, 0));
        Small.run(region, StepInput.NONE, 3);
        cut(region, TWO, 15, StepInput.NONE);
        List<StepResult> results = Small.run(region, StepInput.NONE, 10);
        for (StepResult result : results) {
            assertEquals(List.of(), result.changes());
            List<MarkedOverlap> marked = result.groups().get(0).marked();
            assertTrue(marked.contains(new MarkedOverlap(THREE, new BlockCell(0, 0, 0), Optional.of(ONE), 1)),
                    marked::toString);
            assertTrue(marked.contains(new MarkedOverlap(ONE, new BlockCell(0, 0, 39), Optional.of(THREE), 1)),
                    marked::toString);
        }
        assertEquals(0, Small.speed(region, THREE), 0);
    }

    /** One wreck a crash: the second piece of the same crash is debris, also when it comes off the first piece. */
    @Test
    void aCrashCountsItsWrecksFromStepToStep() {
        EngineRegion region = bars(RegionConfig.STANDARD.withWrecks(3, 1), StepInput.NONE, 30);
        assertEquals(1, count(cut(region, TWO, 25, StepInput.NONE), Change.Split.class));
        StepResult second = cut(region, TWO, 15, StepInput.NONE);
        assertEquals(1, count(second, Change.Debris.class), second.changes()::toString);
        assertEquals(0, count(second, Change.Split.class));
        assertEquals(1, count(cut(region, ONE, 20, StepInput.NONE), Change.Debris.class));
        // Nothing breaks for a second. What comes off after that has nothing to do with the crash.
        Small.run(region, StepInput.NONE, 61);
        assertEquals(1, count(cut(region, ONE, 10, StepInput.NONE), Change.Split.class));
    }
}
