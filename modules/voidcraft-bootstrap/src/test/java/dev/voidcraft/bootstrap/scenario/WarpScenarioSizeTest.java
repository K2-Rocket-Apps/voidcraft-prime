package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * {@code scenario warp <n>}, {@code transwarp <n>}, {@code riptide <n>} (the owner, 2026-12-28): that many ships in
 * all, the player's own included, from one to seven, go to warp together. No number is one, as it always was.
 */
class WarpScenarioSizeTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-0000000a7a7a");
    /** A lane heading off south by 40 degrees towards the east, so that the lane's frame is not the world's. */
    private static final WorldVector LANE = new WorldVector(Math.sin(Math.toRadians(40)), 0,
            Math.cos(Math.toRadians(40)));

    private static final class Orders implements WarpScenario.Orders {
        final List<String> drive = new ArrayList<>();

        @Override
        public List<String> navigation(String request) {
            return List.of();
        }

        @Override
        public List<String> drive(String request) {
            drive.add(request);
            return List.of();
        }

        @Override
        public Warp.Progress progress(ShipKey ship) {
            return Warp.Progress.idle();
        }

        @Override
        public Optional<WorldPoint> arrival(ShipKey ship) {
            return Optional.empty();
        }

        @Override
        public Optional<WorldVector> lane(String from, String to) {
            return from.equals(WarpScenario.ORIGIN) && to.equals(WarpScenario.DESTINATION) ? Optional.of(LANE)
                    : Optional.empty();
        }
    }

    @BeforeAll
    static void theGamesOwnRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @ParameterizedTest
    @EnumSource(Warp.Kind.class)
    void eachWayTakesOneToSevenShipsAndOneWhenNoneIsTyped(Warp.Kind kind) {
        for (boolean watch : new boolean[] {false, true}) {
            WarpScenario scenario = new WarpScenario(watch, kind, new Orders());
            assertEquals(Optional.of(new ScenarioSize("ships", 1, 7, 1)), scenario.size());
            assertEquals(1, scenario.size().orElseThrow().resolve(scenario.id(), OptionalInt.empty()));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 8, 12, -1})
    void outOfRangeIsRefusedWithASentenceAndNothingIsBuilt(int asked) {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        Orders orders = new Orders();
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry()
                .register(new WarpScenario(false, Warp.Kind.TRANSWARP, orders)), harness.systems, stage);
        harness.step(null);
        ScenarioException refused = assertThrows(ScenarioException.class, () -> manager.start("transwarp",
                new ScenarioStartRequest(FakeShipWorld.OVERWORLD, new WorldPoint(0.5, 63, 0.5), 0f,
                        Optional.of(PLAYER), OptionalInt.of(asked))));
        assertEquals("transwarp takes 1 to 7 ships, not " + asked, refused.getMessage());
        assertTrue(manager.active().isEmpty());
        harness.step(manager);
        assertEquals(0, stage.liveShips());
        assertEquals(0, stage.forcedChunks());
        assertTrue(orders.drive.isEmpty());
    }

    @Test
    void oneShipIsTheScenarioAsItWas() {
        // Her steps, her arena and her one footprint are those of a start with no number, which has not changed.
        List<String> none = labels(OptionalInt.empty());
        assertEquals(none, labels(OptionalInt.of(1)));
        assertFalse(none.stream().anyMatch(label -> label.startsWith("endeavour-b-")), none::toString);
        assertEquals(new ArenaPlan(-16, 16, -24, 36, 26), new WarpScenario(false, Warp.Kind.NORMAL, new Orders())
                .arena(run(OptionalInt.of(1))));
        assertEquals("arena", none.get(0));
        assertEquals("warp", none.get(none.size() - 1));
        assertEquals("aboard", none.get(none.size() - 2));
    }

    @Test
    void severalShipsAreBuiltOneAfterAnotherInTheArrowheadAndAllAreTakenAway() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        Orders orders = new Orders();
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry()
                .register(new WarpScenario(false, Warp.Kind.NORMAL, orders)), harness.systems, stage);
        harness.step(null);
        manager.start("warp", new ScenarioStartRequest(FakeShipWorld.OVERWORLD, new WorldPoint(0.5, 63, 0.5), 0f,
                Optional.of(PLAYER), OptionalInt.of(3)));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 40_000, () -> run.lifecycle() == ScenarioLifecycle.RUNNING
                || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run::failure);
        List<ScenarioShip> ships = run.context().ships();
        assertEquals(List.of("Endeavour", "Endeavour B", "Endeavour C"), ships.stream().map(ScenarioShip::name)
                .toList());
        assertEquals(3, stage.liveShips());
        WorldPoint lead = harness.world.frameOf(ships.get(0).key()).worldAnchor();
        for (int i = 1; i < ships.size(); i++) {
            WorldPoint her = harness.world.frameOf(ships.get(i).key()).worldAnchor();
            double[] want = WarpFormation.offset(i, LANE.x(), LANE.z());
            int index = i;
            // Laid out in the lane's frame, to the block.
            assertEquals(want[0], her.x() - lead.x(), 0.75, () -> "ship " + index + " x");
            assertEquals(want[1], her.y() - lead.y(), 0.75, () -> "ship " + index + " y");
            assertEquals(want[2], her.z() - lead.z(), 0.75, () -> "ship " + index + " z");
        }
        List<CrewSeat> seats = run.context().crew().seats();
        manager.stop();
        assertEquals(0, stage.liveShips(), "every ship is taken away");
        assertEquals(0, stage.forcedChunks(), "force-loads");
        assertFalse(stage.observerMoved(PLAYER), "the player is back where they were");
        assertEquals(0, harness.roster.size(), "enlisted crew");
        for (CrewSeat seat : seats) {
            assertFalse(harness.stationGateway.sessionInContext(seat.session()), "seat " + seat + " still open");
        }
    }

    @Test
    void aFailedBuildsShipsAreAllTakenAwayByStop() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(new ScenarioRegistry()
                .register(new WarpScenario(false, Warp.Kind.RIPTIDE, new Orders())), harness.systems, stage);
        harness.step(null);
        manager.start("riptide", new ScenarioStartRequest(FakeShipWorld.OVERWORLD, new WorldPoint(0.5, 63, 0.5), 0f,
                Optional.of(PLAYER), OptionalInt.of(4)));
        ScenarioRun run = manager.active().orElseThrow();
        // The second ship is built, and then the build breaks before the third.
        harness.runUntil(manager, 40_000, () -> run.context().ships().size() >= 2
                || run.lifecycle() != ScenarioLifecycle.SETUP);
        assertEquals(2, run.context().ships().size());
        run.broke("the test breaks the build");
        harness.step(manager);
        assertEquals(ScenarioLifecycle.FAILED, run.lifecycle());
        // As for one ship: a failed run keeps what it built to be looked at, and scenario stop takes all of it away.
        assertEquals(2, stage.liveShips());
        manager.stop();
        assertTrue(manager.active().isEmpty());
        assertEquals(0, stage.liveShips(), "every ship built is taken away");
        assertEquals(0, stage.forcedChunks(), "force-loads");
    }

    private static List<String> labels(OptionalInt size) {
        ScenarioRun run = run(size);
        return run.definition().script(run).stream().map(ScenarioStep::label).toList();
    }

    private static ScenarioRun run(OptionalInt size) {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        WarpScenario scenario = new WarpScenario(false, Warp.Kind.NORMAL, new Orders());
        ScenarioStartRequest request = scenario.settle(new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, 63, 0.5), 0f, Optional.of(PLAYER), size));
        int resolved = scenario.size().orElseThrow().resolve(scenario.id(), size);
        return new ScenarioRun(scenario, new ScenarioContext(1, "scenario-1-warp", harness.systems, stage, request,
                resolved), 0);
    }
}
