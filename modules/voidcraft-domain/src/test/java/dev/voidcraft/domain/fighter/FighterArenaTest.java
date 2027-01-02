package dev.voidcraft.domain.fighter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.fighter.FighterActivity;
import dev.voidcraft.model.fighter.FighterEvent;
import dev.voidcraft.model.fighter.FighterGuns;
import dev.voidcraft.model.fighter.FighterInput;
import dev.voidcraft.model.fighter.FighterMath;
import dev.voidcraft.model.fighter.FighterStyle;
import dev.voidcraft.model.fighter.RingCourse;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.SplittableRandom;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** The fighter arena: shots, drones, rings and, above all, that skill decides (ADR-0196). */
class FighterArenaTest {

    private static final WorldPoint MIDDLE = new WorldPoint(0, 128, 0);

    /** A scripted pilot at the Halcyon's own controls, as far behind the drones as a real client is. */
    private static final class Bot {
        private static final int LAG = 3;
        final FighterArena arena;
        final DronePilot hands;
        final List<DronePilot.Seen> seen = new ArrayList<>();
        final List<FighterEvent> all = new ArrayList<>();
        WorldPoint at = MIDDLE;
        long tick = 1_000;
        int target = -1;

        Bot(FighterStyle style, FighterActivity activity, DroneSkill skill, long seed) {
            arena = new FighterArena(MIDDLE, Rotation.IDENTITY, seed);
            arena.style(style);
            arena.activity(activity);
            hands = new DronePilot(skill.in(style.tuning()), new SplittableRandom(seed * 31 + 7));
        }

        void step() {
            FighterInput input = new FighterInput(arena.craft().attitude(), 0.5, 0, 0, 0, false, false, false, true,
                    false);
            List<FighterArena.Shot> shots = List.of();
            Optional<FighterArena.Drone> foe = arena.drones().stream().min((a, b) -> Double.compare(
                    a.at().distanceTo(at), b.at().distanceTo(at)));
            if (foe.isEmpty() || foe.orElseThrow().id() != target) {
                seen.clear();
                target = foe.map(FighterArena.Drone::id).orElse(-1);
            }
            if (foe.isPresent()) {
                FighterArena.Drone d = foe.orElseThrow();
                seen.add(new DronePilot.Seen(d.at(), d.craft().velocity(), d.craft().attitude()));
                DronePilot.Seen late = seen.get(Math.max(0, seen.size() - 1 - LAG));
                DronePilot.Orders orders = hands.think(at, arena.craft(), late, MIDDLE, FighterArena.RADIUS * 0.9);
                input = orders.input();
                long view = tick - LAG;
                shots = orders.shot().map(way -> List.of(new FighterArena.Shot(view, way))).orElse(List.of());
            }
            List<FighterEvent> events = arena.tick(tick++, at, arena.craft().velocity(), arena.craft().attitude(),
                    input, shots);
            all.addAll(events);
            if (events.stream().anyMatch(e -> e.kind() == FighterEvent.Kind.STRUCK)) {
                hands.struck();
            }
            at = at.plus(arena.craft().velocity().scaled(0.05));
        }

        Bot fly(int ticks) {
            for (int i = 0; i < ticks; i++) {
                step();
            }
            return this;
        }
    }

    /** Leads its shots with a steady hand, slows to turn, boosts to close and slips the shots that come. */
    private static final DroneSkill GOOD = pilot(1.1, true);
    /** Points straight at the drone at full throttle and holds the trigger. */
    private static final DroneSkill BAD = pilot(2.5, false);

    private static DroneSkill pilot(double wander, boolean skilled) {
        return new DroneSkill(FighterStyle.DOGFIGHT.tuning(), 1, 1, 200, wander, skilled, skilled, skilled, skilled,
                false, true, FighterGuns.SHOT_SPEED);
    }

    @ParameterizedTest
    @EnumSource(FighterStyle.class)
    @DisplayName("against the same veteran drone a good pilot clearly beats a bad one, in every style")
    void skillDecides(FighterStyle style) {
        int goodKills = 0;
        int goodDeaths = 0;
        int badKills = 0;
        int badDeaths = 0;
        for (long seed = 1; seed <= 12; seed++) {
            Bot good = new Bot(style, FighterActivity.VETERAN, GOOD, seed).fly(20 * 90);
            Bot bad = new Bot(style, FighterActivity.VETERAN, BAD, seed).fly(20 * 90);
            goodKills += good.arena.kills();
            goodDeaths += good.arena.deaths();
            badKills += bad.arena.kills();
            badDeaths += bad.arena.deaths();
        }
        String score = style + ": good " + goodKills + " kills, " + goodDeaths + " deaths; bad " + badKills
                + " kills, " + badDeaths + " deaths";
        System.out.println("FIGHTER SKILL " + score);
        assertTrue(goodKills >= 2 * Math.max(1, badKills), score);
        assertTrue(goodKills > goodDeaths, score);
    }

    @Test
    @DisplayName("the drones get harder: one and the same pilot kills fewer aces than rookies")
    void dronesGetHarder() {
        int[] kills = new int[3];
        FighterActivity[] duels = {FighterActivity.ROOKIE, FighterActivity.VETERAN, FighterActivity.ACE};
        for (int i = 0; i < 3; i++) {
            for (long seed = 1; seed <= 12; seed++) {
                kills[i] += new Bot(FighterStyle.DOGFIGHT, duels[i], DroneSkill.VETERAN, seed).fly(20 * 90)
                        .arena.kills();
            }
        }
        System.out.println("FIGHTER DRONES rookie/veteran/ace killed " + kills[0] + "/" + kills[1] + "/" + kills[2]);
        assertTrue(kills[0] > kills[1] && kills[1] > kills[2], kills[0] + " " + kills[1] + " " + kills[2]);
    }

    private static FighterArena withDrone(long[] tick) {
        FighterArena arena = new FighterArena(MIDDLE, Rotation.IDENTITY, 5);
        while (arena.drones().isEmpty()) {
            still(arena, tick, List.of());
        }
        for (int i = 0; i < 20; i++) {
            still(arena, tick, List.of());
        }
        return arena;
    }

    private static List<FighterEvent> still(FighterArena arena, long[] tick, List<FighterArena.Shot> shots) {
        return arena.tick(tick[0]++, MIDDLE, WorldVector.ZERO, arena.craft().attitude(),
                FighterInput.stop(FighterMath.pointedAt(arena.craft().attitude(), arena.drones().isEmpty()
                        ? new WorldVector(0, 0, 1) : arena.drones().get(0).at().minus(MIDDLE))), shots);
    }

    @Test
    @DisplayName("a shot aimed by the picture its pilot saw hits, however late that picture was")
    void shotHitsWhatWasSeen() {
        for (int late : new int[] {0, 4, 9}) {
            long[] tick = {100};
            FighterArena arena = withDrone(tick);
            FighterArena.Drone drone = arena.drones().get(0);
            List<WorldPoint> was = new ArrayList<>();
            List<WorldVector> went = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                was.add(drone.at());
                went.add(drone.craft().velocity());
                still(arena, tick, List.of());
            }
            WorldPoint at = was.get(was.size() - 1 - late);
            WorldVector way = FighterMath.lead(at.minus(MIDDLE), went.get(went.size() - 1 - late),
                    FighterGuns.SHOT_SPEED);
            // was[n-1] was read before the last tick, so it is the picture of the tick before it.
            double view = tick[0] - 2 - late;
            int before = arena.hits();
            still(arena, tick, List.of(new FighterArena.Shot(view, way)));
            for (int i = 0; i < FighterGuns.SHOT_TICKS; i++) {
                still(arena, tick, List.of());
            }
            assertEquals(before + 1, arena.hits(), "a shot " + late + " ticks late missed");
        }
    }

    @Test
    @DisplayName("a client cannot shoot behind itself or faster than the guns")
    void shotsAreChecked() {
        long[] tick = {100};
        FighterArena arena = withDrone(tick);
        List<FighterArena.Shot> flood = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            flood.add(new FighterArena.Shot(Double.NaN, new WorldVector(0, 1, 0)));
        }
        for (int i = 0; i < 20; i++) {
            still(arena, tick, flood);
        }
        assertTrue(arena.fired() <= 20 / FighterGuns.GAP_TICKS + 2, "fired " + arena.fired());
        FighterArena.Drone drone = arena.drones().get(0);
        WorldVector behind = drone.at().minus(MIDDLE).scaled(-1);
        int before = arena.hits();
        still(arena, tick, List.of(new FighterArena.Shot(tick[0], behind)));
        for (int i = 0; i < FighterGuns.SHOT_TICKS; i++) {
            still(arena, tick, List.of());
        }
        assertEquals(before, arena.hits());
    }

    @Test
    @DisplayName("flying the rings in order makes a lap and gives boost back")
    void ringCourse() {
        FighterArena arena = new FighterArena(MIDDLE, Rotation.IDENTITY, 1);
        List<RingCourse.Ring> rings = RingCourse.round(MIDDLE);
        long tick = 1;
        List<FighterEvent> all = new ArrayList<>();
        arena.craft().energy(10, false);
        for (int i = 0; i <= RingCourse.RINGS; i++) {
            RingCourse.Ring ring = rings.get(i % RingCourse.RINGS);
            for (int side : new int[] {-3, 3}) {
                all.addAll(arena.tick(tick++, ring.centre().plus(ring.facing().scaled(side)), WorldVector.ZERO,
                        Rotation.IDENTITY, FighterInput.stop(Rotation.IDENTITY), List.of()));
            }
        }
        assertEquals(13, all.stream().filter(e -> e.kind() == FighterEvent.Kind.RING).count());
        assertEquals(1, all.stream().filter(e -> e.kind() == FighterEvent.Kind.LAP).count());
        assertTrue(arena.bestLap() > 0);
        assertTrue(arena.craft().energy() > 90);
    }

    @Test
    @DisplayName("she cannot leave the arena: past its edge she is turned back")
    void fence() {
        FighterArena arena = new FighterArena(MIDDLE, Rotation.IDENTITY, 1);
        arena.style(FighterStyle.DOGFIGHT);
        WorldPoint at = MIDDLE;
        double furthest = 0;
        for (int i = 0; i < 1200; i++) {
            arena.tick(i, at, arena.craft().velocity(), arena.craft().attitude(), new FighterInput(Rotation.IDENTITY,
                    1, 1, 0, 0, true, false, false, true, false), List.of());
            at = at.plus(arena.craft().velocity().scaled(0.05));
            furthest = Math.max(furthest, at.distanceTo(MIDDLE));
        }
        assertTrue(furthest > FighterArena.RADIUS && furthest < FighterArena.RADIUS + 130, "got to " + furthest);
    }

    @Test
    @DisplayName("waves grow, and the same seed gives the same fight")
    void wavesAndSeeds() {
        Bot one = new Bot(FighterStyle.DOGFIGHT, FighterActivity.WAVES, GOOD, 9).fly(20 * 120);
        Bot two = new Bot(FighterStyle.DOGFIGHT, FighterActivity.WAVES, GOOD, 9).fly(20 * 120);
        assertEquals(one.at, two.at);
        assertEquals(one.arena.kills(), two.arena.kills());
        assertTrue(one.all.stream().anyMatch(e -> e.kind() == FighterEvent.Kind.WAVE && e.amount() >= 2));
    }
}
