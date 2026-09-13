package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #35's scale evidence: contacts by observers by components, measured rather than asserted.
 *
 * <p>These are structural measurements — work counts and elapsed nanoseconds on whatever machine
 * ran the build — not a performance claim. What they are evidence for is the bound: the sweep's
 * per-tick work is the budget's, not the world's, and adding ships, seats, or components to the
 * world does not move it. Timings are printed for the record and are deliberately not asserted on,
 * because a threshold that depends on the runner is a flake waiting to happen.
 */
class SensorScaleTest {

    private static final int FLEET_SHIPS = 16;
    private static final int SEATS_PER_SHIP = 4;
    private static final int COMPONENTS_PER_SHIP = 48;

    private record Fleet(SweepFixtures.World world, int ships, int observers, int components) {
    }

    private static Fleet fleet(int ships, int seatsPerShip, int componentsPerShip) {
        SweepFixtures.World fixture = new SweepFixtures.World();
        int observers = 0;
        int components = 0;
        long observerId = 1L;
        for (int index = 0; index < ships; index++) {
            ShipKey ship = new ShipKey(1000L + index);
            SweepFixtures.surveyArray(fixture.registry, ship, SensorMode.ACTIVE);
            SweepFixtures.searchArray(fixture.registry, ship, SensorMode.ACTIVE);
            components += 2;
            for (int cell = 0; cell < componentsPerShip; cell++) {
                fixture.registry.register(
                        ship,
                        dev.voidcraft.domain.weapon.WeaponTypes.BEAM_MOUNT,
                        new ComponentPlacement(
                                new BlockCell(cell % 8, cell / 8, -3), new ModelVector(0, 0, -1)),
                        new ComponentHealth(90, 100),
                        ComponentOperatingState.OPERATIONAL,
                        Optional.of(new dev.voidcraft.model.weapon.WeaponExtension(
                                dev.voidcraft.domain.weapon.WeaponTypes.BEAM_MOUNT,
                                dev.voidcraft.model.weapon.WeaponKind.BEAM,
                                400,
                                new dev.voidcraft.model.weapon.WeaponState(0, 0, 0,
                                        dev.voidcraft.model.power.ThermalAlarmLevel.NOMINAL))),
                        ComponentCause.EXPLICIT_MUTATION,
                        new TickStamp(1L)).orElseThrow();
                components++;
            }
            fixture.world.at(ship, new WorldPoint(index * 120.0, 64, 0));
            fixture.world.present(new SensorCandidate(ship,
                    new WorldPoint(index * 120.0, 64, 0),
                    dev.voidcraft.model.space.WorldVector.ZERO, 48.0, EmissionProfile.SILENT));
            for (int seat = 0; seat < seatsPerShip; seat++) {
                fixture.ledger.register(SweepFixtures.observer(observerId++, ship,
                        List.of(StationRoles.SCIENCE, StationRoles.TACTICAL,
                                StationRoles.HELM, StationRoles.ENGINEERING).get(seat % 4)));
                observers++;
            }
        }
        return new Fleet(fixture, ships, observers, components);
    }

    @Test
    @DisplayName("per-tick work is the budget's, not the world's")
    void workIsBoundedByTheBudgetRatherThanByTheFleet() {
        Fleet small = fleet(4, 2, 8);
        Fleet large = fleet(FLEET_SHIPS, SEATS_PER_SHIP, COMPONENTS_PER_SHIP);
        SensorSweepResult smallTick = small.world().sweep.tick(new TickStamp(10L));
        SensorSweepResult largeTick = large.world().sweep.tick(new TickStamp(10L));
        assertTrue(largeTick.shipsSwept() <= SensorSweepBudget.DEFAULT.shipsPerTick());
        assertTrue(largeTick.candidatesConsidered()
                <= SensorSweepBudget.DEFAULT.shipsPerTick()
                        * SensorSweepBudget.DEFAULT.candidatesPerShip());
        assertEquals(smallTick.shipsSwept(), largeTick.shipsSwept(),
                "four times the fleet must not be four times the per-tick sweep");
    }

    @Test
    @DisplayName("every hull in a fleet is served, more slowly rather than not at all")
    void degradationIsMeasuredRatherThanACliff() {
        Fleet fleet = fleet(FLEET_SHIPS, 1, 4);
        int swept = 0;
        int passes = FLEET_SHIPS / SensorSweepBudget.DEFAULT.shipsPerTick();
        for (int tick = 0; tick < passes; tick++) {
            swept += fleet.world().sweep.tick(new TickStamp(10L + tick)).shipsSwept();
        }
        assertEquals(FLEET_SHIPS, swept,
                "a full round-robin should cover the whole fleet exactly once");
    }

    @Test
    @DisplayName("a fleet-scale sweep and its knowledge, measured")
    void fleetMeasurement() {
        Fleet fleet = fleet(FLEET_SHIPS, SEATS_PER_SHIP, COMPONENTS_PER_SHIP);
        List<Long> samples = new ArrayList<>();
        for (int warmup = 0; warmup < 200; warmup++) {
            fleet.world().sweep.tick(new TickStamp(10L + warmup));
        }
        long baseTick = 500L;
        for (int measured = 0; measured < 600; measured++) {
            long started = System.nanoTime();
            fleet.world().sweep.tick(new TickStamp(baseTick + measured));
            samples.add(System.nanoTime() - started);
        }
        samples.sort(Long::compare);
        int contacts = 0;
        for (ObserverKnowledge knowledge : fleet.world().ledger.all()) {
            contacts += knowledge.size();
        }
        System.out.printf(Locale.ROOT,
                "issue-35-sweep host=%s arch=%s cpus=%d jvm=%s ships=%d observers=%d components=%d "
                        + "contacts=%d analyses=%d sweepP50ns=%d sweepP95ns=%d sweepMaxNs=%d%n",
                System.getProperty("os.name"),
                System.getProperty("os.arch"),
                Runtime.getRuntime().availableProcessors(),
                System.getProperty("java.version"),
                fleet.ships(),
                fleet.observers(),
                fleet.components(),
                contacts,
                fleet.world().discovered.size(),
                samples.get(samples.size() / 2),
                samples.get((int) (samples.size() * 0.95)),
                samples.get(samples.size() - 1));
        assertTrue(contacts > 0, "a fleet in sensor range of itself should hold contacts");
    }

    @Test
    @DisplayName("a ship's arrays are found by capability, so hull size does not cost a sweep")
    void suiteResolutionIsProportionalToArraysRatherThanComponents() {
        Fleet sparse = fleet(1, 1, 1);
        Fleet dense = fleet(1, 1, 512);
        SensorArrayRuntime runtime = new SensorArrayRuntime();
        ShipKey ship = new ShipKey(1000L);
        assertEquals(
                sparse.world().suites.contributionsOf(ship, runtime).size(),
                dense.world().suites.contributionsOf(ship, new SensorArrayRuntime()).size(),
                "five hundred extra mounts must not change how many arrays a ship has");
    }

    @Test
    @DisplayName("a deep analysis reads a bounded window of a hull however large the hull is")
    void analysisIsBoundedByTheScanWindow() {
        Fleet dense = fleet(1, 1, 512);
        ComponentTruthContributor contributor = new ComponentTruthContributor(
                dense.world().registry, SubsystemCatalog.builtIn());
        int resolved = contributor.subsystemsOf(new ShipKey(1000L)).size();
        assertTrue(resolved <= dev.voidcraft.model.sensor.DisclosureMatrix.INSTANCE
                        .row(dev.voidcraft.model.sensor.KnowledgeField.SUBSYSTEM_INVENTORY)
                        .maximumEntries(),
                "an analysis of a 514-component hull resolved " + resolved + " subsystems");
    }

    @Test
    @DisplayName("the live array runtime is bounded by the arrays that exist")
    void theArrayRuntimeIsBounded() {
        Fleet fleet = fleet(FLEET_SHIPS, 1, 4);
        fleet.world().run(10L, 40);
        assertTrue(fleet.world().sweep.runtime().size() <= FLEET_SHIPS * 2,
                "one entry per installed array and no more");
    }
}
