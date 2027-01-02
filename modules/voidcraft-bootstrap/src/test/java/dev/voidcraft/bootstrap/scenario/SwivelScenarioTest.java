package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.bootstrap.devcommand.DevCommandException;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** ADR-0197: both Endeavours built from their blocks, and the same stick moved in each. */
class SwivelScenarioTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000197");

    @BeforeAll
    static void registries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    /** One started scenario, every chair the player was put in, and each ship the swivel law was given or lost. */
    private static final class Pair {
        final ScenarioHarness harness = new ScenarioHarness();
        final List<BlockCell> chairs = new ArrayList<>();
        final List<String> handed = new ArrayList<>();
        final FakeScenarioStage stage;
        final ScenarioManager manager;
        final ScenarioRun run;

        Pair() {
            harness.physicsStepsPerTick = 3;
            harness.blockMass = ScenarioHarness.VS_MASSES;
            harness.blockInertia = true;
            harness.world.integrateRotation(true);
            harness.world.linearDamping(0.0);
            stage = new FakeScenarioStage(harness.world);
            stage.enter(PLAYER, FakeShipWorld.OVERWORLD);
            stage.walk(PLAYER, new WorldPoint(0.5, 64, 0.5));
            manager = new ScenarioManager(new ScenarioRegistry().register(new SwivelScenario((ship, on) -> {
                handed.add(ship + " " + on);
                harness.helm.flyOnSwivels(ship, on);
            }, (player, chair) -> chairs.add(chair))), harness.systems, stage);
            harness.step(null);
            manager.start(SwivelScenario.ID, new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                    new WorldPoint(0.5, 64, 0.5), 0f, Optional.of(PLAYER)));
            run = manager.active().orElseThrow();
            harness.runUntil(manager, 8_000,
                    () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
            assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), run.failure() + "\n" + stage.announcements());
        }

        ScenarioShip ship(String name) {
            return run.context().ship(name);
        }
    }

    /** What one ship did with the same stick. */
    private record Flown(double afterFive, double stopSeconds, double slideAfterTurn, double degreesPerSecond) {
    }

    @Test
    void thePrototypeStopsAndTurnsWhereTheOrdinaryOneDrifts() {
        Pair pair = new Pair();
        ScenarioShip prototype = pair.ship(EndeavourSwivelHull.SHIP_NAME);
        ScenarioShip ordinary = pair.ship(SwivelScenario.ORDINARY_NAME);
        assertEquals(EndeavourSwivelHull.MOUNTS.size(), count(pair, prototype));
        assertEquals(0, count(pair, ordinary));
        assertEquals(List.of(prototype.key() + " true"), pair.handed);

        Flown swivel = fly(pair, prototype);
        Flown plain = fly(pair, ordinary);
        System.out.println("adr-0197 swivel " + swivel);
        System.out.println("adr-0197 ordinary " + plain);
        assertTrue(swivel.afterFive() > 2 * plain.afterFive(), "pulls away: " + swivel + plain);
        assertTrue(swivel.stopSeconds() < 15, "stops: " + swivel);
        assertTrue(plain.stopSeconds() > 4 * swivel.stopSeconds(), "the ordinary one is as she always was: " + plain);
        assertTrue(swivel.slideAfterTurn() < 0.4 * plain.slideAfterTurn(), "goes where she points: " + swivel + plain);
    }

    /** Shot away one after another, her engines leave her slower, and with none she is on the Helm's own law. */
    @Test
    void sheFliesWorseForEveryEngineSheLoses() {
        Pair pair = new Pair();
        ScenarioShip ship = pair.ship(EndeavourSwivelHull.SHIP_NAME);
        Hand hand = new Hand(pair, ship);
        double whole = gainedAhead(hand);
        var swivels = pair.harness.systems.registry().recordsOf(ship.key()).stream()
                .filter(record -> ThrusterTypes.SWIVEL_ENGINE.equals(record.typeId())).toList();
        destroy(pair, ship, swivels.subList(0, swivels.size() / 2));
        double half = gainedAhead(hand);
        destroy(pair, ship, swivels.subList(swivels.size() / 2, swivels.size()));
        double none = gainedAhead(hand);
        System.out.println("adr-0197 losses " + whole + " " + half + " " + none);
        assertTrue(half < 0.75 * whole, "half her engines: " + half + " against " + whole);
        assertTrue(none < half, "none: " + none + " against " + half);
        assertFalse(pair.harness.propulsion.swivelsWork(ship.key()));
    }

    /** From All Stop, how much faster along her bow three seconds of full ahead make her. */
    private static double gainedAhead(Hand hand) {
        hand.send(new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.empty(), Optional.empty(), 0.0,
                AssistFlags.HOLD, false));
        hand.pair.harness.runUntil(hand.pair.manager, 300, () -> false);
        double before = dot(hand.velocity(), hand.bow());
        hand.hold(new ModelVector(0, 0, 1), ModelVector.ZERO, 60);
        return dot(hand.velocity(), hand.bow()) - before;
    }

    private static void destroy(Pair pair, ScenarioShip ship, List<ComponentRecord> engines) {
        for (ComponentRecord engine : engines) {
            ComponentRecord now = pair.harness.registry.recordsOf(ship.key()).stream()
                    .filter(record -> record.key().equals(engine.key())).findFirst().orElseThrow();
            pair.harness.registry.update(now.key(), ship.key(), now.revision(), now.health().withCurrent(0),
                    ComponentOperatingState.DESTROYED, now.extension(), ComponentCause.DAMAGE, pair.harness.tick())
                    .orElseThrow();
        }
    }

    @Test
    void thePlayerIsSeatedSwapsAndIsPutBack() {
        Pair pair = new Pair();
        BlockCell first = pair.ship(EndeavourSwivelHull.SHIP_NAME).local(EndeavourSwivelHull.CONN);
        BlockCell second = pair.ship(SwivelScenario.ORDINARY_NAME).local(EndeavourSwivelHull.CONN);
        assertEquals(List.of(first), pair.chairs);
        ScenarioControl control = new ScenarioControl(pair.manager);
        control.board(SwivelScenario.ID, PLAYER, ScenarioControl.SWAP);
        assertThrows(DevCommandException.class,
                () -> control.board(SwivelScenario.ID, PLAYER, ScenarioControl.SWAP), "already on the way");
        pair.harness.runUntil(pair.manager, 60, () -> false);
        assertEquals(List.of(first, second), pair.chairs);
        control.board(SwivelScenario.ID, PLAYER, ScenarioControl.SWAP);
        pair.harness.runUntil(pair.manager, 60, () -> false);
        assertEquals(List.of(first, second, first), pair.chairs);

        ShipKey key = pair.ship(EndeavourSwivelHull.SHIP_NAME).key();
        pair.manager.stop();
        assertEquals(List.of(key + " true", key + " false"), pair.handed, "no ship is left on the swivel law");
        assertEquals(new WorldPoint(0.5, 64, 0.5), pair.stage.returnedTo(PLAYER).orElseThrow());
        assertEquals(2, pair.stage.deleted);
    }

    @Test
    void itTakesTheFightToSpaceAndLeavesTheArenaOpen() {
        SwivelScenario definition = new SwivelScenario((ship, on) -> { }, (player, chair) -> true);
        assertEquals("space", definition.settle(new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0, 64, 0), 0f, Optional.empty())).dimension().path());
        assertFalse(definition.guardsArena());
    }

    private static long count(Pair pair, ScenarioShip ship) {
        return pair.harness.systems.registry().recordsOf(ship.key()).stream()
                .filter(record -> ThrusterTypes.SWIVEL_ENGINE.equals(record.typeId())).count();
    }

    /** Five seconds ahead, All Stop, then ahead again through a quarter turn. */
    private static Flown fly(Pair pair, ScenarioShip ship) {
        Hand hand = new Hand(pair, ship);
        hand.hold(new ModelVector(0, 0, 1), ModelVector.ZERO, 100);
        double afterFive = hand.speed();
        hand.send(new HelmIntent(ModelVector.ZERO, ModelVector.ZERO, Optional.empty(), Optional.empty(), 0.0,
                AssistFlags.HOLD, false));
        int ticks = 0;
        while (hand.speed() > 1.0 && ticks < 4_000) {
            pair.harness.runUntil(pair.manager, 20, () -> false);
            ticks += 20;
        }
        hand.hold(new ModelVector(0, 0, 1), ModelVector.ZERO, 100);
        WorldVector bow = hand.bow();
        int turning = 0;
        while (dot(hand.bow(), bow) > 0.1 && turning < 1_200) {
            hand.hold(new ModelVector(0, 0, 1), new ModelVector(0, 1, 0), 1);
            turning++;
        }
        hand.hold(new ModelVector(0, 0, 1), ModelVector.ZERO, 120);
        WorldVector going = hand.velocity();
        double along = dot(going, hand.bow());
        double slide = Math.sqrt(Math.max(0, dot(going, going) - along * along)) / Math.max(0.1, hand.speed());
        return new Flown(afterFive, ticks / 20.0, slide, 84.0 / (turning / 20.0));
    }

    private static double dot(WorldVector a, WorldVector b) {
        return a.x() * b.x() + a.y() * b.y() + a.z() * b.z();
    }

    /** A hand on one ship's stick, through the station pipeline the chair uses. */
    private static final class Hand {
        private final Pair pair;
        private final ScenarioShip ship;
        private final CrewSeat seat;

        Hand(Pair pair, ScenarioShip ship) {
            this.pair = pair;
            this.ship = ship;
            seat = pair.run.context().crew().seat("test pilot of " + ship.name(), ship, StationRoles.CONN, true);
        }

        void hold(ModelVector translation, ModelVector rotation, int ticks) {
            send(new HelmIntent(translation, rotation, Optional.empty(), Optional.empty(), 1.0, AssistFlags.HOVER,
                    false));
            pair.harness.runUntil(pair.manager, ticks, () -> false);
        }

        void send(HelmIntent intent) {
            var ack = pair.harness.stationGateway.submit(new CommandEnvelope(seat.session(), seat.takeSequence(),
                    StationCommandKinds.HELM_SET_INTENT, pair.harness.world.handleOf(ship.key()),
                    seat.station().id(), CommandTarget.NONE, new CommandPayload.HelmIntentPayload(intent)),
                    pair.harness.tick());
            assertEquals(CommandStatus.ACCEPTED, ack.status(), ack.toString());
        }

        WorldVector velocity() {
            return pair.harness.world.state().kinematicsOf(pair.harness.world.handleOf(ship.key())).orElseThrow()
                    .linearVelocityMetresPerSecond();
        }

        double speed() {
            return velocity().length();
        }

        WorldVector bow() {
            return pair.harness.world.frameOf(ship.key()).toWorld(new ModelVector(0, 0, 1));
        }
    }
}
