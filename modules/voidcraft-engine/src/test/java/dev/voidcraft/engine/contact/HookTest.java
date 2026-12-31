package dev.voidcraft.engine.contact;

import static dev.voidcraft.engine.contact.Small.ARMOR;
import static dev.voidcraft.engine.contact.Small.ONE;
import static dev.voidcraft.engine.contact.Small.PLATE;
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
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.force.ForceFrame;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.lab.LabGround;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.Turn;
import dev.voidcraft.engine.rule.BodyPair;
import dev.voidcraft.engine.rule.BreakRule;
import dev.voidcraft.engine.rule.PairRule;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Torn hulls hold each other. Where one hull has worn a block of another away the two are hooked, and the hook pulls
 * back with the shear strength of the softer block while they move apart there: 180 kN for a square metre of plating.
 * It lets go after the tear work of that block, 1.6 MJ, or when the place has come out as far as it went in.
 */
class HookTest {

    /** What a square metre of plating holds with, in newtons, and what it takes to tear a block of it out. */
    private static final double HOLD = 180_000;
    private static final double TEAR = 1_600_000;
    /** The share of the energy at stake that may be missing; it is what the judge allows a whole crash. */
    private static final double SMALL = 0.01;

    /** Pulls the two apart along the line of flight, each with this force, for some steps. */
    private static List<StepResult> pull(EngineRegion region, double newtons, StepInput rules, int steps) {
        List<StepResult> results = new ArrayList<>();
        for (int step = 0; step < steps; step++) {
            long number = region.view().step() + 1;
            List<ForceFrame> frames = List.of(ForceFrame.of(ONE, number, new WorldVector(0, 0, -newtons)),
                    ForceFrame.of(TWO, number, new WorldVector(0, 0, newtons)));
            results.add(region.step(new StepInput(frames, rules.rules(), List.of(), rules.nobodyNear(),
                    rules.keepAwake())));
        }
        return results;
    }

    private static double torn(List<StepResult> results) {
        return results.stream().flatMap(result -> result.groups().stream())
                .mapToDouble(group -> group.ledger().spent(EnergyLine.TEARING)).sum();
    }

    /** Nothing is missing in any step, beyond these joules and newton seconds. */
    private static void closes(List<StepResult> results, double joules, double newtonSeconds) {
        for (StepResult result : results) {
            for (ContactGroup group : result.groups()) {
                assertEquals(0, group.ledger().energyResidual(), joules, "step " + result.step());
                assertEquals(0, group.ledger().momentumResidual().length(), newtonSeconds,
                        "step " + result.step());
                assertEquals(0, group.ledger().unpaidDamage(), joules, "step " + result.step());
            }
        }
    }

    private static double apart(EngineRegion region) {
        return region.view().body(TWO).motion().pivot().z() - region.view().body(ONE).motion().pivot().z();
    }

    private static double parting(EngineRegion region) {
        return Small.speed(region, TWO) - Small.speed(region, ONE);
    }

    /**
     * One plate of a tonne flies into another at 60 m/s. The 0.9 MJ they have against each other crush 0.225 of one of
     * them, so the place is 0.225 of a block deep.
     */
    private static EngineRegion plates(StepInput rules) {
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 1, 1, 1), at(0, 0, -1.2, 60));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 1, 1, 1), at(0, 0, 0, 0));
        List<StepResult> results = Small.run(region, rules, 30);
        assertEquals(0.225, Small.worn(results, ONE) + Small.worn(results, TWO), 0.005);
        assertEquals(0, parting(region), 0.01);
        return region;
    }

    private static StepResult kick(EngineRegion region, double across, WorldVector first, WorldVector second) {
        List<ForceFrame> frames = List.of(
                new ForceFrame(ONE, 31, WorldVector.ZERO, WorldVector.ZERO, new WorldVector(-across, 0, 0), first),
                new ForceFrame(TWO, 31, WorldVector.ZERO, WorldVector.ZERO, new WorldVector(across, 0, 0), second));
        StepInput free = StepInput.NONE;
        return region.step(new StepInput(frames, free.rules(), List.of(), free.nobodyNear(), free.keepAwake()));
    }

    @Test
    void twoPlatesTurningTogetherDoNotPullOutOfEachOther() {
        EngineRegion region = plates(StepInput.NONE);
        double distance = apart(region);
        // The pair turns at 6 rad/s about its centre. This needs 500 * 36 * distance N
        // of centripetal force, less than a tenth of the grip of their square metre.
        WorldVector twist = new WorldVector(0, 1000, 0);
        List<StepResult> results = new ArrayList<>();
        results.add(kick(region, 3000 * distance, twist, twist));
        results.addAll(Small.run(region, StepInput.NONE, 119));
        ModelPoint centre = new ModelPoint(0.5, 0.5, 0.5);
        assertEquals(distance, region.view().body(ONE).motion().toRegion(centre)
                .distanceTo(region.view().body(TWO).motion().toRegion(centre)), 0.005);
        assertEquals(0, torn(results), 1);
        closes(results, 1, 0.1);
    }

    @Test
    void theEdgesOfHookedPlatesResistTwistEvenWhenTheirCentresStayStill() {
        EngineRegion region = plates(StepInput.NONE);
        // One tonne times 1/6 square metres per plate. Equal opposite twists give each
        // plate 1 rad/s about the face normal. Their combined energy is 166.67 J.
        WorldVector twist = new WorldVector(0, 0, 1000.0 / 6);
        List<StepResult> results = new ArrayList<>();
        results.add(kick(region, 0, twist, twist.scaled(-1)));
        results.addAll(Small.run(region, StepInput.NONE, 5));
        double one = region.view().body(ONE).motion().spin().z();
        double other = region.view().body(TWO).motion().spin().z();
        assertEquals(0, one + other, 1e-6);
        assertEquals(0, one - other, 0.01);
        assertEquals(1000.0 / 6, torn(results), 1);
        closes(results, 1, 0.1);
    }

    @Test
    void aHookWithEnoughTravelToStopTwoPlatesDoesNotReleaseThem() {
        EngineRegion region = plates(StepInput.NONE);
        double before = apart(region);
        // Two 1 t plates, 500 kg reduced mass. 38.75 kJ takes 0.2153 m at 180 kN,
        // less than the 0.225 m bite. Neither plate should escape during the last part.
        double impulse = 6225;
        List<ForceFrame> frames = List.of(
                new ForceFrame(ONE, 31, WorldVector.ZERO, WorldVector.ZERO,
                        new WorldVector(0, 0, -impulse), WorldVector.ZERO),
                new ForceFrame(TWO, 31, WorldVector.ZERO, WorldVector.ZERO,
                        new WorldVector(0, 0, impulse), WorldVector.ZERO));
        StepInput free = StepInput.NONE;
        List<StepResult> results = new ArrayList<>();
        results.add(region.step(new StepInput(frames, free.rules(), List.of(), free.nobodyNear(), free.keepAwake())));
        results.addAll(Small.run(region, free, 5));
        double energy = impulse * impulse / 1000;
        assertEquals(0, parting(region), 0.01);
        assertEquals(energy, torn(results), 10);
        assertEquals(before + energy / HOLD, apart(region), 0.005);
        closes(results, 1, 0.1);
    }

    @Test
    void platesPulledWithLessThanTheHoldStay() {
        EngineRegion region = plates(StepInput.NONE);
        double before = apart(region);
        List<StepResult> results = pull(region, 0.8 * HOLD, StepInput.NONE, 120);
        assertEquals(before, apart(region), 0.01);
        assertEquals(0, parting(region), 0.01);
        assertEquals(0, Small.lost(results, ONE) + Small.lost(results, TWO));
        assertEquals(0, torn(results), 0.01 * HOLD * 0.225);
        closes(results, 1, 0.1);
    }

    /** 180 kN through 0.225 of a block is 40.5 kJ, a hundredth of what it takes to crush the plate. */
    @Test
    void platesPulledWithMoreComeApartWhenThePlaceIsOut() {
        EngineRegion region = plates(StepInput.NONE);
        double before = apart(region);
        List<StepResult> results = pull(region, HOLD + 20_000, StepInput.NONE, 60);
        assertEquals(HOLD * 0.225, torn(results), 0.05 * HOLD * 0.225);
        // Of the two pulls 2 x 20 kN are left while the hook holds, and all of 2 x 200 kN after it. It holds for
        // 0.225 blocks at 40 m/s2, which takes 0.106 s and leaves 4.24 m/s.
        double free = 1.0 - Math.sqrt(2 * 0.225 / 40);
        assertEquals(4.24 + 400 * free, parting(region), 0.02 * 400);
        assertEquals(before + 0.225 + 4.24 * free + 200 * free * free, apart(region), 0.04 * 200);
        assertTrue(Small.worn(results, ONE) + Small.worn(results, TWO) > 0.225 + 0.9 * HOLD * 0.225 / 4e6,
                "the softer plate is not worn by it");
        closes(results, 1, 0.1);
    }

    /**
     * A bar of armor goes more than nine blocks deep into a row of plates. 180 kN over nine blocks would be more than
     * the 1.6 MJ it takes to tear a plate out, so here the work comes first.
     */
    @Test
    void whatIsDeepComesOutAfterTheTearWork() {
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.HULL, box(ARMOR, 1, 1, 20), at(0, 0, -20.2, 100));
        Small.add(region, TWO, BodyKind.FIXED, box(PLATE, 1, 1, 40), at(0, 0, 0, 0));
        List<StepResult> crash = Small.run(region, StepInput.NONE, 60);
        double deep = 20 + region.view().body(ONE).motion().pivot().z();
        assertTrue(deep > 1.2 * TEAR / HOLD && deep < 35, "she is " + deep + " deep");
        assertEquals(0, torn(crash), 1);
        List<StepResult> results = pull(region, 2 * HOLD, StepInput.NONE, 240);
        assertEquals(TEAR, torn(results), 0.03 * TEAR);
        // Until then she has moved 8.9 blocks, and is still deep in the hole.
        assertTrue(region.view().body(ONE).motion().pivot().z() < -20, "she did not come out");
        closes(results, 100, 1);
    }

    /**
     * A cube of eight plates hits a wall of armor flat at 50 m/s. Its 10 MJ crush four square metres by 0.625. Then it
     * is set spinning at 9 rad/s about an axis along the wall, which is 216 kJ. As it turns over one edge that would
     * lift it off the wall at more than 3 m/s. But the four square metres hold it with 0.72 MN, and a third of a block
     * of that is all its spin has: it stops while its far edge is still hooked.
     */
    @Test
    void aSpinningBoxDoesNotLeverItselfOff() {
        for (int order = 0; order < 2; order++) {
            BodyId box = order == 0 ? ONE : TWO;
            EngineRegion region = Small.region(GroundSource.space());
            for (BodyId id : List.of(ONE, TWO)) {
                if (id.equals(box)) {
                    Small.add(region, id, BodyKind.HULL, box(PLATE, 2, 2, 2), at(0, 0, -2.2, 50));
                } else {
                    Small.add(region, id, BodyKind.FIXED, box(ARMOR, 10, 10, 2), at(-4, -4, 0, 0));
                }
            }
            Small.run(region, StepInput.NONE, 30);
            assertEquals(0, region.view().body(box).motion().velocity().length(), 0.01);
            // 8 t in a cube of two blocks: a sixth of 8,000 x 4 is 5,333 kg m2.
            region.step(StepInput.of(new ForceFrame(box, 31, WorldVector.ZERO, WorldVector.ZERO, WorldVector.ZERO,
                    new WorldVector(0, 9 * 5333, 0))));
            double fastest = 0;
            for (int step = 0; step < 240; step++) {
                region.step(StepInput.NONE);
                fastest = Math.max(fastest, -Small.speed(region, box));
            }
            assertTrue(fastest <= 0.05 * 50, "it came off at " + fastest);
            assertEquals(0, region.view().body(box).motion().velocity().length(), 0.05);
            assertEquals(0, region.view().body(box).motion().spin().length(), 0.05);
        }
    }

    /** Four tonnes against four at 2 m/s need 240 kN to stop in one step, and plating bears 750 without a mark. */
    @Test
    void withoutWearNothingHooks() {
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 1, 1, 4), at(0, 0, -4.05, 2));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 1, 1, 4), at(0, 0, 0, 0));
        List<StepResult> results = Small.run(region, StepInput.NONE, 30);
        assertEquals(0, Small.worn(results, ONE) + Small.worn(results, TWO));
        assertEquals(0, parting(region), 0.01);
        results = pull(region, 1000, StepInput.NONE, 60);
        assertEquals(0.5, parting(region), 0.02);
        assertEquals(0, torn(results));
    }

    private enum Never {
        ONE_HOLDS(new PairRule(BreakRule.HOLDS, BreakRule.BREAKS, false)),
        TWO_HOLDS(new PairRule(BreakRule.BREAKS, BreakRule.HOLDS, false)),
        NO_SHIELD_CONTACT(new PairRule(BreakRule.BREAKS, BreakRule.BREAKS, true));

        private final PairRule rule;

        Never(PairRule rule) {
            this.rule = rule;
        }
    }

    @ParameterizedTest
    @EnumSource(Never.class)
    void theseNeverHook(Never never) {
        StepInput rules = Small.rules(Map.of(), Map.of(BodyPair.of(ONE, TWO), never.rule));
        EngineRegion region = plates(rules);
        List<StepResult> results = pull(region, 1000, rules, 60);
        assertEquals(2, parting(region), 0.05);
        assertEquals(0, torn(results));
    }

    @Test
    void naturalGroundNeverHooks() {
        for (LabGround ground : List.of(LabGround.rock(Small.TABLE), LabGround.soil(Small.TABLE))) {
            EngineRegion region = Small.region(ground);
            Small.add(region, ONE, BodyKind.HULL, box(PLATE, 1, 1, 1), new BodyMotion(new WorldPoint(0, 0.2, 0),
                    Rotation.IDENTITY, new WorldVector(0, -60, 0), WorldVector.ZERO));
            List<StepResult> results = Small.run(region, StepInput.NONE, 60);
            assertTrue(results.stream().anyMatch(result -> !result.changes().isEmpty()), "nothing was worn");
            assertEquals(0, region.view().body(ONE).motion().velocity().y(), 0.01);
            for (int step = 0; step < 60; step++) {
                results.add(region.step(StepInput.of(ForceFrame.of(ONE, region.view().step() + 1,
                        new WorldVector(0, 1000, 0)))));
            }
            assertEquals(1, region.view().body(ONE).motion().velocity().y(), 0.05);
            assertEquals(0, torn(results));
        }
    }

    private static LabHull any(Random random) {
        return box(random.nextInt(4) == 0 ? ARMOR : PLATE, 1 + random.nextInt(4), 1 + random.nextInt(4),
                1 + random.nextInt(6));
    }

    private static BodyMotion turned(Random random, LabHull hull, double z, double speed) {
        Rotation turn = Turn.about(random.nextGaussian(), random.nextGaussian(), random.nextGaussian(),
                360 * random.nextDouble());
        WorldVector spin = new WorldVector(random.nextGaussian(), random.nextGaussian(), random.nextGaussian());
        return new BodyMotion(new WorldPoint(random.nextGaussian(), random.nextGaussian(), z), turn,
                new WorldVector(0, 0, speed), spin.scaled(3));
    }

    /**
     * Whatever way two boxes hit, and however they turn: the motion of the two never has more energy after a step than
     * before it, and every joule and newton second is accounted for. Both orders give the same bits.
     */
    @ParameterizedTest
    @ValueSource(doubles = {25, 60})
    void aHookNeverMakesSpeed(double speed) {
        for (int seed = 1; seed <= 60; seed++) {
            BodyMotion[][] ends = new BodyMotion[2][];
            for (int order = 0; order < 2; order++) {
                Random random = new Random(seed);
                EngineRegion region = Small.region(GroundSource.space());
                LabHull one = any(random);
                LabHull other = any(random);
                BodyMotion flying = turned(random, one, -12, speed);
                BodyMotion waiting = turned(random, other, 0, 0);
                boolean first = order == 0;
                Small.add(region, ONE, BodyKind.HULL, first ? one : other, first ? flying : waiting);
                Small.add(region, TWO, BodyKind.HULL, first ? other : one, first ? waiting : flying);
                List<StepResult> results = Small.run(region, StepInput.NONE, 180);
                double stake = results.stream().flatMap(result -> result.groups().stream())
                        .mapToDouble(group -> group.ledger().motionBefore()).findFirst().orElse(1);
                closes(results, SMALL * stake, SMALL * stake / speed);
                for (StepResult result : results) {
                    for (ContactGroup group : result.groups()) {
                        double before = group.ledger().motionBefore();
                        assertTrue(group.ledger().motionAfter() <= before + 0.1 * SMALL * stake, "seed " + seed
                                + " step " + result.step() + ": " + before + " J became "
                                + group.ledger().motionAfter());
                    }
                }
                ends[order] = new BodyMotion[] {motion(region, order == 0 ? ONE : TWO),
                    motion(region, order == 0 ? TWO : ONE)};
            }
            assertEquals(List.of(ends[0]), List.of(ends[1]), "seed " + seed + ": the same bits in both orders");
        }
    }

    private static BodyMotion motion(EngineRegion region, BodyId id) {
        return region.view().bodies().containsKey(id) ? region.view().body(id).motion() : null;
    }

    /** Both orders of two plates that are pulled apart give the same bits, in every step. */
    @Test
    void bothOrdersPullAlike() {
        List<BodyMotion> first = pulled(ONE, TWO);
        assertEquals(first, pulled(TWO, ONE));
    }

    private static List<BodyMotion> pulled(BodyId rammer, BodyId other) {
        EngineRegion region = Small.region(GroundSource.space());
        for (BodyId id : List.of(ONE, TWO)) {
            boolean rams = id.equals(rammer);
            Small.add(region, id, BodyKind.HULL, rams ? box(PLATE, 2, 3, 4) : box(PLATE, 3, 2, 4),
                    rams ? at(0.3, 0.4, -4.2, 60) : at(0, 0, 0, 0));
        }
        List<BodyMotion> motions = new ArrayList<>();
        for (int step = 1; step <= 120; step++) {
            StepInput input = step < 20 ? StepInput.NONE : new StepInput(List.of(
                    ForceFrame.of(rammer, step, new WorldVector(0, 0, -20 * HOLD)),
                    ForceFrame.of(other, step, new WorldVector(0, 0, 20 * HOLD))), StepInput.NONE.rules(), List.of(),
                    StepInput.NONE.nobodyNear(), StepInput.NONE.keepAwake());
            region.step(input);
            motions.add(region.view().body(rammer).motion());
            motions.add(region.view().body(other).motion());
        }
        return motions;
    }
}
