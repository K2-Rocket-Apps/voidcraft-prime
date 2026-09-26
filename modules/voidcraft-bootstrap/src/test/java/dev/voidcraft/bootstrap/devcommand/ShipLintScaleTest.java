package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.devcommand.ShipLintFinding;
import dev.voidcraft.application.devcommand.ShipLintReport;
import dev.voidcraft.application.devcommand.ShipLintSeverity;
import dev.voidcraft.model.atmosphere.AirlockPhase;
import dev.voidcraft.model.atmosphere.AirlockShipView;
import dev.voidcraft.model.atmosphere.AirlockSide;
import dev.voidcraft.model.atmosphere.AirlockStall;
import dev.voidcraft.model.atmosphere.AirlockStatus;
import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphereStatus;
import dev.voidcraft.model.atmosphere.CompartmentConnection;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.atmosphere.PressureInterlock;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.power.PowerNetworkAggregates;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeContribution;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.propulsion.ActuatorDescriptor;
import dev.voidcraft.model.propulsion.ActuatorSample;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Cost and completeness probe at ADR-0003's ship-mega compartment scale. */
class ShipLintScaleTest {

    private static final ShipKey SHIP = new ShipKey(1);
    private static final int ROOMS = 1_200;
    private static final int STATIONS = 120;
    private static final int POWER_NETWORKS = 40;
    private static final int ACTUATORS = 48;
    private static final long TICK_NANOS = 50_000_000L;

    @Test
    void publishedShipMegaChecksHaveBoundedOutputAndMeasuredCost() {
        Fixture fixture = fixture();
        assertEquals(ROOMS, fixture.topology().compartments().size());
        assertEquals(ROOMS, fixture.topology().connections().size());
        assertEquals(STATIONS, fixture.stations().size());
        assertEquals(POWER_NETWORKS, fixture.power().members().size());
        assertEquals(ACTUATORS, fixture.actuators().size());

        // Build and publish the synthetic state before timing, as the command reads published
        // views. This is a helper-path cost probe, not a claim about real VS ship construction.
        for (int i = 0; i < 4; i++) {
            checkPublished(fixture).toJson();
        }
        long[] samples = new long[12];
        ShipLintReport report = null;
        String json = null;
        for (int i = 0; i < samples.length; i++) {
            long start = System.nanoTime();
            report = checkPublished(fixture);
            json = report.toJson();
            samples[i] = System.nanoTime() - start;
        }
        Arrays.sort(samples);
        long p50 = samples[samples.length / 2];
        long p95 = samples[(int) Math.ceil(samples.length * 0.95) - 1];
        System.out.printf(Locale.ROOT,
                "shipyard-lint published ship-mega: rooms=%d doors=%d stations=%d"
                        + " powerNetworks=%d actuators=%d p50=%.3fms p95=%.3fms"
                        + " referenceTick=%.3fms checks=%s%n",
                ROOMS, ROOMS, STATIONS, POWER_NETWORKS, ACTUATORS,
                p50 / 1_000_000.0, p95 / 1_000_000.0, TICK_NANOS / 1_000_000.0,
                "power-network,propulsion-feasibility,atmosphere,walk-access,"
                        + "survivability,class-counts,json");

        assertTrue(report != null && json != null);
        assertTrue(report.findings().size() < 256, "report exceeded bounded finding output");
        assertTrue(json.length() < 64_000, "JSON exceeded a bounded diagnostic record");
        assertTrue(report.findings().stream().anyMatch(f -> f.code().equals("propulsion.budget")
                && f.severity() == ShipLintSeverity.WARN),
                "the 48-actuator redundancy probe must disclose its cap");
        assertFalse(report.complete(), "a capped redundancy probe cannot claim a full lint");
        assertTrue(report.findings().stream().noneMatch(f -> f.code().contains("omitted")),
                report.findings().toString());
        assertTrue(hasPass(report, "power.networks_generated"));
        assertTrue(hasPass(report, "atmosphere.reachable"));
        assertTrue(hasPass(report, "access.stations_reachable"));
        assertTrue(hasPass(report, "class.compartments"));
        assertFalse(report.findings().stream().anyMatch(f -> f.severity() == ShipLintSeverity.FAIL
                && (f.code().startsWith("power.") || f.code().startsWith("atmosphere.")
                || f.code().startsWith("access.") || f.code().startsWith("class."))),
                report.findings().toString());
        // ADR-0003 permits absolute-budget claims only on ref-server. CI and developer hosts
        // record p50/p95 against the 50 ms tick; the output/operation caps are the assertions.
    }

    private static boolean hasPass(ShipLintReport report, String code) {
        return report.findings().stream().anyMatch(f -> f.code().equals(code)
                && f.severity() == ShipLintSeverity.PASS);
    }

    private static ShipLintReport checkPublished(Fixture fixture) {
        List<ShipLintFinding> findings = new ArrayList<>();
        findings.addAll(ShipLintPower.check(fixture.power()));
        findings.addAll(ShipLintPropulsion.check(fixture.actuators(),
                new MassProperties(1_000, new ModelPoint(0.5, 0.5, 0.5)),
                new InertiaTensor(1_000, 0, 0, 0, 1_000, 0, 0, 0, 1_000)));
        findings.addAll(ShipLintAtmosphere.check(fixture.topology(),
                fixture.gas(), Optional.of(fixture.airlocks())));
        findings.addAll(ShipLintAccessibility.check(fixture.topology(),
                Optional.of(fixture.airlocks()), fixture.stations()));
        findings.addAll(ShipLintSurvivability.check(fixture.topology(),
                List.of(), Set.of(), Optional.empty()));
        findings.addAll(ShipLintConformance.check("ship-mega", OptionalInt.of(1_000_000),
                6_000, ROOMS, Map.of(
                        "power-network", 40, "shield-quadrant", 6, "thruster-group", 48,
                        "weapon-mount", 96, "life-support-unit", 96, "sensor-array", 12,
                        "reactor", 4, "coolant-loop", 32, "bulkhead-controller", 66)));
        return new ShipLintReport(SHIP, Optional.of("ship-mega"), 0L, findings);
    }

    private static Fixture fixture() {
        Map<CompartmentId, CompartmentAggregates> rooms = new HashMap<>();
        Map<ConnectionId, CompartmentConnection> doors = new HashMap<>();
        Map<CompartmentId, CompartmentAtmosphereStatus> gas = new HashMap<>();
        Map<BlockCell, CompartmentId> roomAt = new HashMap<>();
        List<StationDescriptor> stations = new ArrayList<>();
        for (int i = 1; i <= ROOMS; i++) {
            CompartmentId room = new CompartmentId(i);
            BlockCell anchor = new BlockCell(i * 4, 0, 0);
            rooms.put(room, new CompartmentAggregates(16, 24, false, anchor));
            gas.put(room, new CompartmentAtmosphereStatus(room, 16, 100_000, .21,
                    false, 1, 100, 100));
            roomAt.put(anchor, room);
            if (i < ROOMS) {
                ConnectionId door = new ConnectionId(i);
                doors.put(door, new CompartmentConnection(door, ConnectionKind.DOOR,
                        false, 1, List.of(new BlockCell(i * 4 + 2, 0, 0)), false,
                        List.of(room, new CompartmentId(i + 1)), false));
            }
            if (i % 10 == 0) {
                stations.add(new StationDescriptor(new StationId(i / 10), SHIP,
                        StationRoles.HELM, anchor, ControlSharing.EXCLUSIVE));
            }
        }
        ConnectionId exteriorDoor = new ConnectionId(ROOMS);
        doors.put(exteriorDoor, new CompartmentConnection(exteriorDoor,
                ConnectionKind.DOOR, false, 1, List.of(new BlockCell(2, 0, 0)),
                false, List.of(new CompartmentId(1)), true));
        CompartmentPublishedView topology = new CompartmentPublishedView(
                SHIP, 1, true, false, rooms, doors,
                cell -> Optional.ofNullable(roomAt.get(cell)));
        AirlockStatus airlock = new AirlockStatus(new ComponentKey(1), new BlockCell(4, 0, 0),
                AirlockPhase.IDLE, AirlockSide.INTERIOR, AirlockStall.NONE,
                Optional.of(new CompartmentId(1)), Optional.of(new CompartmentId(2)),
                Optional.of(new ConnectionId(1)), Optional.of(exteriorDoor),
                100_000, 100_000, 0, 0, 0, 0, PressureInterlock.notEvaluated());
        return new Fixture(topology, Map.copyOf(gas),
                new AirlockShipView(SHIP, 1, List.of(airlock), 0, false),
                List.copyOf(stations), power(), actuators());
    }

    private static PowerPublishedView power() {
        Map<PowerNodeId, PowerNetworkId> networkOf = new HashMap<>();
        Map<PowerNetworkId, List<PowerNodeId>> members = new HashMap<>();
        Map<PowerNetworkId, PowerNetworkAggregates> aggregates = new HashMap<>();
        Map<PowerNodeId, PowerNodeContribution> contributions = new HashMap<>();
        for (int i = 1; i <= POWER_NETWORKS; i++) {
            PowerNetworkId network = new PowerNetworkId(i);
            PowerNodeId generator = new PowerNodeId(i * 3L - 2);
            PowerNodeId storage = new PowerNodeId(i * 3L - 1);
            PowerNodeId consumer = new PowerNodeId(i * 3L);
            for (PowerNodeId node : List.of(generator, storage, consumer)) {
                networkOf.put(node, network);
            }
            members.put(network, List.of(generator, storage, consumer));
            aggregates.put(network,
                    new PowerNetworkAggregates(network, 100, 20, 40, 0, 0, 3));
            contributions.put(generator, new PowerNodeContribution(
                    PowerNodeRole.GENERATOR, 100, new BlockCell(i * 4, 0, 1)));
            contributions.put(storage, new PowerNodeContribution(
                    PowerNodeRole.STORAGE, 20, new BlockCell(i * 4 + 1, 0, 1)));
            contributions.put(consumer, new PowerNodeContribution(
                    PowerNodeRole.CONSUMER, 40, new BlockCell(i * 4 + 2, 0, 1)));
        }
        return new PowerPublishedView(SHIP, 1, true, false,
                networkOf, members, aggregates, Map.of(), contributions);
    }

    private static List<ActuatorSample> actuators() {
        List<ModelVector> directions = List.of(
                new ModelVector(1, 0, 0), new ModelVector(-1, 0, 0),
                new ModelVector(0, 1, 0), new ModelVector(0, -1, 0),
                new ModelVector(0, 0, 1), new ModelVector(0, 0, -1));
        List<ActuatorSample> samples = new ArrayList<>();
        for (int i = 0; i < ACTUATORS; i++) {
            ModelPoint point = new ModelPoint((i % 4) * 2 + 0.5,
                    ((i / 4) % 3) * 2 + 0.5, ((i / 12) % 4) * 2 + 0.5);
            samples.add(new ActuatorSample(ActuatorDescriptor.of(
                    new ComponentKey(i + 1), ActuatorClass.MANEUVERING_THRUSTER,
                    point, directions.get(i % directions.size()), 100, Optional.empty()),
                    ComponentOperatingState.OPERATIONAL, 1,
                    ActuatorControlState.ENABLED, 1));
        }
        return List.copyOf(samples);
    }

    private record Fixture(
            CompartmentPublishedView topology,
            Map<CompartmentId, CompartmentAtmosphereStatus> gas,
            AirlockShipView airlocks,
            List<StationDescriptor> stations,
            PowerPublishedView power,
            List<ActuatorSample> actuators) {
    }
}
