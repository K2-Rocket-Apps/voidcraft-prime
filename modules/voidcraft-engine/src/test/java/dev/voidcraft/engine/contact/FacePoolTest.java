package dev.voidcraft.engine.contact;

import static dev.voidcraft.engine.contact.Small.ARMOR;
import static dev.voidcraft.engine.contact.Small.ONE;
import static dev.voidcraft.engine.contact.Small.PLATE;
import static dev.voidcraft.engine.contact.Small.THREE;
import static dev.voidcraft.engine.contact.Small.TWO;
import static dev.voidcraft.engine.contact.Small.at;
import static dev.voidcraft.engine.contact.Small.box;
import static dev.voidcraft.engine.contact.Small.lost;
import static dev.voidcraft.engine.contact.Small.region;
import static dev.voidcraft.engine.contact.Small.speed;
import static dev.voidcraft.engine.contact.Small.worn;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.TickResult;
import dev.voidcraft.engine.body.Activity;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.force.ForceFrame;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.rule.BodyPair;
import dev.voidcraft.engine.rule.BreakRule;
import dev.voidcraft.engine.rule.BreakRules;
import dev.voidcraft.engine.rule.PairRule;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * A shield is a box around a ship. A face of it holds everybody out for as long as it can pay. The ship is 10 x 10 x 10
 * plates, 1,000 t, with her shield three blocks away on all sides; the one that comes at her is a cube of armour, 27 t.
 */
class FacePoolTest {

    private static final double PLENTY = 5e6;
    /** What the two have against each other at 10 m/s: half of 27 t x 1,000 t / 1,027 t, times 100. */
    private static final double AT_STAKE = 0.5 * 27e3 / 1.027 * 100.0;

    /** A caller that knows what is left in each face, gives it to every step and takes off what was spent. */
    private static final class Ship {

        final EngineRegion region;
        final Map<PatchKind, Map<BlockFacing, Double>> left = new EnumMap<>(PatchKind.class);
        final Map<PatchKind, Double> spent = new EnumMap<>(PatchKind.class);
        final List<StepResult> results = new ArrayList<>();
        BreakRules rules = BreakRules.ALL_BREAK;
        Set<BodyId> nobodyNear = Set.of();

        Ship(BodyMotion comes, double shield) {
            this(ONE, TWO, comes, shield);
        }

        Ship(BodyId intruder, BodyId ship, BodyMotion comes, double shield) {
            region = region(GroundSource.space());
            Small.add(region, intruder, BodyKind.HULL, box(ARMOR, 3, 3, 3), comes);
            Small.add(region, ship, BodyKind.HULL, box(PLATE, 10, 10, 10), at(0, 0, 0, 0));
            give(PatchKind.SHIELD, shield);
        }

        void give(PatchKind kind, double joules) {
            Map<BlockFacing, Double> faces = new EnumMap<>(BlockFacing.class);
            for (BlockFacing face : BlockFacing.values()) {
                faces.put(face, joules);
            }
            left.put(kind, faces);
        }

        StepResult step(ForceFrame... frames) {
            List<FacePool> pools = new ArrayList<>();
            left.forEach((kind, faces) -> {
                double size = kind == PatchKind.SHIELD ? 3.0 : 0.5;
                pools.add(new FacePool(TWO, kind, new ModelPoint(-size, -size, -size),
                        new ModelPoint(10 + size, 10 + size, 10 + size), faces));
            });
            StepResult result = region.step(new StepInput(List.of(frames), rules, pools, nobodyNear,
                    new TreeMap<>()));
            for (FaceSpent face : result.faces()) {
                assertEquals(TWO, face.body());
                face.joules().forEach((facing, joules) -> {
                    double rest = left.get(face.kind()).get(facing) - joules;
                    assertTrue(joules >= 0.0 && rest >= 0.0, () -> facing + " spent " + joules + ", left " + rest);
                    left.get(face.kind()).put(facing, rest);
                    spent.merge(face.kind(), joules, Double::sum);
                });
            }
            results.add(result);
            return result;
        }

        Ship run(int steps) {
            for (int step = 0; step < steps; step++) {
                step();
            }
            return this;
        }

        double spent(PatchKind kind) {
            return spent.getOrDefault(kind, 0.0);
        }

        double line(EnergyLine line) {
            return results.stream().flatMap(result -> result.groups().stream())
                    .mapToDouble(group -> group.ledger().spent(line)).sum();
        }

        WorldVector spin(BodyId body) {
            return region.view().body(body).motion().spin();
        }
    }

    @Test
    void aHitInTheMiddleIsHeldAndTurnsNobody() {
        Ship ship = new Ship(at(3.5, 3.5, -6.2, 10), PLENTY).run(30);
        double together = 270.0 / 1027.0;
        assertEquals(together, speed(ship.region, ONE), 1e-3);
        assertEquals(together, speed(ship.region, TWO), 1e-3);
        assertEquals(0.0, ship.spin(ONE).length(), 1e-9);
        assertEquals(0.0, ship.spin(TWO).length(), 1e-9);
        assertEquals(AT_STAKE, ship.spent(PatchKind.SHIELD), 1e-3 * AT_STAKE);
        assertEquals(PLENTY - ship.spent(PatchKind.SHIELD), ship.left.get(PatchKind.SHIELD).get(BlockFacing.NORTH),
                1e-3);
        assertEquals(ship.spent(PatchKind.SHIELD), ship.line(EnergyLine.SHIELD), 1e-3);
        assertEquals(0, lost(ship.results, ONE) + lost(ship.results, TWO));
        assertEquals(0.0, worn(ship.results, ONE) + worn(ship.results, TWO));
        assertTrue(ship.results.stream().flatMap(result -> result.groups().stream())
                .flatMap(group -> group.patches().stream()).allMatch(patch -> patch.kind() == PatchKind.SHIELD));
        ship.results.stream().flatMap(result -> result.groups().stream()).forEach(group -> {
            assertEquals(0.0, group.ledger().energyResidual(), 1e-3);
            assertEquals(0.0, group.ledger().momentumResidual().length(), 1e-3);
        });
    }

    /** The push goes in 4 m beside her middle: v / (1/27 t + 1/1,000 t + 4 x 4 / I), and that times 4 over I. */
    @Test
    void aHitBesideTheMiddleTurnsHerAsTheHandSumSays() {
        Ship ship = new Ship(at(7.5, 3.5, -6.2, 10), PLENTY);
        double inertia = ship.region.view().body(TWO).mass().inertia().iyy();
        double push = 10.0 / (1 / 27e3 + 1 / 1e6 + 16.0 / inertia);
        ship.run(12);
        assertEquals(-4.0 * push / inertia, ship.spin(TWO).y(), 2e-3 * 4.0 * push / inertia);
        assertEquals(0.0, ship.spin(ONE).length(), 1e-3);
        assertEquals(0.5 * push * 10.0, ship.spent(PatchKind.SHIELD), 2e-3 * push * 5.0);
    }

    @Test
    void aFaceThatRunsOutLetsHerThroughWithWhatIsLeft() {
        Ship ship = new Ship(at(3.5, 3.5, -6.2, 10), 0.5e6).run(15);
        double left = 10.0 * Math.sqrt(1.0 - 0.5e6 / AT_STAKE);
        assertEquals(left, speed(ship.region, ONE) - speed(ship.region, TWO), 1e-3);
        assertEquals(0.5e6, ship.spent(PatchKind.SHIELD), 1.0);
        assertEquals(0.0, ship.left.get(PatchKind.SHIELD).get(BlockFacing.NORTH), 1e-6);
        ship.run(60);
        assertEquals(0.5e6, ship.line(EnergyLine.SHIELD), 1.0);
        assertEquals(AT_STAKE - 0.5e6, ship.line(EnergyLine.CRUSHING) + ship.line(EnergyLine.HEAT)
                + ship.line(EnergyLine.TEARING) + ship.line(EnergyLine.DEBRIS), 0.02 * AT_STAKE);
        assertTrue(worn(ship.results, TWO) > 0.0);
    }

    @Test
    void aFaceThatRanOutStaysAwayUntilNobodyIsInside() {
        Ship ship = new Ship(at(3.5, 3.5, -6.2, 10), 0.5e6);
        for (int step = 0; step < 60 && ship.left.get(PatchKind.SHIELD).get(BlockFacing.NORTH) > 0.0; step++) {
            ship.step();
        }
        assertEquals(0.5e6, ship.spent(PatchKind.SHIELD), 1.0);
        ship.give(PatchKind.SHIELD, PLENTY);
        ship.run(60);
        assertEquals(0.5e6, ship.spent(PatchKind.SHIELD), 1.0, "it holds nobody who is inside");
        // She backs out with 4 m/s, and after four seconds she gets 10 m/s the other way.
        ship.step(push(1, -4.0));
        ship.run(4 * 60);
        assertEquals(0.5e6, ship.spent(PatchKind.SHIELD), 1.0, "nor anybody who leaves");
        ship.step(push(2, 10.0));
        double closing = speed(ship.region, ONE) - speed(ship.region, TWO);
        assertTrue(closing > 5.0, () -> "she comes back with " + closing);
        double stake = 0.5 * closing * closing / (1.0 / kilograms(ship, ONE) + 1.0 / kilograms(ship, TWO));
        ship.run(3 * 60);
        assertEquals(stake, ship.spent(PatchKind.SHIELD) - 0.5e6, 0.02 * stake);
    }

    private static double kilograms(Ship ship, BodyId body) {
        return ship.region.view().body(body).mass().kilograms();
    }

    private static ForceFrame push(long number, double faster) {
        return new ForceFrame(ONE, number, WorldVector.ZERO, WorldVector.ZERO, new WorldVector(0, 0, 27e3 * faster),
                WorldVector.ZERO);
    }

    /** Somebody is inside when the shield goes up. It lets her be, and holds the next one out. */
    /** A wreck that coasts wakes before it is at a shield, and meets it as if it had never coasted. */
    @Test
    void aWreckThatCoastsMeetsAShield() {
        Ship awake = new Ship(at(3.5, 3.5, -40, 10), PLENTY).run(400);
        Ship coasts = new Ship(at(3.5, 3.5, -40, 10), PLENTY);
        coasts.nobodyNear = Set.of(ONE);
        coasts.run(30);
        assertEquals(Activity.COASTING, coasts.region.view().body(ONE).activity());
        coasts.run(370);
        assertTrue(awake.spent(PatchKind.SHIELD) > 1e6);
        assertEquals(awake.spent(PatchKind.SHIELD), coasts.spent(PatchKind.SHIELD), 1.0);
        assertEquals(awake.region.view().body(TWO).motion().velocity().z(),
                coasts.region.view().body(TWO).motion().velocity().z(), 1e-6);
    }

    @Test
    void aShieldThatGoesUpAroundSomebodyLetsHerBe() {
        Ship ship = new Ship(at(3.5, 3.5, -4.5, 1.0), PLENTY);
        Small.add(ship.region, THREE, BodyKind.HULL, box(ARMOR, 3, 3, 3), at(3.5, 13.2, 3.5, 0).moving(
                new WorldVector(0, -5, 0)));
        ship.run(60);
        assertEquals(0.0, PLENTY - ship.left.get(PatchKind.SHIELD).get(BlockFacing.NORTH));
        assertTrue(PLENTY - ship.left.get(PatchKind.SHIELD).get(BlockFacing.UP) > 0.3e6);
    }

    @Test
    void whoeverDocksPassesTheShield() {
        Ship ship = new Ship(at(3.5, 3.5, -6.2, 1.0), PLENTY);
        ship.rules = Small.rules(Map.of(), Map.of(new BodyPair(ONE, TWO), new PairRule(BreakRule.BREAKS,
                BreakRule.BREAKS, true))).rules();
        ship.run(5 * 60);
        assertEquals(0.0, ship.spent(PatchKind.SHIELD));
        assertEquals(27.0 / 1027.0, speed(ship.region, ONE), 1e-3, "the hull stopped her");
    }

    /** Polarized plating pays half a block before the blocks, after the shield and before the plates. */
    @Test
    void polarizedPlatingPaysNext() {
        Ship ship = new Ship(at(3.5, 3.5, -6.2, 10), 0.5e6);
        ship.give(PatchKind.POLARIZATION, 0.6e6);
        ship.run(120);
        assertEquals(0.5e6, ship.spent(PatchKind.SHIELD), 1.0);
        assertEquals(0.6e6, ship.spent(PatchKind.POLARIZATION), 1.0);
        assertEquals(0.6e6, ship.line(EnergyLine.POLARIZATION), 1.0);
        assertTrue(worn(ship.results, TWO) > 0.0);
    }

    /** 600 m/s is ten blocks a step. The shield is where it is all the same. */
    @Test
    void nobodyIsTooFastForIt() {
        Ship ship = new Ship(at(3.5, 3.5, -40, 600), 1e11).run(20);
        assertEquals(27.0 * 600.0 / 1027.0, speed(ship.region, ONE), 0.1);
        assertEquals(3600.0 * AT_STAKE, ship.spent(PatchKind.SHIELD), 1e-3 * 3600.0 * AT_STAKE);
        assertEquals(0, lost(ship.results, ONE) + lost(ship.results, TWO));
    }

    /** Two at once share what one face has. */
    @Test
    void twoWhoHitOneFaceShareIt() {
        Ship ship = new Ship(at(0.5, 3.5, -6.2, 10), 1.5e6);
        Small.add(ship.region, THREE, BodyKind.HULL, box(ARMOR, 3, 3, 3), at(6.5, 3.5, -6.2, 10));
        ship.run(15);
        assertEquals(1.5e6, ship.spent(PatchKind.SHIELD), 1.0);
        assertEquals(speed(ship.region, ONE), speed(ship.region, THREE), 1e-6);
        assertEquals(0.0, ship.spin(TWO).length(), 1e-6);
    }

    /**
     * She is rammed at 60 m/s where her shield is down, and pushed with her shield against a third ship all the while.
     * The crash is far too much work for a tick. However slow it goes, the shield spends the same to the last bit.
     */
    @Test
    void slowMotionLeavesTheSameJoules() {
        Slow free = new Slow(Long.MAX_VALUE / 4);
        assertEquals(1.0, free.factor);
        assertTrue(free.spent.getOrDefault(BlockFacing.SOUTH, 0.0) > 1e6, () -> "the shield spent " + free.spent);
        for (int factor : new int[] {28, 70}) {
            Slow slow = new Slow(Math.round(3.0 * free.work / (Slow.STEPS * factor)));
            assertEquals(factor, slow.factor, 0.1 * factor);
            assertEquals(free.spent, slow.spent);
            assertEquals(free.end, slow.end);
        }
    }

    /** A crash in ticks. The caller gives what is left once a tick. */
    private static final class Slow {

        static final int STEPS = 30;
        final Map<BlockFacing, Double> spent = new EnumMap<>(BlockFacing.class);
        final List<BodyMotion> end;
        final double factor;
        long work;

        Slow(long workPerTick) {
            RegionConfig like = RegionConfig.STANDARD;
            EngineRegion region = new EngineRegion(new RegionConfig(1, 3, like.forceFrameSteps(), 100_000, workPerTick,
                    Long.MAX_VALUE / 4, 1_000_000, 0), Small.TABLE, GroundSource.space(), List.of());
            Small.add(region, ONE, BodyKind.HULL, box(PLATE, 10, 10, 10), at(0, 0, -10.1, 60));
            Small.add(region, TWO, BodyKind.HULL, box(PLATE, 10, 10, 10), at(0, 0, 0, 0));
            Small.add(region, THREE, BodyKind.HULL, box(ARMOR, 3, 3, 3), at(3.5, 3.5, 13.05, -10));
            Map<BlockFacing, Double> left = new EnumMap<>(Map.of(BlockFacing.SOUTH, 1e9));
            int ticks = 0;
            while (region.view().body(TWO).finishedSteps() < STEPS) {
                TickResult tick = region.tick(new StepInput(List.of(), BreakRules.ALL_BREAK, List.of(new FacePool(TWO,
                        PatchKind.SHIELD, new ModelPoint(-3, -3, -3), new ModelPoint(13, 13, 13), left)), Set.of(),
                        new TreeMap<>()));
                ticks++;
                work += tick.work().stream().mapToLong(TickResult.GroupTick::solverWork).sum();
                tick.steps().forEach(step -> step.faces().forEach(face -> face.joules().forEach((facing, joules) -> {
                    left.merge(facing, -joules, Double::sum);
                    spent.merge(facing, joules, Double::sum);
                })));
            }
            factor = ticks * 3.0 / STEPS;
            end = List.of(ONE, TWO, THREE).stream().map(id -> region.view().body(id).motion()).toList();
        }
    }

    @Test
    void itMakesNoDifferenceWhoHasTheLowerNumber() {
        Ship one = new Ship(at(7.1, 2.2, -6.2, 10), 0.5e6);
        one.run(40);
        EngineRegion other = region(GroundSource.space());
        Small.add(other, ONE, BodyKind.HULL, box(PLATE, 10, 10, 10), at(0, 0, 0, 0));
        Small.add(other, TWO, BodyKind.HULL, box(ARMOR, 3, 3, 3), at(7.1, 2.2, -6.2, 10));
        Map<BlockFacing, Double> left = new EnumMap<>(Map.of(BlockFacing.NORTH, 0.5e6));
        for (int step = 0; step < 40; step++) {
            FacePool pool = new FacePool(ONE, PatchKind.SHIELD, new ModelPoint(-3, -3, -3), new ModelPoint(13, 13, 13),
                    left);
            other.step(new StepInput(List.of(), BreakRules.ALL_BREAK, List.of(pool), Set.of(), new TreeMap<>()))
                    .faces().forEach(face -> face.joules().forEach((facing, joules) -> left.merge(facing, -joules,
                            Double::sum)));
        }
        assertEquals(one.region.view().body(ONE).motion(), other.view().body(TWO).motion());
        assertEquals(one.region.view().body(TWO).motion(), other.view().body(ONE).motion());
        assertTrue(one.spent(PatchKind.SHIELD) > 0.4e6);
    }
}
