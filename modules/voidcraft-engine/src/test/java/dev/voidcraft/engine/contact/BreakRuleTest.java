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
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.force.ForceFrame;
import dev.voidcraft.engine.force.Gravity;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.lab.LabGround;
import dev.voidcraft.engine.rule.BodyPair;
import dev.voidcraft.engine.rule.BreakRule;
import dev.voidcraft.engine.rule.ContactAnswer;
import dev.voidcraft.engine.rule.PairRule;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Who may break: a protected ship, the one that rams her, and the stranger who pushes her into something. */
class BreakRuleTest {

    private static final StepInput PROTECTED_TWO = Small.rules(Map.of(TWO, BreakRule.HOLDS_UNLESS_SHE_DROVE));

    private static List<ContactAnswer> answers(List<StepResult> results) {
        return results.stream().flatMap(result -> result.groups().stream()).flatMap(group -> group.patches().stream())
                .map(ContactPatch::answer).distinct().toList();
    }

    @Test
    void aProtectedShipLosesNothingAndTheRammerBreaks() {
        double[] ends = new double[2];
        for (int order = 0; order < 2; order++) {
            BodyId rammer = order == 0 ? ONE : TWO;
            BodyId safe = order == 0 ? TWO : ONE;
            EngineRegion region = Small.region(GroundSource.space());
            for (BodyId id : List.of(ONE, TWO)) {
                Small.add(region, id, BodyKind.HULL, box(PLATE, 3, 3, 10),
                        id.equals(rammer) ? at(0.3, 0, -10.4, 60) : at(0, 0, 0, 0));
            }
            var results = Small.run(region, Small.rules(Map.of(safe, BreakRule.HOLDS_UNLESS_SHE_DROVE)), 120);
            assertEquals(0, Small.lost(results, safe) + Small.worn(results, safe));
            assertTrue(Small.lost(results, rammer) >= 9, "the rammer lost " + Small.lost(results, rammer));
            // Nobody comes away faster than the rammer came, and they do not come apart.
            assertTrue(Small.speed(region, safe) < 40 && Small.speed(region, safe) > 20);
            assertEquals(Small.speed(region, safe), Small.speed(region, rammer), 0.05 * 60);
            assertEquals(new PairRule(order == 0 ? BreakRule.BREAKS : BreakRule.HOLDS,
                    order == 0 ? BreakRule.HOLDS : BreakRule.BREAKS, false), answers(results).get(0).rule());
            assertEquals(1, answers(results).size(), "one contact has one answer");
            assertEquals(order == 0 ? 1.0 : 0.0, answers(results).get(0).firstShare(), 1e-9);
            ends[order] = region.view().body(safe).motion().pivot().z();
        }
        assertEquals(ends[0], ends[1], "the same bits in both orders");
    }

    @Test
    void whatIsSaidOfAPairWinsOverWhatIsSaidOfABody() {
        EngineRegion region = Small.region(GroundSource.space());
        // 24 t against 24 t at 60 m/s is 21.6 MJ, and a layer of four plates takes 16.
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 2, 2, 6), at(0, 0, -6.4, 60));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 2, 2, 6), at(0, 0, 0, 0));
        var results = Small.run(region, Small.rules(Map.of(TWO, BreakRule.HOLDS), Map.of(BodyPair.of(ONE, TWO),
                new PairRule(BreakRule.HOLDS, BreakRule.BREAKS, false))), 60);
        assertEquals(0, Small.lost(results, ONE) + Small.worn(results, ONE));
        assertTrue(Small.lost(results, TWO) >= 4);
    }

    @Test
    void twoHullsThatBothHoldStopEachOtherAndNeverBounce() {
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 3, 3, 10), at(0.2, 0.4, -10.4, 60));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 3, 3, 10), at(0, 0, 0, 0));
        double fastestApart = 0;
        for (int step = 0; step < 60; step++) {
            StepResult result = region.step(Small.rules(Map.of(ONE, BreakRule.HOLDS, TWO, BreakRule.HOLDS)));
            assertEquals(0, result.changes().stream().filter(change -> !(change instanceof Change.Added)).count());
            fastestApart = Math.max(fastestApart, Small.speed(region, TWO) - Small.speed(region, ONE));
        }
        assertEquals(30, Small.speed(region, ONE), 1.5);
        assertTrue(fastestApart <= 0.05 * 60, "they came apart at " + fastestApart);
        assertTrue(region.view().body(ONE).motion().pivot().z() - region.view().body(TWO).motion().pivot().z()
                < -9.75, "they are in each other");
    }

    @Test
    void sheBreaksWhenSheFliesIntoSomethingHerself() {
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.FIXED, box(ARMOR, 5, 5, 2), at(-1, -1, 10.4, 0));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 3, 3, 10), at(0, 0, 0, 40));
        var results = Small.run(region, PROTECTED_TWO, 60);
        assertTrue(Small.lost(results, TWO) >= 9);
        assertEquals(1.0, answers(results).get(0).secondShare(), 1e-9);
    }

    /** A stranger rams a protected ship, and that throws her at something. */
    private static List<StepResult> pushedInto(BodyKind kind, StepInput rules) {
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 3, 3, 14), at(0, 0, -14.4, 60));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 3, 3, 6), at(0, 0, 0, 0));
        Small.add(region, THREE, kind, box(PLATE, 5, 5, 12), at(-1, -1, 14, 0));
        List<StepResult> results = Small.run(region, rules, 150);
        assertTrue(region.view().body(TWO).motion().pivot().z() > 7, "she never got there");
        return results;
    }

    @Test
    void aStrangerCannotBreakHerOnACliff() {
        var results = pushedInto(BodyKind.FIXED, PROTECTED_TWO);
        assertEquals(0, Small.lost(results, TWO) + Small.worn(results, TWO));
        assertTrue(Small.lost(results, THREE) + Small.worn(results, THREE) > 0.5, "the cliff took no harm");
        ContactAnswer cliff = answers(results).get(answers(results).size() - 1);
        assertEquals(0.0, cliff.firstShare(), 0.05, "she did not drive");
    }

    @Test
    void aStrangerCannotBreakHerOnAThirdShip() {
        var results = pushedInto(BodyKind.HULL, PROTECTED_TWO);
        assertEquals(0, Small.lost(results, TWO) + Small.worn(results, TWO));
        assertTrue(Small.lost(results, THREE) + Small.worn(results, THREE) > 0.5, "the third ship took no harm");
    }

    @Test
    void pushedOffALedgeSheStillHolds() {
        // She stands on a shelf 14 blocks over the rock and is pushed over its edge at a few metres a second.
        EngineRegion region = Small.region(LabGround.rock(Small.TABLE), Gravity.DOWN);
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 3, 3, 6), at(0, 14.0, -7, 12));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 3, 3, 4), at(0, 14.0, 0, 0));
        Small.add(region, THREE, BodyKind.FIXED, box(ARMOR, 5, 1, 13), at(-1, 13, -9, 0));
        var results = Small.run(region, PROTECTED_TWO, 420);
        assertTrue(region.view().body(TWO).motion().pivot().y() < 6, "she did not fall");
        assertEquals(0, Small.lost(results, TWO) + Small.worn(results, TWO));
    }

    @Test
    void aStrangerCannotBreakHerBySettingHerSpinning() {
        // He hits her bow from the side. She turns, and her stern swings into a wall beside it.
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 4, 3, 3),
                at(3.2, 0, 7, 0).moving(new WorldVector(-24, 0, 0)));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 3, 3, 10), at(0, 0, 0, 0));
        Small.add(region, THREE, BodyKind.FIXED, box(ARMOR, 2, 5, 6), at(3.1, -1, -3, 0));
        var results = Small.run(region, PROTECTED_TWO, 60);
        var wall = results.stream().flatMap(result -> result.groups().stream())
                .flatMap(group -> group.touches().stream())
                .filter(touch -> touch.contact().second().equals(Optional.of(THREE))).toList();
        assertTrue(!wall.isEmpty() && wall.get(0).closingSpeed() > 1, "her stern never got there: " + wall);
        assertEquals(0, Small.lost(results, TWO) + Small.worn(results, TWO));
        assertEquals(1, region.view().body(TWO).given().size());
        assertTrue(region.view().body(TWO).given().get(0).spin().length() > 0.1, "he gave her no spin");
    }

    @Test
    void pushedFirstAndThenFlownUnderHerOwnEnginesSheBreaks() {
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 3, 3, 4), at(0, 0, -4.4, 12));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 3, 3, 10), at(0, 0, 0, 0));
        Small.add(region, THREE, BodyKind.FIXED, box(ARMOR, 5, 5, 2), at(-1, -1, 60, 0));
        List<StepResult> results = new ArrayList<>();
        for (int step = 1; step <= 240; step++) {
            ForceFrame engines = ForceFrame.of(TWO, step, new WorldVector(0, 0, 90_000 * 20));
            results.add(region.step(new StepInput(List.of(engines), PROTECTED_TWO.rules(), List.of(),
                    PROTECTED_TWO.nobodyNear(), PROTECTED_TWO.keepAwake())));
        }
        assertTrue(Small.lost(results, TWO) >= 9, "she lost " + Small.lost(results, TWO));
    }

    @Test
    void whatOthersGaveHerIsGoneWhenSheIsStopped() {
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 3, 3, 4), at(0, 0, -4.4, 12));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 3, 3, 10), at(0, 0, 0, 0));
        Small.run(region, PROTECTED_TWO, 30);
        var given = region.view().body(TWO).given();
        assertEquals(1, given.size());
        assertEquals(ONE, given.get(0).from());
        assertEquals(Small.speed(region, TWO), given.get(0).velocity().z(), 1e-6);
        Small.add(region, THREE, BodyKind.FIXED, box(ARMOR, 5, 5, 2),
                at(-1, -1, region.view().body(TWO).motion().pivot().z() + 10.5, 0));
        Small.run(region, PROTECTED_TWO, 120);
        assertEquals(List.of(), region.view().body(TWO).given());
    }
}
