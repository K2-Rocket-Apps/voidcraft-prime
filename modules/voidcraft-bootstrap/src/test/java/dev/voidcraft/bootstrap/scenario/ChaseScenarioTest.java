package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.sensor.WarpScannerTypes;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.warp.ChaseBerths;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * ADR-0187's scenarios as the owner ordered them on 2026-12-29, after the Movie: the Kestrel goes to warp at factor 1
 * and is in warp 8 s, seen going, before the chasers go after her together at their higher factor; they come up on
 * her, break in one after another and fly beside her; 45 s after the last is in she drops out, they all come out beside
 * her, and the scenario is over. {@code chase-fly} gives the player the Endeavour's Helm against a Kestrel already in
 * warp, who goes one factor faster when he is half way. Each ship's drive is {@link WarpScenarioLegTest.Drive}.
 */
class ChaseScenarioTest {

    private static final long KESTREL = 900L;

    /** The Kestrel's drive and each chaser's, ordered as the scenario orders: "<ship> <order>". */
    private static class Chase implements WarpScenario.Orders {
        final Map<Long, WarpScenarioLegTest.Drive> drives = new LinkedHashMap<>();
        final Map<Long, List<String>> slipstreams = new HashMap<>();
        final Map<Long, Long> engagedOn = new HashMap<>();
        final Map<Long, Long> transitOn = new HashMap<>();
        final Map<Long, Long> abortOn = new HashMap<>();
        final Map<Long, Long> inOn = new HashMap<>();
        /**
         * The factor a ship's drive reports while she is in warp, 0 for her own: a kept or bubbled transit reports
         * another than the crew set, which is no order of theirs.
         */
        int factorInWarp;
        /** The chasers whose scanner never reads her. */
        final Set<Long> blind = new HashSet<>();
        /** The chasers whose every solve says she arrives too soon to be broken into: they never break in. */
        final Set<Long> outran = new HashSet<>();
        /** How long a chaser's scanner takes to read her field once it forms, ticks. */
        int readAfter = 20;
        /** Whether her field is read while she is in warp (her wake), as a supercapital scanner reads it. */
        boolean readsWake;
        private int formingFor;
        private final Map<Long, Integer> transitFor = new HashMap<>();
        /** Each ship's place on the lane, permille, and its factor. */
        final Map<Long, Double> along = new HashMap<>();
        final Map<Long, Integer> factor = new HashMap<>();
        final Map<Long, Long> slowSince = new HashMap<>();
        final List<String> navigation = new ArrayList<>();
        /** Whether he is at his Helm. */
        boolean atHelm = true;
        long now;

        Chase(int chasers) {
            drives.put(KESTREL, drive());
            for (int i = 0; i < chasers; i++) {
                drives.put(100L + i, drive());
            }
        }

        private static WarpScenarioLegTest.Drive drive() {
            WarpScenarioLegTest.Drive drive = new WarpScenarioLegTest.Drive(false);
            drive.transitFor = 20_000;
            return drive;
        }

        WarpScenarioLegTest.Drive kestrel() {
            return drives.get(KESTREL);
        }

        List<ShipKey> chasers() {
            return drives.keySet().stream().filter(k -> k != KESTREL).map(ShipKey::new).toList();
        }

        @Override
        public List<String> navigation(String request) {
            navigation.add(request);
            return List.of("route planned");
        }

        /** Every order and every pace set, in order: "<ship> <order>" and "pace <ship> <seconds>". */
        final List<String> said = new ArrayList<>();
        /** The pace each ship's warps go at, set by the scenario; absent for the server's. */
        final Map<Long, Double> paces = new HashMap<>();

        @Override
        public void flyAt(ShipKey ship, java.util.OptionalDouble secondsPerLightYear) {
            said.add("pace " + ship.value() + " " + (secondsPerLightYear.isPresent()
                    ? secondsPerLightYear.getAsDouble() : "server"));
            if (secondsPerLightYear.isPresent()) {
                paces.put(ship.value(), secondsPerLightYear.getAsDouble());
            } else {
                paces.remove(ship.value());
            }
        }

        @Override
        public List<String> drive(String request) {
            said.add(request);
            long ship = Long.parseLong(request.substring(0, request.indexOf(' ')));
            String order = request.substring(request.indexOf(' ') + 1);
            if (order.startsWith("slipstream")) {
                slipstreams.computeIfAbsent(ship, k -> new ArrayList<>()).add(order);
                // As the production order does: it plans her route to the lane's end and gives her ordinary ARM.
                return drives.get(ship).drive(ship + " arm");
            }
            if (order.startsWith("factor ")) {
                factor.put(ship, Integer.parseInt(order.substring("factor ".length())));
            }
            if (ship == KESTREL && order.equals("abort") && kestrel().state == Warp.State.TRANSIT) {
                abortOn.put(ship, now);
                // Her guests come out with her.
                for (ShipKey chaser : chasers()) {
                    if (chase(chaser) == Warp.ChaseJoin.IN_BUBBLE) {
                        drives.get(chaser.value()).dropOut();
                    }
                }
            }
            return drives.get(ship).drive(request);
        }

        /**
         * Whether his drive has its facts: as the production drive, one without them reports factor 0 of top 0, and
         * once they come its factor is the crew's clamped to its top, or its top when they set none.
         */
        boolean hisFacts = true;
        /** His drive's top factor. */
        int hisTop = 3;

        @Override
        public Warp.Progress progress(ShipKey ship) {
            Warp.Progress p = drives.get(ship.value()).progress(ship);
            int f = factor.getOrDefault(ship.value(), 0);
            boolean his = ship.value() == HIS.value();
            int top = his ? hisTop : 3;
            int flies = factorInWarp > 0 && p.state().inWarp() ? factorInWarp : f == 0 ? top : Math.min(f, top);
            boolean known = !his || hisFacts;
            return new Warp.Progress(p.request(), p.state(), p.refusal(), p.dropCause(), p.fromName(), p.toName(),
                    p.chargePermille(), p.coilHeatPermille(), (int) Math.min(1000, along.getOrDefault(ship.value(),
                            0.0)), p.etaTicks(), p.confirmed(), 0f, 0f, p.checks(), p.emergency(), 0, 0,
                    Warp.Refusal.NONE,
                    List.of(), 0, p.kind(), known ? flies : 0, known ? top : 0, 1);
        }

        @Override
        public int setFactor(ShipKey ship) {
            return factor.getOrDefault(ship.value(), 0);
        }

        @Override
        public Warp.Progress readiness(ShipKey ship) {
            return drives.get(ship.value()).readiness(ship);
        }

        @Override
        public Optional<WorldPoint> arrival(ShipKey ship) {
            return Optional.empty();
        }

        /** The ships that come out of warp 50 km from her, not beside her. */
        final Set<Long> farOut = new HashSet<>();
        /** Whether no ship's place can be read. */
        boolean nowhere;

        @Override
        public Optional<WorldPoint> where(ShipKey ship) {
            if (nowhere) {
                return Optional.empty();
            }
            if (ship.value() == KESTREL) {
                return Optional.of(new WorldPoint(0, 128, 0));
            }
            double back = farOut.contains(ship.value()) ? 50_000 : 300 + 60 * (ship.value() - 100);
            return Optional.of(new WorldPoint(0, 128, -back));
        }

        @Override
        public boolean helmAttended(ShipKey ship) {
            return atHelm;
        }

        /** Whether he stands aboard his ship. */
        boolean hisAboard = true;

        @Override
        public boolean playerAboard(ShipKey ship) {
            return ship.value() != HIS.value() || hisAboard;
        }

        private boolean forming() {
            return kestrel().state == Warp.State.CHARGING || kestrel().state == Warp.State.READY
                    || kestrel().state == Warp.State.ENGAGING;
        }

        @Override
        public OptionalInt scanHandle(ShipKey observer, ShipKey target) {
            boolean read = forming() && formingFor >= readAfter || readsWake && kestrel().state.inWarp();
            return target.value() == KESTREL && read && !blind.contains(observer.value())
                    ? OptionalInt.of(40 + (int) (observer.value() - 100)) : OptionalInt.empty();
        }

        private int speed(long ship) {
            return factor.getOrDefault(ship, 0) == 0 ? 3 : factor.get(ship);
        }

        @Override
        public Warp.ChaseJoin chase(ShipKey chaser) {
            long ship = chaser.value();
            if (!slipstreams.containsKey(ship)) {
                return Warp.ChaseJoin.NONE;
            }
            if (inOn.containsKey(ship)) {
                return Warp.ChaseJoin.IN_BUBBLE;
            }
            if (slowSince.containsKey(ship) && now - slowSince.get(ship) >= 100) {
                return Warp.ChaseJoin.FAILED;
            }
            if (outran.contains(ship)) {
                // Pursuing until her own warp ends, as the server's pursuit is: then it is gone.
                return transitOn.containsKey(ship) && !drives.get(ship).state.inWarp() ? Warp.ChaseJoin.NONE
                        : Warp.ChaseJoin.PURSUING;
            }
            int transit = transitFor.getOrDefault(ship, 0);
            return transit >= 400 ? Warp.ChaseJoin.BREAKING_IN : Warp.ChaseJoin.PURSUING;
        }

        @Override
        public Warp.Refusal chaseWhy(ShipKey chaser) {
            return chase(chaser) == Warp.ChaseJoin.FAILED ? Warp.Refusal.NOT_FASTER : Warp.Refusal.NONE;
        }

        @Override
        public Warp.Refusal chaseOutrun(ShipKey chaser) {
            return outran.contains(chaser.value()) && chase(chaser) == Warp.ChaseJoin.PURSUING
                    && transitOn.containsKey(chaser.value()) ? Warp.Refusal.CATCH_TOO_LATE : Warp.Refusal.NONE;
        }

        @Override
        public OptionalInt tearIn(ShipKey chaser) {
            if (outran.contains(chaser.value())) {
                return OptionalInt.empty();
            }
            Warp.ChaseJoin join = chase(chaser);
            int transit = transitFor.getOrDefault(chaser.value(), 0);
            return (join == Warp.ChaseJoin.PURSUING || join == Warp.ChaseJoin.BREAKING_IN) && transit >= 40
                    ? OptionalInt.of(500 - transit) : OptionalInt.empty();
        }

        void tick(long tick) {
            now = tick;
            drives.forEach((ship, drive) -> {
                Warp.State before = drive.state;
                drive.tick();
                if (before != Warp.State.ENGAGING && drive.state == Warp.State.ENGAGING) {
                    engagedOn.put(ship, tick);
                }
                if (before != Warp.State.TRANSIT && drive.state == Warp.State.TRANSIT) {
                    transitOn.put(ship, tick);
                }
                if (drive.state == Warp.State.TRANSIT) {
                    along.merge(ship, (double) speed(ship) / 10, Double::sum);
                }
            });
            formingFor = forming() ? formingFor + 1 : formingFor;
            for (ShipKey chaser : chasers()) {
                long ship = chaser.value();
                if (drives.get(ship).state == Warp.State.TRANSIT && slipstreams.containsKey(ship)) {
                    transitFor.merge(ship, 1, Integer::sum);
                    if (speed(ship) <= speed(KESTREL) && !inOn.containsKey(ship)) {
                        slowSince.putIfAbsent(ship, tick);
                    } else {
                        slowSince.remove(ship);
                    }
                    if (transitFor.get(ship) >= 500 && !outran.contains(ship)
                            && chase(chaser) == Warp.ChaseJoin.BREAKING_IN) {
                        inOn.put(ship, tick);
                    }
                }
            }
        }
    }

    @BeforeAll
    static void theGamesOwnRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private final List<String> beats = new ArrayList<>();
    private final List<String> notes = new ArrayList<>();

    private static List<String> names(int count) {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            names.add(WarpScenario.shipName(i));
        }
        return names;
    }

    /** When the setup brought the player aboard, and what he was told then. */
    private long boardedAt = -1;
    private String aboard = "";
    /** Whether, when he was brought aboard, every chaser waited READY, confirmed, only to be sent. */
    private boolean allChargedAtBoarding;

    /** Ticks the chase as the scenario does: the setup until he may be brought aboard, then aboard, then on. */
    private ChaseScenario.Hunt run(Chase chase, ChaseScenario.Hunt hunt, long ticks) {
        boardedAt = -1;
        for (long now = 0; now < ticks && !hunt.over(); now++) {
            chase.tick(now);
            hunt.tick(new ShipKey(KESTREL), chase.chasers(), now, beats::add, notes::add);
            if (boardedAt < 0 && hunt.readyToBoard(now)) {
                boardedAt = now;
                allChargedAtBoarding = chase.chasers().stream().allMatch(k -> chase.progress(k).state()
                        == Warp.State.READY && chase.progress(k).confirmed());
                aboard = hunt.boarded(now, notes::add);
            }
        }
        return hunt;
    }

    private static ChaseScenario chase(ChaseScenario.Mode mode, Warp.Kind kind) {
        return new ChaseScenario(mode, kind, new Chase(1));
    }

    @Test
    void everyFormIsRegisteredByNameForEveryDrive() {
        ScenarioRegistry registry = ScenarioCatalog.builtIn();
        for (Warp.Kind kind : Warp.Kind.values()) {
            for (ChaseScenario.Mode mode : ChaseScenario.Mode.values()) {
                registry = registry.register(chase(mode, kind));
            }
        }
        for (String name : List.of("chase", "chase-quarry", "transwarp-chase", "transwarp-chase-quarry",
                "riptide-chase", "riptide-chase-quarry")) {
            ScenarioDefinition found = registry.find(name).orElseThrow(() -> new AssertionError(name));
            assertFalse(found.guardsArena(), name);
            assertEquals(Optional.of(new ScenarioSize("chasers", 1, 5, 1)), found.size(), name);
        }
        // One ship, his: the number a fly version takes is her warp's pace (the owner, 2026-12-31).
        for (String name : List.of("chase-fly", "transwarp-chase-fly", "riptide-chase-fly")) {
            ScenarioDefinition found = registry.find(name).orElseThrow(() -> new AssertionError(name));
            int pace = name.startsWith("transwarp") ? 16 : name.startsWith("riptide") ? 7 : 5;
            assertEquals(Optional.of(new ScenarioSize("seconds a light-year", 1, 600, pace)), found.size(), name);
        }
    }

    /** The group warp says GROUP WARP, and the chase says CHASE, so nobody takes one for the other. */
    @Test
    void theChaseSaysChaseAndTheGroupWarpSaysGroupWarp() {
        for (Warp.Kind kind : Warp.Kind.values()) {
            for (ChaseScenario.Mode mode : ChaseScenario.Mode.values()) {
                ChaseScenario c = chase(mode, kind);
                assertTrue(c.title().contains("CHASE"), c.title());
                assertFalse(c.title().contains("GROUP"), c.title());
                assertTrue(c.summary().contains("chase"), c.summary());
            }
            for (boolean watch : List.of(false, true)) {
                WarpScenario group = new WarpScenario(watch, kind, new Chase(1));
                assertTrue(group.title().startsWith("GROUP WARP"), group.title());
                assertTrue(group.summary().contains("group warp"), group.summary());
            }
        }
    }

    /** The cast picker (ADR-0138) offers who is chased and who chases, the Endeavour first. */
    @Test
    void thePlayerPicksWhichShipsChaseAndWhichIsChased() {
        List<ScenarioRole> roles = chase(ChaseScenario.Mode.CHASER, Warp.Kind.NORMAL).roles();
        assertEquals(List.of("quarry", "chaser_1", "chaser_2", "chaser_3", "chaser_4", "chaser_5"),
                roles.stream().map(ScenarioRole::id).toList());
        for (ScenarioRole role : roles) {
            assertEquals(role.id().equals("quarry") ? CastHull.RESOLUTION.option().id() : "endeavour",
                    role.options().get(0).id(), role.id());
            assertTrue(role.options().size() > 1, role.id() + " offers more than one ship");
            assertEquals(role.options().size(), new HashSet<>(role.options()).size(), "each ship offered once");
        }
        assertEquals(roles, chase(ChaseScenario.Mode.QUARRY, Warp.Kind.RIPTIDE).roles());
        assertEquals(List.of("quarry", "chaser"), chase(ChaseScenario.Mode.FLY, Warp.Kind.TRANSWARP).roles().stream()
                .map(ScenarioRole::id).toList());
    }

    /** Behind, above, below, behind, behind: five chasers take the Movie's berths 0 to 4. */
    @Test
    void fiveChasersTakeTheMoviesFiveBerths() {
        assertEquals(List.of("behind", "above", "below", "behind", "behind"), ChaseScenario.SIDES);
        Map<String, Integer> ranks = new HashMap<>();
        Set<Integer> berths = new TreeSet<>();
        for (String side : ChaseScenario.SIDES) {
            int ordinal = List.of("behind", "above", "below").indexOf(side);
            berths.add(ChaseBerths.of(ordinal, ranks.merge(side, 1, Integer::sum) - 1));
        }
        assertEquals(Set.of(0, 1, 2, 3, 4), berths);
    }

    @Test
    void itIsBuiltInSpaceWhereverThePlayerStands() {
        UUID player = UUID.randomUUID();
        ScenarioStartRequest asked = new ScenarioStartRequest(new DimensionKey("minecraft", "overworld"),
                new WorldPoint(1, 70, 2), 90, Optional.of(player));
        ScenarioStartRequest settled = chase(ChaseScenario.Mode.CHASER, Warp.Kind.NORMAL).settle(asked);
        assertEquals(SpaceDimension.KEY, settled.dimension());
        assertEquals(Optional.of(player), settled.player());
    }

    /** The chasers stand in the warp formation from the lane's heading, and the Kestrel ahead of their front rank. */
    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4, 5})
    void sheStandsAheadOfTheChasersOnTheirLane(int chasers) {
        Chase lane = new Chase(chasers) {
            @Override
            public Optional<WorldVector> lane(String from, String to) {
                return Optional.of(new WorldVector(1, 0, 0));
            }
        };
        List<BlockCell> places = new ChaseScenario(ChaseScenario.Mode.CHASER, Warp.Kind.NORMAL, lane).places(chasers);
        assertEquals(chasers + 1, places.size());
        assertEquals(new BlockCell(0, 0, 0), places.get(0), "the lead chaser is the arena's origin");
        int front = 0;
        for (int i = 1; i < chasers; i++) {
            assertEquals(WarpFormation.cell(i, 1, 0), places.get(i));
            front = Math.max(front, places.get(i).x());
        }
        BlockCell hers = places.get(chasers);
        assertEquals(0, hers.z(), "on the lead's line along the lane");
        assertTrue(hers.x() >= front + ChaseScenario.LEAD_METRES, () -> "she is " + hers + ", the front at " + 0);
        assertTrue(hers.x() < 1_000, "well inside a capital scanner's reach, Riptide's included");
    }

    /** One block differs: a capital warp scanner, which reads the lane SLIPSTREAM needs; his own reads her wake. */
    @Test
    void aChaserIsTheEndeavourWithABetterWarpScanner() {
        for (ComponentGrade grade : List.of(ComponentGrade.CAPITAL, ComponentGrade.SUPERCAPITAL)) {
            Blueprint hers = EndeavourHull.blueprint();
            Blueprint chaser = ChaseScenario.chaserBlueprint(CastHull.ENDEAVOUR, grade);
            assertEquals(hers.blocks().keySet(), chaser.blocks().keySet());
            List<BlockCell> differ = new ArrayList<>();
            hers.blocks().forEach((cell, placement) -> {
                if (!placement.equals(chaser.blocks().get(cell))) {
                    differ.add(cell);
                }
            });
            assertEquals(List.of(EndeavourHull.WARP_SCANNER_CELL), differ);
            assertEquals(GradedBlocks.variant(WarpScannerTypes.WARP_SCANNER_BLOCK, grade),
                    chaser.blocks().get(EndeavourHull.WARP_SCANNER_CELL).type());
        }
    }

    /** She is in warp, seen going, for 8 s before they go; they go together, at their higher factor. */
    @ParameterizedTest
    @EnumSource(Warp.Kind.class)
    void sheIsInWarpEightSecondsBeforeTheyGoTogether(Warp.Kind kind) {
        int count = 5;
        Chase chase = new Chase(count);
        ChaseScenario.Hunt hunt = run(chase, new ChaseScenario.Hunt(chase, kind, false, names(count)), 30_000);
        assertTrue(hunt.over(), beats::toString);

        WarpScenarioLegTest.Drive kestrel = chase.kestrel();
        assertEquals("factor " + ChaseScenario.QUARRY_FACTOR, kestrel.orders.get(0), "set before she is armed");
        assertEquals(1, kestrel.count("arm"), kestrel.orders::toString);
        assertEquals(1, kestrel.count("engage"), kestrel.orders::toString);
        assertEquals(1, chase.navigation.size(), "only her route is planned by hand: SLIPSTREAM plans theirs");

        Set<Long> engaged = new TreeSet<>();
        for (int i = 0; i < count; i++) {
            long ship = 100L + i;
            assertEquals(List.of("slipstream " + (40 + i) + " " + ChaseScenario.SIDES.get(i)),
                    chase.slipstreams.get(ship), "each orders SLIPSTREAM once, on her own side");
            assertEquals(kind, chase.drives.get(ship).kind);
            assertEquals(1, chase.drives.get(ship).count("engage"));
            assertFalse(chase.factor.containsKey(ship), "they fly their top factor, higher than hers");
            engaged.add(chase.engagedOn.get(ship));
        }
        assertEquals(1, engaged.size(), () -> "they go together, not at " + engaged);
        long herTransit = chase.transitOn.get(KESTREL);
        assertTrue(engaged.iterator().next() >= herTransit + ChaseScenario.HEAD_START_TICKS,
                () -> "she is in warp at " + herTransit + ", they go at " + engaged);
        long goAt = Math.max(herTransit + ChaseScenario.HEAD_START_TICKS,
                boardedAt + ChaseStaging.GO_AFTER_BOARD_TICKS);
        assertTrue(engaged.iterator().next() <= goAt + 2, () -> "and not long after: " + engaged + ", boarded at "
                + boardedAt);
    }

    /** 45 s after the last is in she drops out, all come out beside her, and it is over: it does not start over. */
    @Test
    void fortyFiveSecondsAfterTheLastIsInSheDropsOutAndItIsOver() {
        Chase chase = new Chase(3);
        ChaseScenario.Hunt hunt = run(chase, new ChaseScenario.Hunt(chase, Warp.Kind.NORMAL, false, names(3)),
                30_000);
        assertTrue(hunt.over(), beats::toString);
        long lastIn = chase.inOn.values().stream().mapToLong(Long::longValue).max().orElseThrow();
        assertEquals(1, chase.kestrel().count("abort"), chase.kestrel().orders::toString);
        long abort = chase.abortOn.get(KESTREL);
        assertTrue(abort >= lastIn + ChaseScenario.RIDE_TICKS && abort <= lastIn + ChaseScenario.RIDE_TICKS + 2,
                () -> "the last was in at " + lastIn + ", she dropped out at " + abort);
        for (ShipKey chaser : chase.chasers()) {
            assertFalse(chase.drives.get(chaser.value()).state.inWarp(), "she came out with her");
        }
        assertTrue(beats.get(beats.size() - 1).endsWith(ChaseScenario.OVER), beats::toString);
        int told = beats.size();
        for (long now = 30_000; now < 32_000; now++) {
            chase.tick(now);
            hunt.tick(new ShipKey(KESTREL), chase.chasers(), now, beats::add, notes::add);
        }
        assertEquals(told, beats.size(), "nothing more is told: it does not start over");
        assertEquals(1, chase.kestrel().count("engage"), "nor does she go again");
    }

    /** Told in the Movie's words, short, by the drive they go by and whose bridge the player is on. */
    @Test
    void theChaseIsToldInTheMoviesWords() {
        Chase chase = new Chase(3);
        run(chase, new ChaseScenario.Hunt(chase, Warp.Kind.NORMAL, false, names(3)), 30_000);
        assertEquals("You are on the Endeavour. The Kestrel is already in warp, ahead of you. You go after her in 5"
                + " s. 2 more come with you: Endeavour B, Endeavour C. Press = to watch it like the Movie.",
                aboard);
        assertFalse(beats.stream().anyMatch(b -> b.startsWith("The Kestrel is in warp")),
                () -> "he is told she is in warp as he comes aboard, not again: " + beats);
        assertTrue(beats.contains("You slip inside."), beats::toString);
        assertTrue(beats.contains("Endeavour B is in her bubble."), beats::toString);
        assertTrue(beats.contains("Endeavour C is in her bubble."), beats::toString);
        assertTrue(beats.contains("All 3 of you go after her."), beats::toString);
        assertTrue(beats.contains("Their bubble is dead ahead. Every ship is in her own bubble."), beats::toString);
        assertTrue(beats.stream().anyMatch(b -> b.matches("You're faster, so it gets closer\\. Contact in \\d+ s\\.")),
                beats::toString);
        assertTrue(beats.contains("Nearly there. Each ship picks her own spot."), beats::toString);
        assertTrue(beats.contains("Your ships are round them. The Kestrel is right there."), beats::toString);

        beats.clear();
        Chase hers = new Chase(3);
        run(hers, new ChaseScenario.Hunt(hers, Warp.Kind.NORMAL, true, names(3)), 30_000);
        assertEquals("You are on the Kestrel. She goes to warp in 5 s. 3 ships come after her. Press = to watch it"
                + " like the Movie.", aboard);
        assertTrue(beats.contains("A quiet trip through warp, on the Kestrel."), beats::toString);
        assertTrue(beats.contains("3 ships are coming up behind."), beats::toString);
        assertTrue(beats.stream().anyMatch(b -> b.matches("3 VESSELS CLOSING IN\\. Contact in \\d+ s\\.")),
                beats::toString);
        assertTrue(beats.contains("WARP BUBBLE BREACHED. In 3 places."), beats::toString);
        assertTrue(beats.contains("They're all round you."), beats::toString);

        beats.clear();
        Chase tunnel = new Chase(1);
        run(tunnel, new ChaseScenario.Hunt(tunnel, Warp.Kind.TRANSWARP, true, names(1)), 30_000);
        assertTrue(beats.contains("SOMETHING IS CHASING US. Behind, and closing."), beats::toString);
        assertTrue(beats.contains("VESSEL IN OUR TUNNEL."), beats::toString);

        beats.clear();
        Chase stream = new Chase(2);
        run(stream, new ChaseScenario.Hunt(stream, Warp.Kind.RIPTIDE, false, names(2)), 30_000);
        assertTrue(beats.contains("The main ship's stream is ahead. Every ship trails her own light."),
                beats::toString);
        assertTrue(beats.contains("You're in her stream. Your ships are round her."), beats::toString);
    }

    /** Each line he is told, with the tick it was first told on, ticked as {@link #run} ticks. */
    private Map<String, Long> toldAt(Chase chase, ChaseScenario.Hunt hunt) {
        Map<String, Long> at = new LinkedHashMap<>();
        boolean boarded = false;
        for (long now = 0; now < 30_000 && !hunt.over(); now++) {
            chase.tick(now);
            long tick = now;
            hunt.tick(new ShipKey(KESTREL), chase.chasers(), now, line -> at.putIfAbsent(line, tick), notes::add);
            if (!boarded && hunt.readyToBoard(now)) {
                boarded = true;
                hunt.boarded(now, notes::add);
            }
        }
        return at;
    }

    /**
     * The owner's live test of 30 Dec: WARP BUBBLE BREACHED was said five seconds before the wall was torn. As the
     * Movie has it, her crew hear "closing in" with the seconds to contact up to the tear, and "breached" from it; the
     * line after it waits long enough for it to be read, and so does the chaser's "in their bubble".
     */
    @Test
    void theBubbleIsBreachedAtTheTearAndNotBefore() {
        Chase hers = new Chase(1);
        Map<String, Long> at = toldAt(hers, new ChaseScenario.Hunt(hers, Warp.Kind.NORMAL, true, names(1)));
        long tear = hers.inOn.get(100L);
        assertTrue(at.getOrDefault("VESSEL CLOSING IN. Contact in 5 s.", -1L) >= tear - 100, at::toString);
        assertTrue(at.entrySet().stream().noneMatch(e -> e.getKey().contains("BREACH") && e.getValue() < tear),
                () -> "nothing is breached before the tear at " + tear + ": " + at);
        long breached = at.getOrDefault("WARP BUBBLE BREACHED. Vessel in your bubble.", -1L);
        assertTrue(breached >= tear, () -> "breached at the tear " + tear + ": " + at);
        assertTrue(at.getOrDefault("They're right beside you.", -1L) >= breached + 60, at::toString);

        Chase tunnel = new Chase(1);
        Map<String, Long> at2 = toldAt(tunnel, new ChaseScenario.Hunt(tunnel, Warp.Kind.TRANSWARP, true, names(1)));
        long torn = tunnel.inOn.get(100L);
        assertTrue(at2.getOrDefault("TUNNEL WALL CRACKING. Another tunnel is boring in.", Long.MAX_VALUE) < torn,
                at2::toString);
        long inOurs = at2.getOrDefault("VESSEL IN OUR TUNNEL.", -1L);
        assertTrue(inOurs >= torn, at2::toString);
        assertTrue(at2.getOrDefault("They're right beside you. Nobody slowed down.", -1L) >= inOurs + 60,
                at2::toString);

        Chase stream = new Chase(2);
        Map<String, Long> at3 = toldAt(stream, new ChaseScenario.Hunt(stream, Warp.Kind.RIPTIDE, true, names(2)));
        long first = Math.min(stream.inOn.get(100L), stream.inOn.get(101L));
        assertTrue(at3.getOrDefault("Your stream is pulling them in.", Long.MAX_VALUE) < first, at3::toString);
        long inStream = at3.getOrDefault("2 SHIPS IN OUR STREAM.", -1L);
        assertTrue(inStream >= first, at3::toString);
        assertTrue(at3.getOrDefault("They're all round you. All in one stream.", -1L) >= inStream + 60, at3::toString);

        Chase his = new Chase(1);
        Map<String, Long> at4 = toldAt(his, new ChaseScenario.Hunt(his, Warp.Kind.NORMAL, false, names(1)));
        long slipped = at4.getOrDefault("You slip inside.", -1L);
        assertTrue(slipped >= his.inOn.get(100L), at4::toString);
        assertTrue(at4.getOrDefault("You're in their bubble. The Kestrel is right there.", -1L) >= slipped + 60,
                at4::toString);
    }

    @Test
    void oneWhoseScannerNeverReadsHerStaysBehindAndTheOthersGo() {
        Chase chase = new Chase(3);
        chase.blind.add(101L);
        run(chase, new ChaseScenario.Hunt(chase, Warp.Kind.NORMAL, false, names(3)), 30_000);
        assertFalse(chase.slipstreams.containsKey(101L), "nothing to pursue, so no order");
        assertEquals(0, chase.drives.get(101L).count("engage"));
        assertEquals(1, chase.drives.get(100L).count("engage"));
        assertEquals(1, chase.drives.get(102L).count("engage"));
        assertTrue(beats.contains("Endeavour B stays behind: her warp scanner never read the Kestrel's field."),
                beats::toString);
    }

    @Test
    void ifSheNeverGoesThereIsNobodyToChase() {
        Chase chase = new Chase(2);
        chase.drives.put(KESTREL, new WarpScenarioLegTest.Drive(true));
        ChaseScenario.Hunt hunt = run(chase, new ChaseScenario.Hunt(chase, Warp.Kind.NORMAL, false, names(2)),
                20_000);
        assertTrue(hunt.over());
        assertTrue(beats.get(beats.size() - 1).startsWith("The Kestrel never went to warp"), beats::toString);
        assertTrue(chase.slipstreams.isEmpty(), "her field never formed, so nobody read it");
    }

    // ------------------------------------------------------------------------------- nobody breaks in

    /**
     * A live test of 2026-12-30 (01:59:21 to 02:00:09): the Kestrel and two chasers, the Endeavour and
     * Endeavour B, at the 1.5 s a light-year that run's config held. Her trip to Alpha Centauri at factor 1 was 22 s;
     * the chasers went 8 s after she was in warp, every solve said she arrived before they could break in, they
     * overtook her and arrived first, and the scenario said only that nobody came out beside her and COMPLETED. It
     * must fail, and say why for every chaser, the player's own first.
     */
    @Test
    void whenNobodyBreaksInItFailsAndEveryChaserIsToldWhy() {
        Chase chase = new Chase(2);
        // 4.37 ly at 1.5 s a light-year and factor 1 (0.3c): 437 ticks; they, faster, overtake her and are out first.
        chase.kestrel().transitFor = 437;
        for (ShipKey chaser : chase.chasers()) {
            chase.outran.add(chaser.value());
            chase.drives.get(chaser.value()).transitFor = 150;
        }
        ChaseScenario.Hunt hunt = run(chase, new ChaseScenario.Hunt(chase, Warp.Kind.NORMAL, false, names(2)),
                30_000);
        assertTrue(hunt.over(), beats::toString);
        String why = Warp.Refusal.CATCH_TOO_LATE.text();
        assertTrue(beats.contains("Endeavour's chase came to nothing: " + why + "."), beats::toString);
        assertTrue(beats.contains("Endeavour B's chase came to nothing: " + why + "."), beats::toString);
        assertTrue(hunt.failure().isPresent(), () -> "nobody broke in, so it failed: " + beats);
        assertEquals("nobody broke into the Kestrel's bubble (Endeavour: " + why + "; Endeavour B: " + why + ")",
                hunt.failure().orElseThrow());
        assertTrue(beats.get(beats.size() - 1).startsWith("Nobody broke into the Kestrel's bubble"),
                beats::toString);
        assertTrue(beats.get(beats.size() - 1).endsWith(ChaseScenario.OVER), beats::toString);
    }

    /** A chase in which they all break in is no failure. */
    @Test
    void whenTheyBreakInItIsNoFailure() {
        Chase chase = new Chase(2);
        ChaseScenario.Hunt hunt = run(chase, new ChaseScenario.Hunt(chase, Warp.Kind.NORMAL, false, names(2)),
                30_000);
        assertTrue(hunt.over(), beats::toString);
        assertEquals(Optional.empty(), hunt.failure(), beats::toString);
        assertEquals(StepOutcome.DONE, ChaseScenario.ended(hunt.failure()));
        assertEquals(new StepOutcome.Fail("no"), ChaseScenario.ended(Optional.of("no")));
    }

    /** One the player flies who loses her has failed too, and says why. */
    @Test
    void heWhoLosesHerHasFailed() {
        Chase chase = new Chase(1);
        // Her own factor: never faster, so she gets away (at 2 he is the faster and catches her).
        ChaseScenario.Fly fly = fly(chase, 1, 30_000);
        assertTrue(fly.over(), beats::toString);
        assertTrue(fly.failure().isPresent(), beats::toString);
        assertTrue(fly.failure().orElseThrow().startsWith("she got away"), fly.failure()::orElseThrow);
    }

    /**
     * Why: a break-in waits the Movie's 17 s of CLOSING from the chaser's first solve, and must come 10 s before she
     * is out. With her 8 s lead and the chasers' 3 s spin-up, her trip must last some 40 s of warp. At 1.5 s a
     * light-year the Kestrel's is 22 s to Alpha Centauri (15 s by Transwarp): too short, whatever the chasers do.
     * The real solve with the flight's numbers says so, and at the default 30 s it catches her.
     */
    @ParameterizedTest
    @EnumSource(Warp.Kind.class)
    void atOnePointFiveSecondsALightYearNobodyCanBreakIn(Warp.Kind kind) {
        double lane = 4.37 * dev.voidcraft.domain.navigation.NavigationChartsParser.METRES_PER_LIGHT_YEAR;
        for (double seconds : List.of(1.5, 30.0)) {
            double hers = dev.voidcraft.domain.warp.SlipstreamSolve.permillePerTick(lane, 1, kind, seconds);
            double yours = dev.voidcraft.domain.warp.SlipstreamSolve.permillePerTick(lane, 3, kind, seconds);
            dev.voidcraft.domain.warp.SlipstreamSolve.Run her = new dev.voidcraft.domain.warp.SlipstreamSolve.Run(
                    0, 0, hers);
            long go = ChaseScenario.HEAD_START_TICKS + 68;
            dev.voidcraft.domain.warp.SlipstreamSolve.Run his = new dev.voidcraft.domain.warp.SlipstreamSolve.Run(
                    go, 0, yours);
            int herFactor = dev.voidcraft.domain.warp.SlipstreamSolve.chaseFactor(1, kind);
            int hisFactor = dev.voidcraft.domain.warp.SlipstreamSolve.chaseFactor(3, kind);
            dev.voidcraft.domain.warp.SlipstreamSolve.Catch solved = dev.voidcraft.domain.warp.SlipstreamSolve.solve(
                    her, herFactor, his, hisFactor, go);
            // ADR-0187 D20: a catch before her arrival is a catch, but at 1.5 s it leaves no room for the Movie's
            // whole approach and the time inside: her arrival would be held for them.
            long room = solved.catchable() ? her.arrivalTick() - solved.catchTick() : -1;
            assertEquals(seconds == 30.0, room >= ChaseBerths.APPROACH_TICKS
                    + dev.voidcraft.domain.warp.SlipstreamSolve.JOIN_MIN_TICKS,
                    () -> seconds + " s a light-year: " + solved + ", room " + room);
            Optional<String> refused = ChaseScenario.tooFast(kind, lane, seconds);
            assertEquals(seconds == 1.5, refused.isPresent(), () -> seconds + ": " + refused);
        }
        String words = ChaseScenario.tooFast(Warp.Kind.NORMAL, lane, 1.5).orElseThrow();
        assertTrue(words.startsWith("This server's warp is too fast for a chase: the Kestrel would be at Alpha"
                + " Centauri 22 s after she goes to warp"), words);
        assertTrue(words.contains("seconds_per_light_year is 1.5; set it to at least 2.9"), words);
    }

    // ------------------------------------------------------------------------------------------ the staging

    /**
     * The owner, 2026-12-30: when he is brought aboard the Kestrel is already in warp and every chaser waits only to
     * be sent, and he goes within about 5 s; her 8 s lead is kept, so CLOSING comes no sooner than before.
     */
    @ParameterizedTest
    @EnumSource(Warp.Kind.class)
    void heIsBroughtAboardWhenAllIsReadyAndGoesWithinSixSeconds(Warp.Kind kind) {
        for (int count : List.of(1, 5)) {
            beats.clear();
            notes.clear();
            Chase chase = new Chase(count);
            ChaseScenario.Hunt hunt = run(chase, new ChaseScenario.Hunt(chase, kind, false, names(count)), 30_000);
            assertTrue(hunt.over(), beats::toString);
            long herTransit = chase.transitOn.get(KESTREL);
            assertTrue(boardedAt >= herTransit, () -> "aboard at " + boardedAt + ", she went at " + herTransit);
            assertTrue(allChargedAtBoarding, "every chaser charged, confirmed and turned when he comes aboard");
            for (ShipKey chaser : chase.chasers()) {
                long went = chase.engagedOn.get(chaser.value());
                assertTrue(went - boardedAt <= 6 * 20, () -> "he waits " + (went - boardedAt) + " ticks aboard");
                assertTrue(went - boardedAt >= ChaseStaging.GO_AFTER_BOARD_TICKS, "and is told it before");
                assertTrue(went >= herTransit + ChaseScenario.HEAD_START_TICKS, "her lead is never cut");
            }
            assertTrue(notes.stream().anyMatch(n -> n.startsWith("CHASE-STAGE boarded tick=" + boardedAt)), "logged");
            assertTrue(notes.stream().anyMatch(n -> n.startsWith("CHASE-STAGE go tick=")), notes::toString);
            assertTrue(notes.stream().anyMatch(n -> n.startsWith("CHASE-STAGE closing tick=")), notes::toString);
        }
    }

    /**
     * On her bridge he is brought aboard while she waits, charged, and she goes 5 s later; they still follow 8 s on.
     */
    @Test
    void onHerBridgeSheGoesFiveSecondsAfterHeIsAboard() {
        Chase chase = new Chase(2);
        ChaseScenario.Hunt hunt = run(chase, new ChaseScenario.Hunt(chase, Warp.Kind.NORMAL, true, names(2)), 30_000);
        assertTrue(hunt.over(), beats::toString);
        long herEngage = chase.engagedOn.get(KESTREL);
        assertTrue(boardedAt < herEngage, "aboard before she goes");
        assertTrue(herEngage - boardedAt >= ChaseStaging.GO_AFTER_BOARD_TICKS && herEngage - boardedAt <= 6 * 20,
                () -> "she goes " + (herEngage - boardedAt) + " ticks after he is aboard");
        assertTrue(allChargedAtBoarding, "the chasers too are charged when he comes aboard");
        long herTransit = chase.transitOn.get(KESTREL);
        for (ShipKey chaser : chase.chasers()) {
            assertTrue(chase.engagedOn.get(chaser.value()) >= herTransit + ChaseScenario.HEAD_START_TICKS);
        }
        assertEquals(1, chase.kestrel().count("engage"), chase.kestrel().orders::toString);
    }

    /** One chaser unless more are asked for. */
    /**
     * A live test of 2026-12-30 was started from the console as {@code cast chaser_1=endeavour
     * chaser_2=resolution}, which names no size: a chaser named is a chaser flown, so that cast is two chasers though
     * the default is one. It is read from the start as typed: the scenario manager fills every role's default in
     * afterwards, and a first try that read the filled cast flew five (flight of 2026-12-30 06:12).
     */
    @Test
    void aCastThatNamesTheSecondChaserFliesTwo() {
        ChaseScenario chase = chase(ChaseScenario.Mode.CHASER, Warp.Kind.NORMAL);
        assertEquals(java.util.OptionalInt.of(2), chase.settle(start(java.util.OptionalInt.empty(),
                Map.of("chaser_1", "endeavour", "chaser_2", "resolution"))).size());
        assertEquals(java.util.OptionalInt.of(3), chase.settle(start(java.util.OptionalInt.of(3),
                Map.of("chaser_2", "resolution"))).size(), "a size asked for stands");
        assertEquals(java.util.OptionalInt.empty(), chase.settle(start(java.util.OptionalInt.empty(),
                Map.of("quarry", "endeavour"))).size(), "no chaser named: the default, one");
        assertEquals(java.util.OptionalInt.empty(), chase.settle(start(java.util.OptionalInt.empty(), Map.of()))
                .size(), "a bare cast: the default, one");
        assertEquals(java.util.OptionalInt.empty(), chase(ChaseScenario.Mode.FLY, Warp.Kind.NORMAL).settle(start(
                java.util.OptionalInt.empty(), Map.of("chaser", "endeavour"))).size(), "chase-fly has no size");
    }

    private static ScenarioStartRequest start(java.util.OptionalInt size, Map<String, String> cast) {
        return new ScenarioStartRequest(new DimensionKey("voidcraft", "space"), new WorldPoint(0, 64, 0), 0,
                Optional.empty(), size, Optional.empty(), cast);
    }

    @Test
    void oneChaserByDefault() {
        assertEquals(1, ChaseScenario.SIZE.defaultValue());
        assertEquals(5, ChaseScenario.SIZE.max());
    }

    /**
     * The Kestrel is a Resolution, another class from her Endeavour chasers, and with all five chasers the bubble's
     * rules still hold: six ships, and their blocks within the shared bubble's limit, every hull under 4,096.
     */
    @Test
    void theKestrelIsAnotherClassAndTheWholeCastFitsOneBubble() {
        assertEquals(CastHull.RESOLUTION, ChaseScenario.QUARRY_HULL);
        int hers = CastHull.RESOLUTION.blueprint().blocks().size();
        int each = ChaseScenario.chaserBlueprint(CastHull.ENDEAVOUR, ComponentGrade.CAPITAL).blocks().size();
        assertTrue(hers <= 4_096 && each <= 4_096, () -> hers + " and " + each);
        assertTrue(1 + ChaseScenario.SIZE.max() <= 6, "six ships at most");
        assertTrue(hers + ChaseScenario.SIZE.max() * each
                <= dev.voidcraft.bootstrap.warp.WarpRuntime.CHASE_MAX_BLOCKS, () -> hers + " + 5 x " + each);
    }

    /** Each line he is told is a caption: its first sentence the title, the rest the second line. */
    @Test
    void everyLineIsACaptionTitledByItsFirstSentence() {
        var aboard = ChaseStaging.caption(ChaseStaging.aboardChaser(Warp.Kind.NORMAL, "Endeavour", List.of(), 5),
                ChaseStaging.ABOARD_HOLD_TICKS);
        assertEquals("You are on the Endeavour", aboard.title());
        assertEquals("The Kestrel is already in warp, ahead of you. You go after her in 5 s. Press = to watch it"
                + " like the Movie.", aboard.line());
        assertFalse(aboard.warning());
        assertEquals(ChaseStaging.ABOARD_HOLD_TICKS, aboard.holdTicks());
        var closing = ChaseStaging.caption(ChaseScenario.words(Warp.Kind.NORMAL, true, ChaseScenario.Beat.CLOSING, 2,
                12), ChaseStaging.BEAT_HOLD_TICKS);
        assertEquals("2 VESSELS CLOSING IN", closing.title());
        assertEquals("Contact in 12 s.", closing.line());
        assertTrue(closing.warning(), "a title in capitals is a warning, as the Movie draws it");
        var setup = ChaseStaging.caption(ChaseStaging.building(ChaseScenario.Mode.CHASER, "Endeavour", 1),
                ChaseStaging.SETUP_HOLD_TICKS);
        assertEquals("Setting up: building the Kestrel and your Endeavour", setup.title());
        assertEquals("You are brought aboard when it is ready.", setup.line());
        var one = ChaseStaging.caption("You go after her.", 160);
        assertEquals("You go after her", one.title());
        assertEquals("", one.line());
        String longLine = "x".repeat(300);
        var cut = ChaseStaging.caption("Title. " + longLine, 99_999);
        assertTrue(cut.line().length() <= dev.voidcraft.contract.scenario.ScenarioCaption.LINE_LIMIT);
        assertEquals(dev.voidcraft.contract.scenario.ScenarioCaption.MAX_HOLD_TICKS, cut.holdTicks());
    }

    /**
     * The owner's live test of 30 Dec: "The Kestrel is out of warp at Alpha Centauri, and the chaser comes out
     * beside..." and "... Press = to w...". Every caption a chase can send, from every bridge, by every drive, with
     * one to five chasers, holds every word it was given, and none ends in dots: a title too long goes on in the
     * second line.
     */
    @Test
    void everyCaptionAChaseCanSendIsWholeAndNeverEndsInDots() {
        List<String> lines = new ArrayList<>();
        List<String> five = names(5);
        for (Warp.Kind kind : Warp.Kind.values()) {
            for (boolean quarry : List.of(false, true)) {
                for (ChaseScenario.Beat beat : ChaseScenario.Beat.values()) {
                    for (int count = 1; count <= 5; count++) {
                        for (int seconds : List.of(0, 5, 99)) {
                            lines.add(ChaseScenario.words(kind, quarry, beat, count, seconds));
                        }
                    }
                }
            }
            for (int count = 1; count <= 5; count++) {
                lines.add(ChaseStaging.aboardChaser(kind, five.get(0), five.subList(1, count), 99));
                lines.add(ChaseStaging.aboardQuarry(kind, five.subList(0, count), 99));
            }
        }
        for (ChaseScenario.Mode mode : ChaseScenario.Mode.values()) {
            for (int count = 1; count <= 5; count++) {
                lines.add(ChaseStaging.building(mode, five.get(count - 1), count));
            }
            lines.add(ChaseStaging.charging(mode));
        }
        lines.add(ChaseStaging.sheIsInWarp());
        lines.add(ChaseStaging.readyToGo());
        for (String ship : five) {
            lines.add(ChaseStaging.aboardHelm(ship, 9));
        }
        lines.add(ChaseStaging.WATCH_YOUR_WARP);
        lines.add(ChaseScenario.Fly.CREW_ENGAGES);
        for (Warp.Refusal why : Warp.Refusal.values()) {
            lines.add(five.get(4) + "'s chase came to nothing: " + why.text() + ".");
            lines.add("Your chase came to nothing: " + why.text() + ". Order SLIPSTREAM on her again.");
        }
        // And everything each chase tells as it is flown, ends and fails.
        for (Warp.Kind kind : Warp.Kind.values()) {
            for (boolean quarry : List.of(false, true)) {
                for (int count : List.of(1, 2, 5)) {
                    Chase chase = new Chase(count);
                    run(chase, new ChaseScenario.Hunt(chase, kind, quarry, names(count)), 30_000);
                    Chase lost = new Chase(count);
                    lost.kestrel().transitFor = 437;
                    for (ShipKey chaser : lost.chasers()) {
                        lost.outran.add(chaser.value());
                        lost.drives.get(chaser.value()).transitFor = 150;
                    }
                    run(lost, new ChaseScenario.Hunt(lost, kind, quarry, names(count)), 30_000);
                    Chase never = new Chase(count);
                    never.drives.put(KESTREL, new WarpScenarioLegTest.Drive(true));
                    run(never, new ChaseScenario.Hunt(never, kind, quarry, names(count)), 20_000);
                }
            }
        }
        Chase blind = new Chase(3);
        blind.blind.add(101L);
        run(blind, new ChaseScenario.Hunt(blind, Warp.Kind.NORMAL, false, names(3)), 30_000);
        fly(new Chase(1), 3, 30_000);
        fly(new Chase(1), 2, 30_000);
        fly(new Chase(1), 1, 30_000);
        coached(new Chase(1), Warp.Kind.NORMAL, false, 30_000);
        lines.addAll(beats);
        lines.addAll(coached);
        for (ChaseScenario.Fly.Step step : ChaseScenario.Fly.Step.values()) {
            for (int least : List.of(0, 2, 9)) {
                lines.add(ChaseScenario.Fly.stepWords(step, least) + " 99 s left.");
                lines.add("One step is missing. " + ChaseScenario.Fly.stepWords(step, least));
            }
        }
        lines.add(aboard);

        int limitTitle = dev.voidcraft.contract.scenario.ScenarioCaption.TITLE_LIMIT;
        int limitLine = dev.voidcraft.contract.scenario.ScenarioCaption.LINE_LIMIT;
        for (String line : new TreeSet<>(lines)) {
            if (line.isEmpty()) {
                continue;
            }
            var caption = ChaseStaging.caption(line, ChaseStaging.BEAT_HOLD_TICKS);
            assertTrue(caption.title().length() <= limitTitle && caption.line().length() <= limitLine, line);
            for (String part : List.of(caption.title(), caption.line())) {
                assertFalse(part.endsWith("...") || part.contains("\u2026"), () -> "cut: " + caption + " of " + line);
            }
            assertEquals(spoken(line), spoken(caption.title() + " " + caption.line()),
                    () -> "every word of \"" + line + "\" is shown: " + caption);
        }
    }

    /** A line's words, as they are read: case and the marks between them aside. */
    private static List<String> spoken(String line) {
        return List.of(line.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9'=%/]+", " ").strip()
                .split(" "));
    }

    /** chase-fly brings him to the Helm a second after she is in warp. */
    @Test
    void heIsBroughtToTheHelmOnceSheIsInWarp() {
        Chase chase = new Chase(1);
        ChaseScenario.Fly fly = new ChaseScenario.Fly(chase, Warp.Kind.NORMAL, "Endeavour");
        long boarded = -1;
        for (long now = 0; now < 5_000 && boarded < 0; now++) {
            chase.tick(now);
            fly.tick(new ShipKey(KESTREL), HIS, now, beats::add, notes::add);
            if (fly.readyToBoard(now)) {
                boarded = now;
                aboard = fly.boarded(now);
            }
        }
        long herTransit = chase.transitOn.get(KESTREL);
        assertEquals(herTransit + ChaseScenario.Fly.BOARD_AFTER_TRANSIT_TICKS, boarded);
        assertTrue(aboard.startsWith("You are at the Endeavour's Helm. The Kestrel is already in warp, at factor 1."),
                aboard);
        assertTrue(beats.isEmpty(), () -> "nothing told before he is aboard but the setup: " + beats);
        // The owner, 1 January 2027: = was promised here, with his drive idle and nothing to watch yet.
        assertFalse(aboard.contains("Press " + ChaseStaging.MOVIE_KEY), aboard);
    }

    /**
     * The owner, 1 January 2027: cast to fly Resolution 5, he was told "the Endeavour's Helm". What he reads names
     * the ship cast for him; the default cast keeps its names.
     */
    @Test
    void heIsToldTheNameOfTheShipCastForHim() {
        assertEquals("Endeavour", ChaseScenario.shownName(CastHull.ENDEAVOUR, 0));
        assertEquals("Endeavour B", ChaseScenario.shownName(CastHull.ENDEAVOUR, 1));
        assertEquals("Resolution 5", ChaseScenario.shownName(CastHull.RESOLUTION_5, 0));
        assertEquals("Resolution C", ChaseScenario.shownName(CastHull.RESOLUTION, 2));
        assertTrue(ChaseStaging.aboardHelm(ChaseScenario.shownName(CastHull.RESOLUTION_5, 0), 1)
                .startsWith("You are at the Resolution 5's Helm."));
    }

    /**
     * The coach names the Helm's own keys where they are: WARP is a key of the Helm's NAV page, the factor keys and
     * ENGAGE are on the WARP panel it opens, and that panel's CHASE page holds only the ships, the sides and
     * SLIPSTREAM.
     */
    @Test
    void theCoachNamesTheHelmsKeysWhereTheyAre() {
        assertEquals("Press NAV, then WARP, then CHASE. Pick her and press SLIPSTREAM.",
                ChaseScenario.Fly.stepWords(ChaseScenario.Fly.Step.SLIPSTREAM, 0));
        assertEquals("Set warp factor 5 or more on the WARP panel. Yours is not faster than hers.",
                ChaseScenario.Fly.stepWords(ChaseScenario.Fly.Step.FACTOR, 5));
        assertEquals("No warp factor of yours is faster than hers.",
                ChaseScenario.Fly.stepWords(ChaseScenario.Fly.Step.FACTOR, 0));
        assertEquals("Your drive is charging. Press ENGAGE on the WARP panel once it is ready.",
                ChaseScenario.Fly.stepWords(ChaseScenario.Fly.Step.CHARGING, 5));
        assertEquals("Press ENGAGE on the WARP panel. Your drive is ready.",
                ChaseScenario.Fly.stepWords(ChaseScenario.Fly.Step.ENGAGE, 5));
        assertEquals("Right-click the Helm. The chase is yours to fly.",
                ChaseScenario.Fly.stepWords(ChaseScenario.Fly.Step.HELM, 5));
        String aboard = ChaseStaging.aboardHelm("Endeavour", 9);
        assertTrue(aboard.contains("on the Helm's NAV page press WARP, set your factor, press CHASE, pick her and"
                + " a side and press SLIPSTREAM."), aboard);
        assertFalse(aboard.contains("chase page set your factor"), "the chase page has no factor keys: " + aboard);
    }

    // ---------------------------------------------------------------------------------------------- chase-fly

    private static final ShipKey HIS = new ShipKey(100L);

    /** He flies it: the scenario orders him nothing but his crew's readiness, Engineering's sign-off. */
    private ChaseScenario.Fly fly(Chase chase, int hisFactor, long ticks) {
        // His supercapital scanner reads her wake once she is in warp; nobody reads her forming field first.
        chase.readsWake = true;
        chase.readAfter = Integer.MAX_VALUE;
        ChaseScenario.Fly fly = new ChaseScenario.Fly(chase, Warp.Kind.NORMAL, "Endeavour");
        boolean set = false;
        boolean slipped = false;
        boolean engaged = false;
        for (long now = 0; now < ticks && !fly.over(); now++) {
            chase.tick(now);
            fly.tick(new ShipKey(KESTREL), HIS, now, beats::add, notes::add);
            Warp.Progress his = chase.progress(HIS);
            if (!set) {
                chase.drive(HIS.value() + " factor " + hisFactor);
                set = true;
            } else if (!slipped && chase.scanHandle(HIS, new ShipKey(KESTREL)).isPresent()) {
                chase.drive(HIS.value() + " slipstream 40 behind");
                slipped = true;
            } else if (slipped && !engaged && his.state() == Warp.State.READY && his.confirmed()) {
                chase.drive(HIS.value() + " engage");
                engaged = true;
            }
        }
        return fly;
    }

    @Test
    void sheIsInWarpAlreadyAndHeGivesTheOrdersHimself() {
        Chase chase = new Chase(1);
        ChaseScenario.Fly fly = fly(chase, 3, 30_000);
        assertTrue(fly.over(), beats::toString);
        List<String> his = chase.drives.get(HIS.value()).orders;
        assertEquals(List.of("factor 3", "arm", "confirm", "engage"), his.stream().distinct().toList(),
                "his own orders and his Engineering's sign-off, nothing else");
        assertTrue(chase.transitOn.get(KESTREL) < chase.engagedOn.get(HIS.value()), "she is in warp before he goes");
    }

    /** As the Movie's flyStep: when he is past half way she goes one factor faster, once. */
    @Test
    void halfWaySheGoesOneFactorFasterOnce() {
        Chase chase = new Chase(1);
        fly(chase, 3, 30_000);
        List<String> factors = chase.kestrel().orders.stream().filter(o -> o.startsWith("factor")).toList();
        assertEquals(List.of("factor 1", "factor 2"), factors, chase.kestrel().orders::toString);
        assertTrue(beats.contains("She speeds up. Her warp 2. Yours 3."), beats::toString);
        assertTrue(beats.stream().anyMatch(b -> b.startsWith("You got in: you caught the Kestrel")), beats::toString);
        assertEquals(1, chase.kestrel().count("abort"), "45 s after he is in, she drops out with him");
    }

    /** At her own factor he is not the faster: she pulls away, and he is told which factor would have done. */
    @Test
    void heCanLoseHer() {
        Chase chase = new Chase(1);
        ChaseScenario.Fly fly = fly(chase, 1, 30_000);
        assertTrue(fly.over(), beats::toString);
        assertTrue(beats.contains("She pulls away. Her warp 1. Yours 1."), beats::toString);
        assertEquals("She got away: your warp 1 is not faster than her warp 1 in a chase; warp 2 would have been"
                + " enough. " + ChaseScenario.OVER, beats.get(beats.size() - 1));
        assertEquals(0, chase.kestrel().count("abort"), "she flies on");
    }

    /**
     * The owner's chase of 30 December: "She speeds up. Her warp 2. Yours 9." then "She pulls away" was said at 2
     * against 9. She speeds up only when he is still the faster after it, so at warp 2 against her 1 she keeps her 1,
     * and he catches her.
     */
    @Test
    void sheSpeedsUpOnlyWhileTheChaseStaysWinnable() {
        Chase chase = new Chase(1);
        ChaseScenario.Fly fly = fly(chase, 2, 30_000);
        assertTrue(fly.over(), beats::toString);
        assertEquals(List.of("factor 1"), chase.kestrel().orders.stream().filter(o -> o.startsWith("factor"))
                .toList(), "at 2 she would be as fast as he is: she keeps her 1");
        assertFalse(beats.stream().anyMatch(b -> b.startsWith("She pulls away") || b.startsWith("She speeds up")),
                beats::toString);
        assertTrue(fly.failure().isEmpty(), beats::toString);
        assertTrue(notes.stream().anyMatch(n -> n.contains("she keeps her factor 1")), notes::toString);
    }

    /** chase-fly, the master plan's section 9 step 5: in her bubble he keeps the Helm, and is told so. */
    @Test
    void inHerBubbleHeKeepsTheHelmAndIsToldHowFarHeMayGo() {
        Chase chase = new Chase(1);
        fly(chase, 3, 30_000);
        int in = beats.indexOf("You're in her bubble. The Kestrel is right there.");
        assertTrue(in >= 0, beats::toString);
        assertTrue(beats.get(in + 1).startsWith("The Helm is yours in her bubble"), beats::toString);
        assertTrue(beats.get(in + 1).contains("1,500 m"), beats.get(in + 1));
    }

    /**
     * The owner, 2026-12-31: "you come out beside her" and COMPLETED only when both are out of warp and near each
     * other. He got in, but came out 50 km from her: it says so, and FAILED.
     */
    @Test
    void heComesOutBesideHerOnlyWhenHeIsNearHer() {
        Chase chase = new Chase(1);
        ChaseScenario.Fly near = fly(chase, 3, 30_000);
        assertTrue(near.over() && near.failure().isEmpty(), () -> near.failure() + " " + beats);
        int beside = beats.indexOf("You come out of warp beside her, 300 m off.");
        assertTrue(beside >= 0, beats::toString);
        assertTrue(beats.get(beside + 1).startsWith("You got in: you caught the Kestrel"), beats::toString);
        assertTrue(beats.stream().noneMatch(b -> b.contains("drops out of warp, and you come out")), beats::toString);

        beats.clear();
        Chase far = new Chase(1);
        far.farOut.add(HIS.value());
        ChaseScenario.Fly apart = fly(far, 3, 30_000);
        assertTrue(apart.over(), beats::toString);
        assertTrue(apart.failure().isPresent() && apart.failure().get().contains("50 km from her"),
                () -> apart.failure() + " " + beats);
        assertTrue(beats.stream().noneMatch(b -> b.contains("out of warp beside her") || b.contains("out beside her")),
                beats::toString);

        beats.clear();
        Chase lost = new Chase(1);
        lost.nowhere = true;
        ChaseScenario.Fly unknown = fly(lost, 3, 30_000);
        assertTrue(unknown.failure().isPresent() && unknown.failure().get().contains("not known"),
                () -> unknown.failure() + " " + beats);
    }

    /** Every chaser who got in must come out beside her for COMPLETED; one who came out far off is named. */
    @Test
    void aChaserWhoCameOutFarFromHerIsNamedAndTheChaseFails() {
        Chase chase = new Chase(3);
        ChaseScenario.Hunt all = run(chase, new ChaseScenario.Hunt(chase, Warp.Kind.NORMAL, false, names(3)),
                30_000);
        assertTrue(all.over() && all.failure().isEmpty(), () -> all.failure() + " " + beats);
        assertTrue(beats.get(beats.size() - 1).contains("all 3 come out beside her"), beats::toString);

        beats.clear();
        Chase far = new Chase(3);
        far.farOut.add(101L);
        ChaseScenario.Hunt one = run(far, new ChaseScenario.Hunt(far, Warp.Kind.NORMAL, false, names(3)), 30_000);
        assertTrue(one.over(), beats::toString);
        assertTrue(one.failure().isPresent() && one.failure().get().contains("Endeavour B came out of warp 50 km from"
                + " her"), () -> one.failure() + " " + beats);
        assertTrue(beats.get(beats.size() - 1).contains("2 of 3 come out beside her"), beats::toString);
    }

    /** He flies out past her bubble's edge: he drops out alone, and the scenario says so and is over. */
    @Test
    void flyingOutOfHerBubbleHeDropsOutAloneAndItIsOver() {
        Chase chase = new Chase(1);
        chase.readsWake = true;
        chase.readAfter = Integer.MAX_VALUE;
        ChaseScenario.Fly fly = new ChaseScenario.Fly(chase, Warp.Kind.NORMAL, "Endeavour");
        boolean set = false;
        boolean slipped = false;
        boolean engaged = false;
        boolean left = false;
        for (long now = 0; now < 30_000 && !fly.over(); now++) {
            chase.tick(now);
            fly.tick(new ShipKey(KESTREL), HIS, now, beats::add, notes::add);
            Warp.Progress his = chase.progress(HIS);
            if (!set) {
                chase.drive(HIS.value() + " factor 3");
                set = true;
            } else if (!slipped && chase.scanHandle(HIS, new ShipKey(KESTREL)).isPresent()) {
                chase.drive(HIS.value() + " slipstream 40 behind");
                slipped = true;
            } else if (slipped && !engaged && his.state() == Warp.State.READY && his.confirmed()) {
                chase.drive(HIS.value() + " engage");
                engaged = true;
            } else if (!left && chase.chase(HIS) == Warp.ChaseJoin.IN_BUBBLE
                    && now - chase.inOn.get(HIS.value()) == 200) {
                // He flies 1,500 m from her: the production drive drops him out alone.
                left = true;
                chase.drives.get(HIS.value()).dropCause = Warp.DropCause.LEFT_BUBBLE;
                chase.drives.get(HIS.value()).dropOut();
                chase.inOn.remove(HIS.value());
                chase.slipstreams.remove(HIS.value());
            }
        }
        assertTrue(left, beats::toString);
        assertTrue(fly.over(), beats::toString);
        assertTrue(beats.contains("You flew out of her bubble and dropped out of warp alone."), beats::toString);
        assertTrue(fly.failure().isPresent() && fly.failure().get().contains("dropped out of warp alone"),
                () -> "it is not COMPLETED: " + fly.failure());
        assertEquals(0, chase.kestrel().count("abort"), "she flies on without him");
    }

    // ------------------------------------------------------------------------------------------------- the coach

    /** What chase-fly's coach put on his screen, in order. */
    private final List<String> coached = new ArrayList<>();
    /** When chase-fly brought him to the Helm, -1 before. */
    private long flyBoardedAt = -1;

    /**
     * chase-fly with a player who does nothing (or, {@code helm}, who only comes to the Helm): the coach's captions
     * are gathered in {@link #coached}.
     */
    private ChaseScenario.Fly coached(Chase chase, Warp.Kind kind, boolean helm, long ticks) {
        return coached(chase, kind, helm, ticks, now -> { });
    }

    /** As {@link #coached(Chase, Warp.Kind, boolean, long)}, and {@code also} on every tick once he is aboard. */
    private ChaseScenario.Fly coached(Chase chase, Warp.Kind kind, boolean helm, long ticks,
            java.util.function.LongConsumer also) {
        flyBoardedAt = -1;
        chase.readsWake = true;
        chase.readAfter = Integer.MAX_VALUE;
        chase.atHelm = false;
        ChaseScenario.Fly fly = new ChaseScenario.Fly(chase, kind, "Endeavour");
        for (long now = 0; now < ticks && !fly.over(); now++) {
            chase.tick(now);
            fly.tick(new ShipKey(KESTREL), HIS, now, beats::add, notes::add, coached::add);
            if (fly.readyToBoard(now) && flyBoardedAt < 0) {
                aboard = fly.boarded(now);
                flyBoardedAt = now;
            }
            if (helm && flyBoardedAt >= 0 && now == flyBoardedAt + 60) {
                chase.atHelm = true;
            }
            if (flyBoardedAt >= 0) {
                also.accept(now);
            }
        }
        return fly;
    }

    /**
     * Live, 2027-01-01 (and the owner's own chase): a player brought to the Helm who gives no order was "reminded of
     * HELM" and lost her, because his drive, with no facts when he came aboard, reported factor 0 and later its top:
     * a number that moved, not an order. Whether its facts come late or go, nobody ordering anything is no order:
     * his crew takes the chase and catches her.
     */
    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void aFactorThatMovesByItselfIsNoOrder(boolean factsCome) {
        Chase chase = new Chase(1);
        chase.hisFacts = !factsCome;
        ChaseScenario.Fly fly = coached(chase, Warp.Kind.NORMAL, false, 30_000, now -> {
            if (now == flyBoardedAt + 100) {
                chase.hisFacts = factsCome;
            }
        });
        assertTrue(fly.crewTook(), () -> notes.toString());
        assertTrue(beats.contains(ChaseScenario.Fly.CREW_TAKES), beats::toString);
        assertTrue(notes.stream().noneMatch(n -> n.contains("reminded of")), notes::toString);
        assertTrue(fly.failure().isEmpty(), () -> fly.failure() + " " + beats);
    }

    /** A factor he sets is his order even when it is his top, so the number he is shown does not move. */
    @Test
    void aFactorHeSetsIsAnOrderThoughTheNumberStays() {
        Chase chase = new Chase(1);
        ChaseScenario.Fly fly = coached(chase, Warp.Kind.NORMAL, false, 30_000, now -> {
            if (now == flyBoardedAt + 40) {
                chase.drive(HIS.value() + " factor 3");
            }
        });
        assertFalse(fly.crewTook(), beats::toString);
        assertTrue(notes.stream().anyMatch(n -> n.contains("reminded of")), notes::toString);
    }

    /** His crew took the chase; his drive's top falls by itself (a coil lost): no order of his, they fly on. */
    @Test
    void hisTopFallingIsNoOrderOverHisCrew() {
        Chase chase = new Chase(1);
        long[] took = {-1};
        ChaseScenario.Fly fly = coached(chase, Warp.Kind.NORMAL, false, 30_000, now -> {
            if (took[0] < 0 && notes.stream().anyMatch(n -> n.startsWith("CHASE-COACH no order"))) {
                took[0] = now;
            } else if (took[0] >= 0 && now == took[0] + 5) {
                chase.hisTop = 2;
            }
        });
        assertTrue(took[0] >= 0, notes::toString);
        assertTrue(notes.stream().noneMatch(n -> n.contains("keeps its hands off")), notes::toString);
        assertEquals(List.of("slipstream 40 behind"), chase.slipstreams.get(HIS.value()), "his crew flies on");
        assertTrue(fly.failure().isEmpty(), () -> fly.failure() + " " + beats);
    }

    /**
     * The owner, 2026-12-30: nobody loses a chase by not knowing they had to fly it. With no order 15 s after he is
     * at the Helm, his crew takes the chase by chase's own orders and says so, and catches her.
     */
    @ParameterizedTest
    @EnumSource(Warp.Kind.class)
    void withNoOrderHisCrewTakesTheChaseAndCatchesHer(Warp.Kind kind) {
        flyBoardedAt = -1;
        Chase chase = new Chase(1);
        // In warp his drive reports another factor than his crew set (kept by her, or in her bubble): no order.
        chase.factorInWarp = 1;
        ChaseScenario.Fly fly = coached(chase, kind, false, 30_000);
        assertTrue(fly.over(), beats::toString);
        assertTrue(fly.crewTook(), beats::toString);
        assertTrue(notes.stream().noneMatch(n -> n.contains("keeps its hands off")), notes::toString);
        assertTrue(fly.failure().isEmpty(), () -> fly.failure() + " " + beats);
        assertTrue(beats.contains(ChaseScenario.Fly.CREW_TAKES), beats::toString);
        assertEquals(List.of("slipstream 40 behind"), chase.slipstreams.get(HIS.value()), "chase's own order");
        long took = notes.stream().filter(n -> n.startsWith("CHASE-COACH no order")).count();
        assertEquals(1, took, notes::toString);
        assertTrue(notes.stream().anyMatch(n -> n.startsWith("CHASE-COACH no order " + ChaseScenario.Fly.COACH_TICKS
                + " ticks")), notes::toString);
        assertTrue(beats.stream().anyMatch(b -> b.startsWith("You got in: your crew caught the Kestrel")),
                beats::toString);
        assertEquals("Right-click the Helm. The chase is yours to fly.", coached.get(0), coached::toString);
    }

    /** While it is his to do, the one next step stands on his screen, and changes as each is done. */
    @Test
    void theNextStepStandsOnHisScreenAndChangesAsEachIsDone() {
        flyBoardedAt = -1;
        Chase chase = new Chase(1);
        chase.readsWake = true;
        chase.readAfter = Integer.MAX_VALUE;
        chase.atHelm = false;
        ChaseScenario.Fly fly = new ChaseScenario.Fly(chase, Warp.Kind.NORMAL, "Endeavour");
        boolean slipped = false;
        boolean engaged = false;
        for (long now = 0; now < 30_000 && !fly.over(); now++) {
            chase.tick(now);
            fly.tick(new ShipKey(KESTREL), HIS, now, beats::add, notes::add, coached::add);
            if (fly.readyToBoard(now) && flyBoardedAt < 0) {
                aboard = fly.boarded(now);
                flyBoardedAt = now;
            }
            if (flyBoardedAt < 0) {
                continue;
            }
            Warp.Progress his = chase.progress(HIS);
            if (now == flyBoardedAt + 40) {
                chase.atHelm = true;
            } else if (now == flyBoardedAt + 120) {
                chase.drive(HIS.value() + " slipstream 40 behind");
                slipped = true;
            } else if (slipped && !engaged && his.state() == Warp.State.READY && his.confirmed()) {
                chase.drive(HIS.value() + " engage");
                engaged = true;
            }
        }
        assertTrue(fly.over() && fly.failure().isEmpty(), beats::toString);
        assertFalse(fly.crewTook(), "he gave the order himself");
        List<String> titles = coached.stream().map(c -> ChaseStaging.caption(c, 1).title()).distinct().toList();
        assertEquals(List.of("Right-click the Helm", "Press NAV, then WARP, then CHASE",
                "Your drive is charging"),
                titles.subList(0, 3), coached::toString);
        assertFalse(beats.contains(ChaseScenario.Fly.CREW_TAKES), beats::toString);
    }

    /** One half way through (a factor set, no SLIPSTREAM) is not overridden: he is reminded of the missing step. */
    @Test
    void oneHalfWayThroughIsRemindedNotOverridden() {
        flyBoardedAt = -1;
        Chase chase = new Chase(1);
        chase.readsWake = true;
        chase.readAfter = Integer.MAX_VALUE;
        ChaseScenario.Fly fly = new ChaseScenario.Fly(chase, Warp.Kind.NORMAL, "Endeavour");
        for (long now = 0; now < 30_000 && !fly.over(); now++) {
            chase.tick(now);
            fly.tick(new ShipKey(KESTREL), HIS, now, beats::add, notes::add, coached::add);
            if (fly.readyToBoard(now) && flyBoardedAt < 0) {
                aboard = fly.boarded(now);
                flyBoardedAt = now;
            }
            if (flyBoardedAt >= 0 && now == flyBoardedAt + 40) {
                chase.drive(HIS.value() + " factor 2");
            }
        }
        assertFalse(fly.crewTook(), beats::toString);
        assertFalse(chase.slipstreams.containsKey(HIS.value()), "no SLIPSTREAM given for him");
        assertTrue(beats.contains("One step is missing. Press NAV, then WARP, then CHASE. Pick her and press"
                + " SLIPSTREAM."),
                beats::toString);
        assertEquals("She got away: no chase order was given. " + ChaseScenario.OVER, beats.get(beats.size() - 1));
    }

    /** An order he gives after his crew took the chase wins: the crew gives none after it. */
    @Test
    void anOrderOfHisWinsOverHisCrew() {
        flyBoardedAt = -1;
        Chase chase = new Chase(1);
        chase.readsWake = true;
        chase.readAfter = Integer.MAX_VALUE;
        ChaseScenario.Fly fly = new ChaseScenario.Fly(chase, Warp.Kind.NORMAL, "Endeavour");
        long his = -1;
        int before = 0;
        for (long now = 0; now < 30_000 && !fly.over(); now++) {
            chase.tick(now);
            fly.tick(new ShipKey(KESTREL), HIS, now, beats::add, notes::add, coached::add);
            if (fly.readyToBoard(now) && flyBoardedAt < 0) {
                aboard = fly.boarded(now);
                flyBoardedAt = now;
            }
            if (his < 0 && fly.crewTook()) {
                his = now + 1;
            } else if (now == his) {
                chase.drive(HIS.value() + " factor 2");
                before = chase.drives.get(HIS.value()).orders.size();
            }
        }
        assertTrue(his > 0, beats::toString);
        assertTrue(notes.stream().anyMatch(n -> n.contains("his crew keeps its hands off")), notes::toString);
        List<String> after = chase.drives.get(HIS.value()).orders.subList(before, chase.drives.get(HIS.value())
                .orders.size());
        assertTrue(after.stream().allMatch(o -> o.equals("confirm")), () -> "only his Engineering's sign-off: "
                + after);
    }

    // ------------------------------------------------------------------------------- his crew engages for him

    /** When chase-fly's test saw his drive ready to engage, -1 before. */
    private long hisReadyAt = -1;

    /**
     * chase-fly as the owner flew it on 1 January 2027: he orders SLIPSTREAM himself (and, {@code emergency}, the
     * emergency override while it charges), and then, {@code after} ticks once his drive is ready, gives {@code act};
     * a null {@code act} gives nothing, as when his ENGAGE never reached the drive.
     */
    private ChaseScenario.Fly slipped(Chase chase, boolean emergency, String act, int after) {
        return slipped(chase, emergency, act, after, now -> { });
    }

    /** As {@link #slipped(Chase, boolean, String, int)}, and {@code also} on every tick once he is aboard. */
    private ChaseScenario.Fly slipped(Chase chase, boolean emergency, String act, int after,
            java.util.function.LongConsumer also) {
        flyBoardedAt = -1;
        hisReadyAt = -1;
        chase.readsWake = true;
        chase.readAfter = Integer.MAX_VALUE;
        ChaseScenario.Fly fly = new ChaseScenario.Fly(chase, Warp.Kind.NORMAL, "Endeavour");
        boolean slip = false;
        boolean urgent = false;
        boolean acted = false;
        for (long now = 0; now < 30_000 && !fly.over(); now++) {
            chase.tick(now);
            fly.tick(new ShipKey(KESTREL), HIS, now, beats::add, notes::add, coached::add);
            if (fly.readyToBoard(now) && flyBoardedAt < 0) {
                aboard = fly.boarded(now);
                flyBoardedAt = now;
            }
            if (flyBoardedAt < 0) {
                continue;
            }
            Warp.Progress his = chase.progress(HIS);
            if (!slip && now == flyBoardedAt + 40) {
                chase.drive(HIS.value() + " slipstream 40 behind");
                slip = true;
            } else if (emergency && !urgent && his.state() == Warp.State.CHARGING) {
                chase.drive(HIS.value() + " emergency");
                urgent = true;
            }
            if (hisReadyAt < 0 && his.state() == Warp.State.READY && (his.confirmed() || his.emergency())) {
                hisReadyAt = now;
            }
            if (act != null && !acted && hisReadyAt >= 0 && now == hisReadyAt + after) {
                chase.drive(HIS.value() + " " + act);
                acted = true;
            }
            also.accept(now);
        }
        return fly;
    }

    /** The first tick after {@code since} his drive is ready to engage, -1 before. */
    private static long readyAfter(Chase chase, long since, long now, long was) {
        Warp.Progress his = chase.progress(HIS);
        boolean ready = his.state() == Warp.State.READY && (his.confirmed() || his.emergency());
        return was < 0 && since >= 0 && now > since && ready ? now : was;
    }

    /**
     * His field falls short while it waits for his ENGAGE, inside his grace, and is ready again: a new grace from
     * then, not the old one run out at once; and a factor he set while it charged again is his order for that
     * drive, not hands off.
     */
    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {0, 2})
    void readyAgainHisGraceStartsAgain(int factor) {
        Chase chase = new Chase(1);
        WarpScenarioLegTest.Drive drive = chase.drives.get(HIS.value());
        long[] held = {-1, -1};
        slipped(chase, false, null, 0, now -> {
            if (held[0] < 0 && hisReadyAt >= 0 && now == hisReadyAt + 30) {
                drive.holdBack();
                held[0] = now;
                if (factor > 0) {
                    chase.drive(HIS.value() + " factor " + factor);
                }
            }
            held[1] = held[0] < 0 ? -1 : readyAfter(chase, held[0], now, held[1]);
        });
        assertTrue(held[1] > held[0] + ChaseScenario.Fly.ENGAGE_GRACE_TICKS, () -> "ready again at " + held[1]);
        assertEquals(1, drive.count("engage"), drive.orders::toString);
        assertEquals(held[1] + ChaseScenario.Fly.ENGAGE_GRACE_TICKS + 1, chase.engagedOn.get(HIS.value()),
                () -> "a whole grace from ready again at " + held[1] + ": " + notes);
        assertTrue(beats.contains(ChaseScenario.Fly.CREW_ENGAGES), beats::toString);
    }

    /** His drive's top falls by itself while it waits for his ENGAGE: no factor of his, his crew engages it. */
    @Test
    void hisTopFallingOnceReadyIsNoFactorOfHis() {
        Chase chase = new Chase(1);
        slipped(chase, false, null, 0, now -> {
            if (hisReadyAt >= 0 && now == hisReadyAt + 10) {
                chase.hisTop = 2;
            }
        });
        assertTrue(notes.stream().noneMatch(n -> n.contains("hands off")), notes::toString);
        assertEquals(1, chase.drives.get(HIS.value()).count("engage"), chase.drives.get(HIS.value()).orders::toString);
        assertEquals(hisReadyAt + ChaseScenario.Fly.ENGAGE_GRACE_TICKS + 1, chase.engagedOn.get(HIS.value()));
    }

    /**
     * He calls his drive off once it is ready (hands off), then orders the chase again: that is a new drive of his,
     * and his crew engages it after a grace of its own.
     */
    @Test
    void anAbortIsHandsOffForThatDriveOnly() {
        Chase chase = new Chase(1);
        WarpScenarioLegTest.Drive drive = chase.drives.get(HIS.value());
        long[] again = {-1, -1};
        slipped(chase, false, "abort", 10, now -> {
            if (again[0] < 0 && hisReadyAt >= 0 && now == hisReadyAt + 40) {
                chase.drive(HIS.value() + " slipstream 40 behind");
                again[0] = now;
            }
            again[1] = readyAfter(chase, again[0], now, again[1]);
        });
        assertTrue(notes.stream().anyMatch(n -> n.startsWith("CHASE-ENGAGE") && n.contains("hands off")),
                notes::toString);
        assertTrue(again[1] > 0, () -> "ready again: " + drive.orders);
        assertEquals(1, drive.count("engage"), drive.orders::toString);
        assertEquals(again[1] + ChaseScenario.Fly.ENGAGE_GRACE_TICKS + 1, chase.engagedOn.get(HIS.value()),
                () -> "ready again at " + again[1] + ": " + notes);
    }

    /**
     * His crew engages only while he is aboard: gone when his grace runs out, they wait; back while it still
     * catches her, they engage then. Never back, they engage nothing.
     */
    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void hisCrewEngagesOnlyWhileHeIsAboard(boolean back) {
        Chase chase = new Chase(1);
        WarpScenarioLegTest.Drive drive = chase.drives.get(HIS.value());
        long[] returned = {-1};
        slipped(chase, false, null, 0, now -> {
            if (hisReadyAt >= 0 && now == hisReadyAt + 10) {
                chase.hisAboard = false;
            } else if (back && hisReadyAt >= 0 && now == hisReadyAt + ChaseScenario.Fly.ENGAGE_GRACE_TICKS + 40) {
                chase.hisAboard = true;
                returned[0] = now;
            }
        });
        if (back) {
            assertEquals(1, drive.count("engage"), drive.orders::toString);
            assertEquals(returned[0] + 2, chase.engagedOn.get(HIS.value()), () -> "once he is back: " + notes);
        } else {
            assertEquals(0, drive.count("engage"), drive.orders::toString);
            assertFalse(beats.contains(ChaseScenario.Fly.CREW_ENGAGES), beats::toString);
        }
        assertTrue(notes.stream().anyMatch(n -> n.startsWith("CHASE-ENGAGE") && n.contains("not aboard")),
                notes::toString);
    }

    /**
     * The owner, 1 January 2027: he ordered the chase, his drive was ready and signed off, and his ENGAGE never
     * reached it; she arrived with him still at READY. His crew engages it for him a few seconds after it is ready,
     * says so, and he catches her.
     */
    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void hisDriveReadyAndNotEngagedHisCrewEngagesIt(boolean emergency) {
        Chase chase = new Chase(1);
        ChaseScenario.Fly fly = slipped(chase, emergency, null, 0);
        assertTrue(hisReadyAt >= 0, beats::toString);
        assertFalse(fly.crewTook(), "he ordered the chase: his crew did not take it");
        assertTrue(beats.contains(ChaseScenario.Fly.CREW_ENGAGES), beats::toString);
        assertEquals(1, chase.drives.get(HIS.value()).count("engage"), chase.drives.get(HIS.value()).orders::toString);
        assertEquals(hisReadyAt + ChaseScenario.Fly.ENGAGE_GRACE_TICKS + 1, chase.engagedOn.get(HIS.value()),
                "his crew engages once his grace is over, and the drive takes it on the next tick");
        assertTrue(fly.over() && fly.failure().isEmpty(), () -> fly.failure() + " " + beats);
        assertEquals(List.of("slipstream 40 behind"), chase.slipstreams.get(HIS.value()), "his own chase order only");
        // = is told once, when his drive starts charging: there is his warp to watch from then.
        assertEquals(1, beats.stream().filter(ChaseStaging.WATCH_YOUR_WARP::equals).count(), beats::toString);
    }

    /** He engages inside his grace: his crew gives no order. */
    @Test
    void heEngagesInTimeAndHisCrewDoesNothing() {
        Chase chase = new Chase(1);
        ChaseScenario.Fly fly = slipped(chase, false, "engage", 20);
        assertEquals(1, chase.drives.get(HIS.value()).count("engage"), chase.drives.get(HIS.value()).orders::toString);
        assertFalse(beats.contains(ChaseScenario.Fly.CREW_ENGAGES), beats::toString);
        assertTrue(fly.over() && fly.failure().isEmpty(), () -> fly.failure() + " " + beats);
    }

    /** He calls his drive off, or sets a factor, once it is ready: hands off, his crew engages nothing. */
    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"abort", "factor 2"})
    void anAbortOrAFactorOfHisOnceReadyIsHandsOff(String act) {
        Chase chase = new Chase(1);
        slipped(chase, false, act, 10);
        assertEquals(0, chase.drives.get(HIS.value()).count("engage"), chase.drives.get(HIS.value()).orders::toString);
        assertFalse(beats.contains(ChaseScenario.Fly.CREW_ENGAGES), beats::toString);
        assertTrue(notes.stream().anyMatch(n -> n.startsWith("CHASE-ENGAGE") && n.contains("hands off")),
                notes::toString);
    }

    /**
     * When his crew engages: his grace after the drive is ready, never later than a second before the last tick
     * that still catches her, and at once when that is already past.
     */
    @Test
    void hisCrewEngagesAfterHisGraceAndNeverTooLate() {
        long grace = ChaseScenario.Fly.ENGAGE_GRACE_TICKS;
        long margin = ChaseScenario.Fly.ENGAGE_MARGIN_TICKS;
        assertEquals(1_000 + grace, ChaseScenario.Fly.crewEngagesAt(1_000, java.util.OptionalLong.empty()));
        assertEquals(1_000 + grace, ChaseScenario.Fly.crewEngagesAt(1_000, java.util.OptionalLong.of(5_000)));
        assertEquals(1_030 - margin, ChaseScenario.Fly.crewEngagesAt(1_000, java.util.OptionalLong.of(1_030)));
        assertEquals(1_000, ChaseScenario.Fly.crewEngagesAt(1_000, java.util.OptionalLong.of(1_005)));
        assertTrue(grace >= 40 && grace <= 100, "a few seconds");
    }

    /** "Contact in 17 s" stood still as a title: it is the line under one, which his client counts down. */
    @Test
    void contactCountsDownInTheLineUnderATitle() {
        Chase chase = new Chase(1);
        fly(chase, 3, 30_000);
        String contact = beats.stream().filter(b -> b.contains("Contact in")).findFirst().orElseThrow();
        var caption = ChaseStaging.caption(contact, ChaseStaging.BEAT_HOLD_TICKS);
        assertEquals("Closing in on her", caption.title());
        assertTrue(caption.line().matches("Contact in \\d+ s\\."), caption::toString);
    }

    /** The end says why: the factor that would have done, or how late; and one who came out first is never told
     * she arrived first. */
    @Test
    void theStepsAndTheWordsForThem() {
        assertEquals(ChaseScenario.Fly.Step.HELM, ChaseScenario.Fly.next(false, Warp.ChaseJoin.NONE, true,
                Warp.State.IDLE));
        assertEquals(ChaseScenario.Fly.Step.SLIPSTREAM, ChaseScenario.Fly.next(true, Warp.ChaseJoin.NONE, true,
                Warp.State.IDLE));
        assertEquals(ChaseScenario.Fly.Step.SLIPSTREAM, ChaseScenario.Fly.next(true, Warp.ChaseJoin.FAILED, true,
                Warp.State.IDLE));
        assertEquals(ChaseScenario.Fly.Step.FACTOR, ChaseScenario.Fly.next(true, Warp.ChaseJoin.PURSUING, false,
                Warp.State.TRANSIT));
        assertEquals(ChaseScenario.Fly.Step.CHARGING, ChaseScenario.Fly.next(true, Warp.ChaseJoin.PURSUING, true,
                Warp.State.CHARGING));
        assertEquals(ChaseScenario.Fly.Step.ENGAGE, ChaseScenario.Fly.next(true, Warp.ChaseJoin.PURSUING, true,
                Warp.State.READY));
        assertEquals(ChaseScenario.Fly.Step.NONE, ChaseScenario.Fly.next(false, Warp.ChaseJoin.PURSUING, true,
                Warp.State.TRANSIT), "on his way: nothing is his to do, at the Helm or not");
        assertEquals(ChaseScenario.Fly.Step.NONE, ChaseScenario.Fly.next(false, Warp.ChaseJoin.IN_BUBBLE, true,
                Warp.State.TRANSIT));
        assertEquals(2, ChaseScenario.leastFaster(1, Warp.Kind.NORMAL, 9));
        assertEquals(0, ChaseScenario.leastFaster(8, Warp.Kind.NORMAL, 9), "warp 9 is the most a chase counts");
        assertEquals(9, ChaseScenario.leastFaster(8, Warp.Kind.TRANSWARP, 9));
        assertTrue(ChaseScenario.faster(9, 2, Warp.Kind.NORMAL));
        assertFalse(ChaseScenario.faster(2, 2, Warp.Kind.RIPTIDE));
        // She at 500 permille going 1 a tick, he from the start at 5: in transit within 300 ticks, he is on her at 500,
        // the tick she is at the end.
        assertEquals(300.0, ChaseScenario.latestStart(500, 1.0, 5.0), 1e-9);
        assertTrue(Double.isNaN(ChaseScenario.latestStart(500, 1.0, 1.0)));
        assertTrue(Double.isNaN(ChaseScenario.latestStart(950, 1.0, 5.0)), "too late from the start");
    }

    /** C4: the scenario list says which runs by itself and which you fly, for every drive. */
    @Test
    void theListSaysWhichChasesByItselfAndWhichYouFly() {
        for (Warp.Kind kind : Warp.Kind.values()) {
            assertTrue(chase(ChaseScenario.Mode.CHASER, kind).summary().startsWith("it chases by itself"));
            assertTrue(chase(ChaseScenario.Mode.QUARRY, kind).summary().startsWith("it chases by itself"));
            assertTrue(chase(ChaseScenario.Mode.FLY, kind).summary().startsWith("you fly it yourself"));
        }
    }

    /**
     * B: the trip must leave a slow player time to fly it: on the owner's server (5 s a light-year) it does by Warp
     * and Riptide. By Transwarp her whole warp there is 49 s against the 65 s he needs, so it is refused with the pace
     * that makes room, and at 7 s it is flown; at 1.5 s no drive leaves him time, and it says what to set.
     */
    /**
     * The owner, 2026-12-31: a scenario runs when it is typed without numbers. Every chase name, typed plainly, is
     * accepted on a server at the owner's 5 s a light-year and at the default 30: the fly versions fly at a pace of
     * their own, with room over what a slow player needs at the drive's own charge: Transwarp 16 (13.9 needed),
     * Riptide 7 (6.1 needed), Warp 5.
     */
    @Test
    void everyChaseNameTypedPlainlyIsAccepted() {
        double lane = 4.37 * dev.voidcraft.domain.navigation.NavigationChartsParser.METRES_PER_LIGHT_YEAR;
        List<String> names = new ArrayList<>();
        for (Warp.Kind kind : Warp.Kind.values()) {
            for (ChaseScenario.Mode mode : ChaseScenario.Mode.values()) {
                ChaseScenario chase = new ChaseScenario(mode, kind, new Chase(1));
                names.add(chase.id());
                int size = chase.size().map(allowed -> allowed.resolve(chase.id(), OptionalInt.empty())).orElse(0);
                for (double server : new double[] {5.0, 30.0}) {
                    assertEquals(Optional.empty(), ChaseScenario.refusal(mode, kind, lane, server, size),
                            chase.id() + " typed plainly on a server at " + server + " s a light-year");
                }
            }
        }
        assertTrue(new ChaseScenario(ChaseScenario.Mode.FLY, Warp.Kind.TRANSWARP, new Chase(1)).summary()
                .contains("seconds a light-year (16 with none)"), "the help says what its number is");
        assertEquals(List.of("chase", "chase-quarry", "chase-fly", "transwarp-chase", "transwarp-chase-quarry",
                "transwarp-chase-fly", "riptide-chase", "riptide-chase-quarry", "riptide-chase-fly"), names);
        assertEquals(16, new ChaseScenario(ChaseScenario.Mode.FLY, Warp.Kind.TRANSWARP, new Chase(1)).size()
                .orElseThrow().defaultValue());
        assertEquals(5, new ChaseScenario(ChaseScenario.Mode.FLY, Warp.Kind.NORMAL, new Chase(1)).size()
                .orElseThrow().defaultValue());
        assertEquals(7, new ChaseScenario(ChaseScenario.Mode.FLY, Warp.Kind.RIPTIDE, new Chase(1)).size()
                .orElseThrow().defaultValue());
    }

    /** A pace typed after a fly name is flown as typed, and refused in words when it is too fast. */
    @Test
    void aPaceTypedAfterAFlyNameIsKeptAndRefusedWhenTooFast() {
        double lane = 4.37 * dev.voidcraft.domain.navigation.NavigationChartsParser.METRES_PER_LIGHT_YEAR;
        ChaseScenario fly = new ChaseScenario(ChaseScenario.Mode.FLY, Warp.Kind.TRANSWARP, new Chase(1));
        assertEquals(6, fly.size().orElseThrow().resolve(fly.id(), OptionalInt.of(6)), "as typed");
        Optional<String> six = ChaseScenario.refusal(ChaseScenario.Mode.FLY, Warp.Kind.TRANSWARP, lane, 30.0, 6);
        assertTrue(six.isPresent() && six.get().contains("at least 13.9")
                && six.get().contains("transwarp-chase-fly 14") && six.get().contains("with no number"), six::toString);
        assertEquals(Optional.empty(), ChaseScenario.refusal(ChaseScenario.Mode.FLY, Warp.Kind.TRANSWARP, lane, 5.0,
                14), "14 is enough, whatever the server's own pace");
        assertTrue(ChaseScenario.refusal(ChaseScenario.Mode.FLY, Warp.Kind.NORMAL, lane, 30.0, 1).isPresent());
        // A chase you watch takes no pace: its number is its chasers, and it goes at the server's.
        assertTrue(ChaseScenario.refusal(ChaseScenario.Mode.CHASER, Warp.Kind.TRANSWARP, lane, 1.5, 2).isPresent());
    }

    /** The run's pace is set on both ships before the Kestrel is armed, and is what her warp is reckoned at. */
    @Test
    void aFlownChaseSetsItsPaceOnBothShipsBeforeSheIsArmed() {
        Chase chase = new Chase(1);
        ChaseScenario.Fly fly = new ChaseScenario.Fly(chase, Warp.Kind.TRANSWARP, "Endeavour",
                java.util.OptionalDouble.of(8));
        fly.tick(new ShipKey(KESTREL), HIS, 0, beats::add, notes::add, coached::add);
        assertEquals(Map.of(KESTREL, 8.0, HIS.value(), 8.0), chase.paces);
        int paced = chase.said.indexOf("pace " + KESTREL + " 8.0");
        int armed = chase.said.indexOf(KESTREL + " arm");
        assertTrue(paced >= 0 && (armed < 0 || paced < armed), chase.said::toString);
        assertEquals(List.of(new ShipKey(KESTREL), HIS), fly.paced());
    }

    @ParameterizedTest
    @EnumSource(Warp.Kind.class)
    void aChaseYouFlyLeavesASlowPlayerTime(Warp.Kind kind) {
        double lane = 4.37 * dev.voidcraft.domain.navigation.NavigationChartsParser.METRES_PER_LIGHT_YEAR;
        Optional<String> owners = ChaseScenario.tooFast(ChaseScenario.Mode.FLY, kind, lane, 5.0);
        if (kind == Warp.Kind.TRANSWARP) {
            assertTrue(owners.isPresent() && owners.get().contains("at least 13.9 s a light-year"), owners::toString);
            assertEquals(Optional.empty(), ChaseScenario.tooFast(ChaseScenario.Mode.FLY, kind, lane, 14.0));
        } else if (kind == Warp.Kind.RIPTIDE) {
            // Her drive charges twice as long as a normal one (2026-12-31: 386 ticks against 194).
            assertTrue(owners.isPresent() && owners.get().contains("at least 6.1 s a light-year"), owners::toString);
            assertEquals(Optional.empty(), ChaseScenario.tooFast(ChaseScenario.Mode.FLY, kind, lane, 7.0));
        } else {
            assertEquals(Optional.empty(), owners);
        }
        Optional<String> refused = ChaseScenario.tooFast(ChaseScenario.Mode.FLY, kind, lane, 1.5);
        assertTrue(refused.isPresent() && refused.get().startsWith("That pace is too fast for a chase you fly"),
                refused::toString);
    }
}
