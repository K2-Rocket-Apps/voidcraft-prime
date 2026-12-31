package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.damage.UnclaimedShips;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.OverloadMath;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Each Resolution's power plan, in the production power system and allocator: her guns at full charge plus the
 * sensors #1064 will fit (their planned watts drawn at the reserved cells), each grid alone with the tie open, and
 * the lift lost when the lower plant dies with the tie open.
 */
class ResolutionPowerTest {
    private static final ShipKey SHIP = new ShipKey(4403);
    /** One core of each plant: the lower deck's and the upper deck's. */
    private static final BlockCell LOWER_CORE = new BlockCell(-1, 2, -9);

    @ParameterizedTest
    @EnumSource(ResolutionRefit.class)
    void gunsAtFullChargeAndThePlannedSensorsAreCarried(ResolutionRefit refit) {
        BlueprintPowerGrid grid = new BlueprintPowerGrid(SHIP, refit.blueprint());
        List<PowerNodeId> planned = plannedLoads(grid, refit);
        var published = grid.settle();
        PowerAllocationView view = grid.solveAtFullDemand();
        report(refit + " closed", view);
        assertEquals(0, view.isolatedDemand(), refit + ": nothing stands off the grid");
        assertFullyServed(refit + " with the tie closed", grid, view, planned);
        assertCarried(refit + " with the tie closed", published, view);
    }

    @ParameterizedTest
    @EnumSource(ResolutionRefit.class)
    void withTheTieOpenEachGridFeedsItsOwnLoads(ResolutionRefit refit) {
        BlueprintPowerGrid grid = new BlueprintPowerGrid(SHIP, refit.blueprint());
        List<PowerNodeId> planned = plannedLoads(grid, refit);
        ComponentRecord tie = grid.records.get(ResolutionHull.BREAKER);
        assertEquals(PowerTypes.BREAKER, tie.typeId());
        grid.power.setBreaker(grid.handle, tie.key(), false, grid.stamp()).orElseThrow();
        var published = grid.settle();
        assertEquals(2L, published.aggregates().values().stream().filter(a -> a.generationCapacity() > 0).count(),
                refit + ": two grids, each with its own plant");
        PowerAllocationView view = grid.solveAtFullDemand();
        report(refit + " open", view);
        assertEquals(0, view.isolatedDemand(), refit + ": every load is on one of the two grids");
        assertFullyServed(refit + " with the tie open", grid, view, planned);
        assertCarried(refit + " with the tie open", published, view);
    }

    /**
     * With the tie open and the lower plant dead, the lift engines on the lower grid starve, and the bridge is told
     * which: the existing {@code PROPULSION_OFFLINE} alert, naming each lift engine as its subject.
     */
    @ParameterizedTest
    @EnumSource(ResolutionRefit.class)
    void theLiftLostIsAlertedWhenTheLowerPlantDiesBehindAnOpenTie(ResolutionRefit refit) {
        var harness = new ScenarioHarness(UnclaimedShips.OPEN);
        var manager = new ScenarioManager(new ScenarioRegistry().register(new SandboxScenario()), harness.systems,
                new FakeScenarioStage(harness.world));
        harness.step(null);
        manager.start("sandbox", new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f,
                Optional.of(UUID.fromString("00000000-0000-0000-0000-00000000c143"))).withShip(refit.option.id()));
        var run = manager.active().orElseThrow();
        harness.runUntil(manager, 6_000,
                () -> run.lifecycle() == ScenarioLifecycle.RUNNING || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.RUNNING, run.lifecycle(), String.valueOf(run.failure()));
        var ship = run.context().ship(refit.option.name());
        harness.runUntil(manager, 200, () -> false);
        var handle = ship.handle(harness.systems.directory()).orElseThrow();
        var registry = harness.systems.registry();
        var records = registry.recordsOf(ship.key());
        BlockCell tieCell = ship.local(ResolutionHull.BREAKER);
        ComponentRecord tie = records.stream().filter(r -> r.placement().cell().equals(tieCell)).findFirst()
                .orElseThrow();
        harness.systems.power().setBreaker(handle, tie.key(), false, harness.tick()).orElseThrow();
        harness.runUntil(manager, 20, () -> false);
        var lowerGrid = harness.systems.allocation().networkAt(ship.key(), ship.local(LOWER_CORE)).orElseThrow();
        Set<ComponentKey> lowerLifts = new HashSet<>();
        for (ComponentRecord r : records) {
            if (r.typeId().equals(ThrusterTypes.LIFT_ENGINE) && harness.systems.allocation()
                    .networkAt(ship.key(), r.placement().cell()).filter(lowerGrid::equals).isPresent()) {
                lowerLifts.add(r.key());
            }
        }
        assertFalse(lowerLifts.isEmpty(), refit + ": the lower grid carries lift engines");
        for (ComponentRecord r : records) {
            if (r.typeId().equals(PowerTypes.GENERATOR) && harness.systems.allocation()
                    .networkAt(ship.key(), r.placement().cell()).filter(lowerGrid::equals).isPresent()) {
                ComponentRecord live = registry.get(r.key(), ship.key()).orElseThrow();
                registry.update(live.key(), live.ship(), live.revision(), new ComponentHealth(0,
                        live.health().maximum()), ComponentOperatingState.INOPERATIVE, live.extension(),
                        ComponentCause.DAMAGE, harness.tick()).orElseThrow();
            }
        }
        Set<ComponentKey> alerted = new HashSet<>();
        // The bridge's book is handed the condition at P10, a tick after the propulsion it reads is published.
        boolean shown = false;
        for (int i = 0; i < 200 && !(shown && alerted.containsAll(lowerLifts)); i++) {
            harness.step(manager);
            shown = harness.systems.alerts().view(ship.key(), harness.tick()).alerts().stream()
                    .anyMatch(a -> a.kind() == ShipAlertKind.PROPULSION_OFFLINE);
            alerted.clear();
            harness.alertConditions.condition(ship.key()).causes().stream()
                    .filter(c -> c.kind() == ShipAlertKind.PROPULSION_OFFLINE)
                    .flatMap(c -> c.subject().stream())
                    .forEach(subject -> alerted.add(new ComponentKey(subject.id())));
        }
        System.out.printf("RESOLUTIONLIFT %s lower lifts=%d alerted=%d%n", refit, lowerLifts.size(), alerted.size());
        assertTrue(alerted.containsAll(lowerLifts), refit + ": every lower lift engine is named as offline");
        // The bridge shows one line per kind; the condition above names every lift.
        assertTrue(shown, refit + ": the bridge shows propulsion offline");
    }

    /**
     * A consumer drawing each unregistered sensor's planned watts, in its reserved cell. A registered one is its own
     * block, so its own component draws its own rating (an attached load {@link #assertFullyServed} checks), and
     * every reserved sensor must be one or the other.
     */
    private static List<PowerNodeId> plannedLoads(BlueprintPowerGrid grid, ResolutionRefit refit) {
        var catalog = OriginalHulls.catalog();
        List<PowerNodeId> planned = new ArrayList<>();
        int counted = 0;
        for (var reserved : ResolutionHull.reservedCells()) {
            int watts = reserved.plannedWatts(refit.grade);
            if (watts == 0) {
                continue;
            }
            counted++;
            if (catalog.find(reserved.planned()).isPresent()) {
                assertTrue(grid.records.containsKey(reserved.cell()),
                        refit + ": the registered sensor at " + reserved.cell() + " is a component of her grid");
                continue;
            }
            var consumer = grid.registry.register(SHIP, PowerTypes.CONSUMER,
                    new ComponentPlacement(reserved.cell(), new ModelVector(0, 1, 0)), new ComponentHealth(100, 100),
                    ComponentOperatingState.OPERATIONAL,
                    Optional.of(new PowerLinkExtension(PowerTypes.CONSUMER, watts, watts, true)),
                    ComponentCause.FIXTURE, grid.stamp()).orElseThrow();
            planned.add(PowerNodeId.ofComponent(consumer.key()));
        }
        assertTrue(counted > 0, refit + ": the planned sensors are counted");
        return planned;
    }

    private static void assertFullyServed(String what, BlueprintPowerGrid grid, PowerAllocationView view,
            List<PowerNodeId> planned) {
        List<String> shortfalls = new ArrayList<>();
        view.attached().forEach((key, share) -> {
            if (share.served() < share.demand()) {
                var record = grid.registry.get(key, SHIP).orElseThrow();
                shortfalls.add(record.typeId().path() + " " + record.grade() + " at " + record.placement().cell() + " "
                        + share.served() + "/" + share.demand());
            }
        });
        for (PowerNodeId node : planned) {
            var share = view.consumers().get(node);
            assertTrue(share != null && share.demand() > 0, what + ": planned load " + node + " is on the grid");
            if (share.served() < share.demand()) {
                shortfalls.add("planned sensor " + node + " " + share.served() + "/" + share.demand());
            }
        }
        assertTrue(shortfalls.isEmpty(), what + ": short " + shortfalls);
    }

    /**
     * Served is not carried: a network whose consumption and storage charge exceed its conduit and breaker rating
     * stresses its breaker until it trips (ADR-0017), so each grid's trunk must carry what it serves.
     */
    private static void assertCarried(String what, PowerPublishedView published, PowerAllocationView view) {
        List<String> over = new ArrayList<>();
        for (var flow : view.flows().values()) {
            var aggregate = published.aggregates().get(flow.network());
            int rating = OverloadMath.networkRating(aggregate, ReactorTuning.defaults());
            int load = flow.consumption() + flow.storageCharge();
            if (OverloadMath.overloadEvaluated(aggregate.conduitCount(), aggregate.breakerCount()) && load > rating) {
                over.add(flow.network() + " " + load + "/" + rating + " W");
            }
        }
        assertTrue(over.isEmpty(), what + ": over its trunk's rating " + over);
    }

    private static void report(String what, PowerAllocationView view) {
        long demand = view.attached().values().stream().mapToLong(s -> s.demand()).sum()
                + view.consumers().values().stream().mapToLong(s -> s.demand()).sum();
        String grids = view.flows().values().stream().map(f -> f.generation() + "+" + f.storageDischarge() + " W")
                .collect(Collectors.joining(", "));
        System.out.printf("RESOLUTIONPOWER %s demand=%d W supply %s%n", what, demand, grids);
    }
}
