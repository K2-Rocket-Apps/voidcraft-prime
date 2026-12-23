package dev.voidcraft.engine.contact;

import static dev.voidcraft.engine.contact.Small.ARMOR;
import static dev.voidcraft.engine.contact.Small.ONE;
import static dev.voidcraft.engine.contact.Small.at;
import static dev.voidcraft.engine.contact.Small.box;
import static dev.voidcraft.engine.contact.Small.clean;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.lab.CrashRun;
import dev.voidcraft.engine.lab.LabBody;
import dev.voidcraft.engine.lab.LabGround;
import dev.voidcraft.engine.lab.Meeting;
import dev.voidcraft.engine.lab.Scene;
import dev.voidcraft.engine.rule.BreakRule;
import dev.voidcraft.engine.rule.BreakRules;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** Ground that breaks has weight, and the ship that breaks it pays for that in the same step. */
class BrokenGroundTest {

    private static final WorldVector DOWN = new WorldVector(0, -1, 0);

    /**
     * 24 t on four square metres at 40 m/s, with nothing pulling. Soil holds 1.2 MN, and 1.2 MN more for each block
     * that is packed already. Each block of depth is 5 t that has to come along. Half the square of her speed is 800 at
     * the top, 486 after one block, 239 after two, 35 after three, and the fourth takes that in 0.17 of a block: 3.17
     * blocks, however she lies across the blocks of the ground.
     */
    @Test
    void soilIsCrushedAndCarriedAlong() {
        LabGround soil = LabGround.soil(Small.TABLE);
        BodyMotion motion = at(0.3, 0.4, 0.2, 0).moving(DOWN.scaled(40));
        Scene scene = new Scene("a box of armor into soil", Small.TABLE, RegionConfig.STANDARD,
                List.of(LabBody.ship("box", box(ARMOR, 2, 6, 2), motion)),
                List.of(new Meeting("box", Optional.empty(), DOWN)), soil, soil.top(), List.of(), 300);
        CrashRun run = clean(scene);
        assertEquals(3.17, run.report().meeting().depth(), 0.4, run.report()::text);
        assertEquals(0, run.report().blocksLost(), run.report()::text);
    }

    @Test
    void groundThatIsPushedInSaysSo() {
        EngineRegion region = Small.region(LabGround.soil(Small.TABLE));
        // 4 t at 17 m/s on four blocks that hold 1.2 MN, and 5 t a block of depth to bring along: she stops after
        // 0.4 x ln(1 + 5 x 289 / 1200) = 0.316 of a block.
        Small.add(region, ONE, BodyKind.HULL, box(ARMOR, 2, 1, 2), new BodyMotion(new WorldPoint(0, 0.1, 0),
                Rotation.IDENTITY, DOWN.scaled(17), WorldVector.ZERO));
        List<StepResult> results = Small.run(region, StepInput.NONE, 60);
        Map<BlockCell, Double> wear = new HashMap<>();
        results.stream().flatMap(result -> result.changes().stream()).forEach(change -> {
            if (change instanceof Change.GroundDamaged worn) {
                assertEquals(ONE, worn.by());
                wear.put(worn.cell(), worn.wear());
                assertTrue(worn.depth().quarters() > 0, "it is pushed in and does not say how far");
            }
        });
        assertEquals(4, wear.size());
        wear.values().forEach(worn -> assertEquals(0.316, worn, 0.05));
        assertTrue(results.get(59).groups().stream().allMatch(group -> group.ground().packed().size() == 4));
    }

    @Test
    void aGroundCellThatHoldsIsNotBroken() {
        EngineRegion region = Small.region(LabGround.soil(Small.TABLE));
        Small.add(region, ONE, BodyKind.HULL, box(ARMOR, 1, 3, 1), new BodyMotion(new WorldPoint(0, 0.1, 0),
                Rotation.IDENTITY, DOWN.scaled(20), WorldVector.ZERO));
        StepInput rules = new StepInput(List.of(), new BreakRules(new TreeMap<>(), new TreeMap<>(),
                Map.of(new BlockCell(0, -1, 0), BreakRule.HOLDS)), List.of(), Set.of(), new TreeMap<>());
        List<StepResult> results = Small.run(region, rules, 60);
        assertEquals(0, results.stream().flatMap(result -> result.changes().stream())
                .filter(change -> change instanceof Change.GroundLost).count());
        assertEquals(0, region.view().body(ONE).motion().pivot().y(), 0.25);
        assertEquals(0, region.view().body(ONE).motion().velocity().length(), 0.05 * 20);
    }

    @Test
    void whatTheGroundTookIsInTheLedger() {
        EngineRegion region = Small.region(LabGround.rock(Small.TABLE));
        Small.add(region, ONE, BodyKind.HULL, box(ARMOR, 1, 9, 1), new BodyMotion(new WorldPoint(0, 0.1, 0),
                Rotation.IDENTITY, DOWN.scaled(70), WorldVector.ZERO));
        List<StepLedger> ledgers = Small.run(region, StepInput.NONE, 60).stream()
                .flatMap(result -> result.groups().stream()).map(ContactGroup::ledger).toList();
        double broken = ledgers.stream().mapToDouble(ledger -> ledger.spent(EnergyLine.BROKEN_GROUND)).sum();
        double crushed = ledgers.stream().mapToDouble(ledger -> ledger.spent(EnergyLine.CRUSHING)).sum();
        // 22 MJ: rock holds 8 MJ a block and weighs 2.5 t, so each broken block costs the 9 t a quarter of her speed.
        assertTrue(broken > 3e6, "the broken rock took " + broken);
        assertEquals(0.5 * 9_000 * 70 * 70, broken + crushed, 0.03 * 0.5 * 9_000 * 70 * 70);
        WorldVector away = ledgers.stream().map(StepLedger::momentumAway).reduce(WorldVector.ZERO, WorldVector::plus);
        assertEquals(-9_000 * 70, away.y(), 0.01 * 9_000 * 70);
    }
}
