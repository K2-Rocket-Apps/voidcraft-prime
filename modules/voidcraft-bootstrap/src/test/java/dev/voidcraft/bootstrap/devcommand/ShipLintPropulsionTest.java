package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.devcommand.ShipLintFinding;
import dev.voidcraft.application.devcommand.ShipLintSeverity;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.propulsion.ActuatorDescriptor;
import dev.voidcraft.model.propulsion.ActuatorSample;
import dev.voidcraft.model.power.PowerNetworkAggregates;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeContribution;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

class ShipLintPropulsionTest {

    @Test
    void oneForwardThrusterFailsAftAndRedundancyAtItsCell() {
        BlockCell nozzle = new BlockCell(2, 0, 0);
        ActuatorSample forward = new ActuatorSample(
                ActuatorDescriptor.of(new ComponentKey(1), ActuatorClass.MANEUVERING_THRUSTER,
                        new ModelPoint(2.5, 0.5, 0.5), new ModelVector(0, 0, 1), 100,
                        Optional.empty()),
                ComponentOperatingState.OPERATIONAL, 1,
                ActuatorControlState.ENABLED, 1);
        MassProperties mass = new MassProperties(100, new ModelPoint(0.5, 0.5, 0.5));
        InertiaTensor inertia = new InertiaTensor(100, 0, 0, 0, 100, 0, 0, 0, 100);

        List<ShipLintFinding> findings = ShipLintPropulsion.check(List.of(forward), mass, inertia);

        ShipLintFinding aft = findings.stream()
                .filter(f -> f.code().equals("propulsion.axis_unavailable")
                        && f.message().contains("aft"))
                .findFirst().orElseThrow();
        assertEquals(ShipLintSeverity.FAIL, aft.severity());
        assertEquals(nozzle, aft.cell().orElseThrow());
        assertTrue(findings.stream().anyMatch(f -> f.code().equals("propulsion.single_actuator")
                && f.cell().equals(Optional.of(nozzle))), findings.toString());
    }

    @Test
    void developerRigWarnsOnlyForItsKnownMissingPitchManeuver() {
        ActuatorSample forward = sample(1, 2.5);
        MassProperties mass = new MassProperties(100, new ModelPoint(0.5, 0.5, 0.5));
        InertiaTensor inertia = new InertiaTensor(100, 0, 0, 0, 100, 0, 0, 0, 100);

        List<ShipLintFinding> findings = ShipLintPropulsion.check(
                List.of(forward), mass, inertia, true);

        assertTrue(findings.stream().anyMatch(f ->
                f.code().equals("propulsion.fixture_axis_unavailable")
                        && f.severity() == ShipLintSeverity.WARN
                        && f.message().contains("pitch")));
        assertTrue(findings.stream().anyMatch(f ->
                f.code().equals("propulsion.axis_unavailable")
                        && f.severity() == ShipLintSeverity.FAIL
                        && f.message().contains("aft")));
        assertTrue(findings.stream().noneMatch(f ->
                f.code().equals("propulsion.single_actuator")
                        && f.message().contains("pitch")));
    }

    @Test
    void allocatorChoosingOneOfTwoThrustersIsNotAOneHitMobilityKill() {
        ActuatorSample first = sample(1, 2.5);
        ActuatorSample second = sample(2, 3.5);
        MassProperties mass = new MassProperties(100, new ModelPoint(0.5, 0.5, 0.5));
        InertiaTensor inertia = new InertiaTensor(100, 0, 0, 0, 100, 0, 0, 0, 100);

        List<ShipLintFinding> findings = ShipLintPropulsion.check(
                List.of(first, second), mass, inertia);

        assertTrue(findings.stream().noneMatch(f -> f.code().equals("propulsion.single_actuator")
                && f.message().contains("forward")), findings.toString());
    }

    @Test
    void limitedAxisNamesItsDeliveredAuthorityAndSolverResidual() {
        MassProperties mass = new MassProperties(100, new ModelPoint(0.5, 0.5, 0.5));
        InertiaTensor inertia = new InertiaTensor(100, 0, 0, 0, 100, 0, 0, 0, 100);

        List<ShipLintFinding> findings = ShipLintPropulsion.check(
                List.of(sample(1, 2.5)), mass, inertia);

        assertTrue(findings.stream().anyMatch(f ->
                f.code().equals("propulsion.axis_limited")
                        && f.message().contains("requested=")
                        && f.message().contains("achieved=")
                        && f.message().contains("residualForce=")
                        && f.message().contains("residualTorque=")
                        && f.message().contains("sweeps=")), findings.toString());
    }

    @Test
    void actuatorCountAboveSingleTickBudgetReportsIncompleteInsteadOfSolving() {
        List<ActuatorSample> many = LongStream.rangeClosed(1, 97)
                .mapToObj(id -> sample(id, id + 0.5)).toList();
        MassProperties mass = new MassProperties(100, new ModelPoint(0.5, 0.5, 0.5));
        InertiaTensor inertia = new InertiaTensor(100, 0, 0, 0, 100, 0, 0, 0, 100);

        List<ShipLintFinding> findings = ShipLintPropulsion.check(many, mass, inertia);

        assertEquals(1, findings.size());
        assertEquals("propulsion.budget", findings.get(0).code());
        assertEquals(ShipLintSeverity.WARN, findings.get(0).severity());
    }

    @Test
    void torqueCoupledAxisStillProbesLossOfDominantActuator() {
        List<ActuatorSample> coupled = List.of(
                sample(1, new ModelPoint(0.5, 1.5, 0.5), new ModelVector(1, 0, 0), 100),
                sample(2, new ModelPoint(0.5, -49.5, 0.5), new ModelVector(1, 0, 0), 2),
                sample(3, new ModelPoint(0.5, 0.5, 0.5), new ModelVector(0, 1, 0), 100));
        MassProperties mass = new MassProperties(100, new ModelPoint(0.5, 0.5, 0.5));
        InertiaTensor inertia = new InertiaTensor(100, 0, 0, 0, 100, 0, 0, 0, 100);

        List<ShipLintFinding> findings = ShipLintPropulsion.check(coupled, mass, inertia);

        assertTrue(findings.stream().anyMatch(f ->
                f.code().equals("propulsion.single_actuator")
                        && f.message().contains("port maneuver")
                        && f.cell().equals(Optional.of(new BlockCell(0, 1, 0)))),
                findings.toString());
    }

    @Test
    void balancedBuiltShipHasAllTwelveManeuversAndRedundancy() {
        ModelPoint centre = new ModelPoint(0.5, 0.5, 0.5);
        List<ActuatorSample> actuators = List.of(
                sample(1, new ModelPoint(0.5, -9.5, 0.5),
                        new ModelVector(1, 0, 0), 100),
                sample(2, new ModelPoint(0.5, 10.5, 0.5),
                        new ModelVector(1, 0, 0), 100),
                sample(3, new ModelPoint(0.5, -9.5, 0.5),
                        new ModelVector(-1, 0, 0), 100),
                sample(4, new ModelPoint(0.5, 10.5, 0.5),
                        new ModelVector(-1, 0, 0), 100),
                sample(5, new ModelPoint(0.5, 0.5, -9.5),
                        new ModelVector(0, 1, 0), 100),
                sample(6, new ModelPoint(0.5, 0.5, 10.5),
                        new ModelVector(0, 1, 0), 100),
                sample(7, new ModelPoint(0.5, 0.5, -9.5),
                        new ModelVector(0, -1, 0), 100),
                sample(8, new ModelPoint(0.5, 0.5, 10.5),
                        new ModelVector(0, -1, 0), 100),
                sample(9, new ModelPoint(-9.5, 0.5, 0.5),
                        new ModelVector(0, 0, 1), 100),
                sample(10, new ModelPoint(10.5, 0.5, 0.5),
                        new ModelVector(0, 0, 1), 100),
                sample(11, new ModelPoint(-9.5, 0.5, 0.5),
                        new ModelVector(0, 0, -1), 100),
                sample(12, new ModelPoint(10.5, 0.5, 0.5),
                        new ModelVector(0, 0, -1), 100));
        MassProperties mass = new MassProperties(100, centre);
        InertiaTensor inertia = new InertiaTensor(100, 0, 0, 0, 100, 0, 0, 0, 100);

        List<ShipLintFinding> findings = ShipLintPropulsion.check(
                actuators, mass, inertia);

        assertEquals(12, findings.stream().filter(f ->
                f.code().equals("propulsion.axis_ready")
                        && f.severity() == ShipLintSeverity.PASS).count(),
                findings.toString());
        assertTrue(findings.stream().noneMatch(f ->
                f.severity() == ShipLintSeverity.FAIL
                        || f.severity() == ShipLintSeverity.WARN), findings.toString());
    }

    private static ActuatorSample sample(
            long id, ModelPoint point, ModelVector direction, double thrust) {
        return new ActuatorSample(ActuatorDescriptor.of(new ComponentKey(id),
                ActuatorClass.MANEUVERING_THRUSTER, point, direction, thrust,
                Optional.empty()), ComponentOperatingState.OPERATIONAL, 1,
                ActuatorControlState.ENABLED, 1);
    }

    private static ActuatorSample sample(long id, double x) {
        return new ActuatorSample(
                ActuatorDescriptor.of(new ComponentKey(id), ActuatorClass.MANEUVERING_THRUSTER,
                        new ModelPoint(x, 0.5, 0.5), new ModelVector(0, 0, 1), 100,
                        Optional.empty()),
                ComponentOperatingState.OPERATIONAL, 1,
                ActuatorControlState.ENABLED, 1);
    }

    @Test
    void thrusterWithoutAdjacentConductingPowerNodeNamesItsCell() {
        ActuatorSample thruster = sample(1, 2.5);
        PowerNodeId generator = new PowerNodeId(1);
        PowerNetworkId network = new PowerNetworkId(1);
        PowerPublishedView power = new PowerPublishedView(new ShipKey(1), 1, true, false,
                Map.of(generator, network), Map.of(network, List.of(generator)),
                Map.of(network, new PowerNetworkAggregates(network, 100, 0, 0, 0, 0, 1)),
                Map.of(), Map.of(generator, new PowerNodeContribution(
                        PowerNodeRole.GENERATOR, 100, new BlockCell(0, 0, 0))));

        ShipLintFinding failure = ShipLintPropulsion.checkPowerAdjacency(
                List.of(thruster), power).stream()
                .filter(f -> f.code().equals("propulsion.power_isolated"))
                .findFirst().orElseThrow();

        assertEquals(new BlockCell(2, 0, 0), failure.cell().orElseThrow());
    }

    @Test
    void absentActuatorsDoNotClaimPowerAdjacencyPassed() {
        List<ShipLintFinding> findings = ShipLintPropulsion.checkPowerAdjacency(
                List.of(), powerWithoutNodes());
        assertTrue(findings.stream().noneMatch(f -> f.severity() == ShipLintSeverity.PASS));
    }

    private static PowerPublishedView powerWithoutNodes() {
        return new PowerPublishedView(new ShipKey(1), 1, true, false,
                Map.of(), Map.of(), Map.of(), Map.of(), Map.of());
    }
}
