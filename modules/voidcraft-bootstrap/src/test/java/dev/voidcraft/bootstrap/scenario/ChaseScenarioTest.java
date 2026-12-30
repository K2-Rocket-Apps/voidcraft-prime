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
        /** The chasers whose scanner never reads her. */
        final Set<Long> blind = new HashSet<>();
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

        @Override
        public List<String> drive(String request) {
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

        @Override
        public Warp.Progress progress(ShipKey ship) {
            Warp.Progress p = drives.get(ship.value()).progress(ship);
            int f = factor.getOrDefault(ship.value(), 0);
            return new Warp.Progress(p.request(), p.state(), p.refusal(), p.dropCause(), p.fromName(), p.toName(),
                    p.chargePermille(), p.coilHeatPermille(), (int) Math.min(1000, along.getOrDefault(ship.value(),
                            0.0)), p.etaTicks(), p.confirmed(), 0f, 0f, p.checks(), false, 0, 0, Warp.Refusal.NONE,
                    List.of(), 0, p.kind(), f == 0 ? 3 : f, 3, 1);
        }

        @Override
        public Warp.Progress readiness(ShipKey ship) {
            return drives.get(ship.value()).readiness(ship);
        }

        @Override
        public Optional<WorldPoint> arrival(ShipKey ship) {
            return Optional.empty();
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
            int transit = transitFor.getOrDefault(ship, 0);
            return transit >= 400 ? Warp.ChaseJoin.BREAKING_IN : Warp.ChaseJoin.PURSUING;
        }

        @Override
        public Warp.Refusal chaseWhy(ShipKey chaser) {
            return chase(chaser) == Warp.ChaseJoin.FAILED ? Warp.Refusal.NOT_FASTER : Warp.Refusal.NONE;
        }

        @Override
        public OptionalInt tearIn(ShipKey chaser) {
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
                    if (transitFor.get(ship) >= 500 && chase(chaser) == Warp.ChaseJoin.BREAKING_IN) {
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

    private ChaseScenario.Hunt run(Chase chase, ChaseScenario.Hunt hunt, long ticks) {
        for (long now = 0; now < ticks && !hunt.over(); now++) {
            chase.tick(now);
            hunt.tick(new ShipKey(KESTREL), chase.chasers(), now, beats::add, notes::add);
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
            assertEquals(Optional.of(new ScenarioSize("chasers", 1, 5, 2)), found.size(), name);
        }
        for (String name : List.of("chase-fly", "transwarp-chase-fly", "riptide-chase-fly")) {
            ScenarioDefinition found = registry.find(name).orElseThrow(() -> new AssertionError(name));
            assertEquals(Optional.empty(), found.size(), name + ": one ship, his");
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
            assertEquals("endeavour", role.options().get(0).id(), role.id());
            assertTrue(role.options().size() > 1, role.id() + " offers more than one ship");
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
        assertTrue(engaged.iterator().next() <= herTransit + ChaseScenario.HEAD_START_TICKS + 2,
                () -> "and not long after: " + engaged);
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
        assertTrue(beats.contains("The Kestrel is in warp. You go after her in 8 s."), beats::toString);
        assertTrue(beats.contains("All 3 of you go after her."), beats::toString);
        assertTrue(beats.contains("Their bubble is dead ahead. Every ship is in her own bubble."), beats::toString);
        assertTrue(beats.stream().anyMatch(b -> b.matches("You're faster, so it gets closer\\. Contact in \\d+ s\\.")),
                beats::toString);
        assertTrue(beats.contains("Nearly there. Each ship picks her own spot."), beats::toString);
        assertTrue(beats.contains("Your ships are round them. The Kestrel is right there."), beats::toString);

        beats.clear();
        Chase hers = new Chase(3);
        run(hers, new ChaseScenario.Hunt(hers, Warp.Kind.NORMAL, true, names(3)), 30_000);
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

    // ---------------------------------------------------------------------------------------------- chase-fly

    private static final ShipKey HIS = new ShipKey(100L);

    /** He flies it: the scenario orders him nothing but his crew's readiness, Engineering's sign-off. */
    private ChaseScenario.Fly fly(Chase chase, int hisFactor, long ticks) {
        // His supercapital scanner reads her wake once she is in warp; nobody reads her forming field first.
        chase.readsWake = true;
        chase.readAfter = Integer.MAX_VALUE;
        ChaseScenario.Fly fly = new ChaseScenario.Fly(chase, Warp.Kind.NORMAL);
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

    @Test
    void heCanLoseHer() {
        Chase chase = new Chase(1);
        ChaseScenario.Fly fly = fly(chase, 2, 30_000);
        assertTrue(fly.over(), beats::toString);
        assertTrue(beats.contains("She pulls away. Her warp 2. Yours 2."), beats::toString);
        assertTrue(beats.get(beats.size() - 1).startsWith("She got away"), beats::toString);
        assertEquals(0, chase.kestrel().count("abort"), "she flies on");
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

    /** He flies out past her bubble's edge: he drops out alone, and the scenario says so and is over. */
    @Test
    void flyingOutOfHerBubbleHeDropsOutAloneAndItIsOver() {
        Chase chase = new Chase(1);
        chase.readsWake = true;
        chase.readAfter = Integer.MAX_VALUE;
        ChaseScenario.Fly fly = new ChaseScenario.Fly(chase, Warp.Kind.NORMAL);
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
        assertEquals(0, chase.kestrel().count("abort"), "she flies on without him");
    }
}
