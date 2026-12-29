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
 * ADR-0187's scenario: a slipstream chase that runs by itself. The Kestrel goes to warp; the chasers' Helms order
 * SLIPSTREAM on her as soon as their scanners read her field, charge, and go after her together once she is on her way;
 * the player is told the read, the going, the break-in and the ride, and has no page to find. Each ship's drive is
 * {@link WarpScenarioLegTest.Drive}, which does what the production drive's states do; a chaser's SLIPSTREAM arms her,
 * as the production order does through INTERCEPT's ARM.
 */
class ChaseScenarioTest {

    private static final long KESTREL = 900L;

    /** The Kestrel's drive and each chaser's, ordered as the scenario orders: "<ship> <order>". */
    private static class Chase implements WarpScenario.Orders {
        final Map<Long, WarpScenarioLegTest.Drive> drives = new LinkedHashMap<>();
        final Map<Long, List<String>> slipstreams = new HashMap<>();
        final Map<Long, Long> engagedOn = new HashMap<>();
        /** The chasers whose scanner never reads her. */
        final Set<Long> blind = new HashSet<>();
        /** How long a chaser's scanner takes to read her field once it forms, ticks. */
        int readAfter = 20;
        private final Map<Long, Integer> formingFor = new HashMap<>();
        private final Map<Long, Integer> transitFor = new HashMap<>();
        final List<String> navigation = new ArrayList<>();

        Chase(int chasers) {
            drives.put(KESTREL, new WarpScenarioLegTest.Drive(false));
            for (int i = 0; i < chasers; i++) {
                drives.put(100L + i, new WarpScenarioLegTest.Drive(false));
            }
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
            return drives.get(ship).drive(request);
        }

        @Override
        public Warp.Progress progress(ShipKey ship) {
            return drives.get(ship.value()).progress(ship);
        }

        @Override
        public Warp.Progress readiness(ShipKey ship) {
            return drives.get(ship.value()).readiness(ship);
        }

        @Override
        public Optional<WorldPoint> arrival(ShipKey ship) {
            return Optional.empty();
        }

        @Override
        public OptionalInt scanHandle(ShipKey observer, ShipKey target) {
            boolean forming = kestrel().state == Warp.State.CHARGING || kestrel().state == Warp.State.READY
                    || kestrel().state == Warp.State.ENGAGING;
            return target.value() == KESTREL && forming && !blind.contains(observer.value())
                    && formingFor.getOrDefault(KESTREL, 0) >= readAfter
                    ? OptionalInt.of(40 + (int) (observer.value() - 100)) : OptionalInt.empty();
        }

        @Override
        public Warp.ChaseJoin chase(ShipKey chaser) {
            if (!slipstreams.containsKey(chaser.value())) {
                return Warp.ChaseJoin.NONE;
            }
            int transit = transitFor.getOrDefault(chaser.value(), 0);
            return transit >= 120 ? Warp.ChaseJoin.IN_BUBBLE : transit >= 20 ? Warp.ChaseJoin.BREAKING_IN
                    : Warp.ChaseJoin.PURSUING;
        }

        void tick(long now) {
            drives.forEach((ship, drive) -> {
                Warp.State before = drive.state;
                drive.tick();
                if (before != Warp.State.ENGAGING && drive.state == Warp.State.ENGAGING) {
                    engagedOn.put(ship, now);
                }
            });
            boolean forming = kestrel().state == Warp.State.CHARGING || kestrel().state == Warp.State.READY
                    || kestrel().state == Warp.State.ENGAGING;
            formingFor.merge(KESTREL, forming ? 1 : 0, (a, b) -> b == 0 ? a : a + 1);
            for (ShipKey chaser : chasers()) {
                if (drives.get(chaser.value()).state == Warp.State.TRANSIT) {
                    transitFor.merge(chaser.value(), 1, Integer::sum);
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

    @Test
    void itIsRegisteredByNameForEveryDriveAndBothBridges() {
        ScenarioRegistry registry = ScenarioCatalog.builtIn();
        for (Warp.Kind kind : Warp.Kind.values()) {
            registry = registry.register(new ChaseScenario(false, kind, new Chase(1)))
                    .register(new ChaseScenario(true, kind, new Chase(1)));
        }
        for (String name : List.of("chase", "chase-quarry", "transwarp-chase", "transwarp-chase-quarry",
                "riptide-chase", "riptide-chase-quarry")) {
            ScenarioDefinition found = registry.find(name).orElseThrow(() -> new AssertionError(name));
            assertFalse(found.guardsArena(), name);
            assertEquals(Optional.of(new ScenarioSize("chasers", 1, 5, 2)), found.size(), name);
        }
    }

    @Test
    void itIsBuiltInSpaceWhereverThePlayerStands() {
        UUID player = UUID.randomUUID();
        ScenarioStartRequest asked = new ScenarioStartRequest(new DimensionKey("minecraft", "overworld"),
                new WorldPoint(1, 70, 2), 90, Optional.of(player));
        ScenarioStartRequest settled = new ChaseScenario(false, Warp.Kind.NORMAL, new Chase(1)).settle(asked);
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
        List<BlockCell> places = new ChaseScenario(false, Warp.Kind.NORMAL, lane).places(chasers);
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

    /** One block differs: a capital warp scanner, which reads the lane SLIPSTREAM needs. */
    @Test
    void aChaserIsTheEndeavourWithACapitalWarpScanner() {
        Blueprint hers = EndeavourHull.blueprint();
        Blueprint chaser = ChaseScenario.chaserBlueprint();
        assertEquals(hers.blocks().keySet(), chaser.blocks().keySet());
        List<BlockCell> differ = new ArrayList<>();
        hers.blocks().forEach((cell, placement) -> {
            if (!placement.equals(chaser.blocks().get(cell))) {
                differ.add(cell);
            }
        });
        assertEquals(List.of(EndeavourHull.WARP_SCANNER_CELL), differ);
        assertEquals(GradedBlocks.variant(WarpScannerTypes.WARP_SCANNER_BLOCK, ComponentGrade.CAPITAL),
                chaser.blocks().get(EndeavourHull.WARP_SCANNER_CELL).type());
    }

    @ParameterizedTest
    @EnumSource(Warp.Kind.class)
    void sheGoesAtFactorOneAndTheyGoAfterHerTogetherAndBreakIn(Warp.Kind kind) {
        int count = 3;
        Chase chase = new Chase(count);
        ChaseScenario.Hunt hunt = run(chase, new ChaseScenario.Hunt(chase, kind, false, names(count)), 20_000);
        assertTrue(hunt.over(), beats::toString);

        WarpScenarioLegTest.Drive kestrel = chase.kestrel();
        assertEquals("factor " + ChaseScenario.QUARRY_FACTOR, kestrel.orders.get(0), "set before she is armed");
        assertEquals(1, kestrel.count("arm"), kestrel.orders::toString);
        assertEquals(1, kestrel.count("engage"), kestrel.orders::toString);
        assertEquals(kind, kestrel.kind);
        assertEquals(1, chase.navigation.size(), "only her route is planned by hand: SLIPSTREAM plans theirs");

        Set<Long> engaged = new TreeSet<>();
        for (int i = 0; i < count; i++) {
            long ship = 100L + i;
            assertEquals(List.of("slipstream " + (40 + i) + " " + ChaseScenario.SIDES.get(i)),
                    chase.slipstreams.get(ship), "each orders SLIPSTREAM once, on her own side");
            assertEquals(kind, chase.drives.get(ship).kind);
            assertEquals(1, chase.drives.get(ship).count("engage"));
            engaged.add(chase.engagedOn.get(ship));
        }
        assertEquals(1, engaged.size(), () -> "they go together, not at " + engaged);
        assertTrue(engaged.iterator().next() > chase.engagedOn.get(KESTREL), "after her, never ahead of her");

        assertEquals(List.of(
                "Your warp scanner reads the Kestrel's field, bound for Alpha Centauri: your Helm orders SLIPSTREAM"
                        + " behind her.",
                "All 3 of you go to warp after the Kestrel.",
                "Breaking in: the Kestrel's wall gives in a few seconds.",
                "You are in her bubble, with Endeavour B and Endeavour C: they ride the Kestrel's field to Alpha"
                        + " Centauri.",
                "The Kestrel is out of warp at Alpha Centauri, with 3 of 3 chasers out beside her. "
                        + ChaseScenario.AGAIN), beats);
    }

    @Test
    void fromHerBridgeThePlayerIsToldWhatComesForHer() {
        Chase chase = new Chase(2);
        ChaseScenario.Hunt hunt = new ChaseScenario.Hunt(chase, Warp.Kind.NORMAL, true, names(2));
        assertTrue(hunt.opening().startsWith("You have the Kestrel's bridge."), hunt.opening());
        run(chase, hunt, 20_000);
        assertEquals(List.of(
                "Their warp scanners have read her field: they order SLIPSTREAM on her.",
                "2 ships go to warp after her.",
                "They are breaking into her bubble: her wall gives in a few seconds.",
                "Endeavour and Endeavour B are in her bubble: they ride the Kestrel's field to Alpha Centauri.",
                "The Kestrel is out of warp at Alpha Centauri, with 2 of 2 chasers out beside her. "
                        + ChaseScenario.AGAIN), beats);
    }

    @Test
    void oneWhoseScannerNeverReadsHerStaysBehindAndTheOthersGo() {
        Chase chase = new Chase(3);
        chase.blind.add(101L);
        run(chase, new ChaseScenario.Hunt(chase, Warp.Kind.NORMAL, false, names(3)), 20_000);
        assertFalse(chase.slipstreams.containsKey(101L), "nothing to pursue, so no order");
        assertEquals(0, chase.drives.get(101L).count("engage"));
        assertEquals(1, chase.drives.get(100L).count("engage"));
        assertEquals(1, chase.drives.get(102L).count("engage"));
        assertTrue(beats.contains("Endeavour B stays behind: her warp scanner never read the Kestrel's field."),
                beats::toString);
        assertTrue(beats.contains("All 2 of you go to warp after the Kestrel."), beats::toString);
    }

    @Test
    void aFailedChaseIsSaidInItsOwnWords() {
        Chase chase = new Chase(1) {
            @Override
            public Warp.ChaseJoin chase(ShipKey chaser) {
                return slipstreams.containsKey(chaser.value()) && drives.get(chaser.value()).state
                        == Warp.State.TRANSIT ? Warp.ChaseJoin.FAILED : Warp.ChaseJoin.NONE;
            }

            @Override
            public Warp.Refusal chaseWhy(ShipKey chaser) {
                return Warp.Refusal.NOT_FASTER;
            }
        };
        run(chase, new ChaseScenario.Hunt(chase, Warp.Kind.NORMAL, false, names(1)), 20_000);
        assertTrue(beats.contains("Endeavour's chase came to nothing: " + Warp.Refusal.NOT_FASTER.text() + "."),
                beats::toString);
        assertTrue(beats.get(beats.size() - 1).startsWith("The Kestrel is out of warp at Alpha Centauri, and nobody"
                + " caught her."), beats::toString);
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
}
