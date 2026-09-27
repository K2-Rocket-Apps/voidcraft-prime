package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.application.devcommand.ShipLintFinding;
import dev.voidcraft.application.devcommand.ShipLintSeverity;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.propulsion.ActuatorCommand;
import dev.voidcraft.model.propulsion.ActuatorFeasibility;
import dev.voidcraft.model.propulsion.ActuatorSample;
import dev.voidcraft.model.propulsion.AllocationOutcome;
import dev.voidcraft.model.propulsion.AllocationResult;
import dev.voidcraft.model.propulsion.AllocationSettings;
import dev.voidcraft.model.propulsion.ControlAllocator;
import dev.voidcraft.model.propulsion.FeasibleActuator;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerAllocator;
import dev.voidcraft.model.power.PowerAttachedLoad;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Bounded, hypothetical maneuver queries against ADR-0014's actual allocator. */
final class ShipLintPropulsion {

    private static final int MAX_ACTUATORS = 96;
    private static final int MAX_LOSS_PROBES = 48;
    private static final double PROBE_FRACTION = 0.1;
    private static final double ACTIVE_THROTTLE = 1e-6;
    private static final List<Axis> AXES = List.of(
            new Axis("port", new ModelVector(1, 0, 0), false),
            new Axis("starboard", new ModelVector(-1, 0, 0), false),
            new Axis("up", new ModelVector(0, 1, 0), false),
            new Axis("down", new ModelVector(0, -1, 0), false),
            new Axis("forward", new ModelVector(0, 0, 1), false),
            new Axis("aft", new ModelVector(0, 0, -1), false),
            new Axis("pitch+", new ModelVector(1, 0, 0), true),
            new Axis("pitch-", new ModelVector(-1, 0, 0), true),
            new Axis("yaw+", new ModelVector(0, 1, 0), true),
            new Axis("yaw-", new ModelVector(0, -1, 0), true),
            new Axis("roll+", new ModelVector(0, 0, 1), true),
            new Axis("roll-", new ModelVector(0, 0, -1), true));

    private ShipLintPropulsion() {
    }

    static List<ShipLintFinding> check(
            List<ActuatorSample> samples, MassProperties mass, InertiaTensor inertia) {
        return check(samples, mass, inertia, false);
    }

    static List<ShipLintFinding> check(
            List<ActuatorSample> samples, MassProperties mass, InertiaTensor inertia,
            boolean explicitDeveloperRig) {
        if (samples.isEmpty()) {
            return List.of(finding(ShipLintSeverity.FAIL, "propulsion.absent",
                    "ship has no propulsion actuators", null));
        }
        if (samples.size() > MAX_ACTUATORS) {
            return List.of(finding(ShipLintSeverity.WARN, "propulsion.budget",
                    "actuator count exceeds " + MAX_ACTUATORS + "; maneuver probes deferred", null));
        }
        double totalThrust = 0.0;
        double totalMoment = 0.0;
        ModelPoint centre = mass.centreOfMassInModel();
        for (ActuatorSample sample : samples) {
            double thrust = sample.descriptor().maxThrustNewtons();
            totalThrust += thrust;
            totalMoment += thrust * sample.descriptor().applicationInModel().minus(centre).length();
        }
        double forceProbe = totalThrust * PROBE_FRACTION;
        double momentProbe = Math.max(1.0, totalMoment) * PROBE_FRACTION;
        BlockCell anchor = cellOf(samples.get(0));
        List<ShipLintFinding> findings = new ArrayList<>();
        int lossProbes = 0;
        boolean lossProbesOmitted = false;
        for (Axis axis : AXES) {
            Wrench demand = axis.rotation()
                    ? new Wrench(ModelVector.ZERO, axis.vector().scaled(momentProbe))
                    : new Wrench(axis.vector().scaled(forceProbe), ModelVector.ZERO);
            ActuatorFeasibility feasible = ActuatorFeasibility.reduce(samples, demand.forceNewtons());
            AllocationSettings settings = AllocationSettings.scaledTo(feasible.feasible(), centre);
            AllocationResult answer = ControlAllocator.allocate(demand, feasible, centre,
                    settings);
            double support = support(answer, axis);
            double requested = axis.rotation() ? momentProbe : forceProbe;
            boolean unavailable = support <= requested * 0.01;
            if (unavailable) {
                boolean fixturePitchGap = explicitDeveloperRig
                        && (axis.name().equals("pitch+") || axis.name().equals("pitch-"));
                findings.add(finding(
                        fixturePitchGap ? ShipLintSeverity.WARN : ShipLintSeverity.FAIL,
                        fixturePitchGap ? "propulsion.fixture_axis_unavailable"
                                : "propulsion.axis_unavailable",
                        axis.name() + " maneuver has no useful authority ("
                                + answer.outcome() + ")"
                                + (fixturePitchGap
                                        ? "; explicit developer rig is not a complete built ship"
                                        : ""), anchor));
            } else if (answer.outcome() != AllocationOutcome.ACHIEVED) {
                findings.add(finding(ShipLintSeverity.WARN, "propulsion.axis_limited",
                        String.format(Locale.ROOT,
                                "%s maneuver has partial or coupled authority (%s); requested=%.3g"
                                        + " %s, achieved=%.3g %s along axis (%.1f%%),"
                                        + " residualForce=%.3g N, residualTorque=%.3g N m,"
                                        + " sweeps=%d/%d",
                                axis.name(), answer.outcome(), requested,
                                axis.rotation() ? "N m" : "N", support,
                                axis.rotation() ? "N m" : "N", 100.0 * support / requested,
                                answer.residual().forceNewtons().length(),
                                answer.residual().torqueNewtonMetres().length(),
                                answer.sweepsUsed(), settings.maxSweeps()), anchor));
            } else {
                findings.add(finding(ShipLintSeverity.PASS, "propulsion.axis_ready",
                        axis.name() + " maneuver is feasible", null));
            }
            if (unavailable) {
                continue;
            }
            for (ActuatorCommand command : answer.commands()) {
                if (command.throttle() <= ACTIVE_THROTTLE) {
                    continue;
                }
                if (lossProbes >= MAX_LOSS_PROBES) {
                    lossProbesOmitted = true;
                    continue;
                }
                lossProbes++;
                // Feasibility reduction only depends on each sample and this fixed
                // demand. Removing one key cannot change another actuator's health,
                // alignment, power, or ordering, so reuse the already reduced set.
                List<FeasibleActuator> afterLoss = feasible.feasible().stream()
                        .filter(sample -> !sample.descriptor().key().equals(command.key()))
                        .toList();
                ActuatorFeasibility remaining = new ActuatorFeasibility(
                        afterLoss, Map.of());
                AllocationResult replacement = ControlAllocator.allocate(demand, remaining, centre,
                        AllocationSettings.scaledTo(remaining.feasible(), centre));
                if (support(replacement, axis) > support * 0.01) {
                    continue;
                }
                BlockCell cell = samples.stream()
                        .filter(sample -> sample.descriptor().key().equals(command.key()))
                        .findFirst().map(ShipLintPropulsion::cellOf).orElse(anchor);
                findings.add(finding(ShipLintSeverity.FAIL, "propulsion.single_actuator",
                        axis.name() + " maneuver depends on actuator " + command.key(), cell));
            }
        }
        if (lossProbesOmitted) {
            findings.add(finding(ShipLintSeverity.WARN, "propulsion.budget",
                    "single-actuator loss probes capped at " + MAX_LOSS_PROBES
                            + "; remaining redundancy checks unavailable", null));
        }
        return List.copyOf(findings);
    }

    private static double support(AllocationResult answer, Axis axis) {
        ModelVector achieved = axis.rotation()
                ? answer.achieved().torqueNewtonMetres()
                : answer.achieved().forceNewtons();
        return Math.max(0.0, achieved.dot(axis.vector()));
    }

    /** Uses P5's own attached-load rule to check each nozzle's power adjacency. */
    static List<ShipLintFinding> checkPowerAdjacency(
            List<ActuatorSample> samples, PowerPublishedView power) {
        if (samples.isEmpty()) {
            return List.of(finding(ShipLintSeverity.WARN, "propulsion.power_inapplicable",
                    "no actuators exist to check for power adjacency", null));
        }
        if (power.dirty() || !power.ownershipValid()) {
            return List.of(finding(ShipLintSeverity.WARN, "propulsion.power_unpublished",
                    "power topology is dirty or ownership-invalid", null));
        }
        if (samples.size() > MAX_ACTUATORS || power.contributions().size() > 8_192) {
            return List.of(finding(ShipLintSeverity.WARN, "propulsion.power_budget",
                    "actuator or power graph exceeds bounded adjacency check", null));
        }
        List<PowerAttachedLoad> loads = new ArrayList<>();
        for (ActuatorSample sample : samples) {
            loads.add(new PowerAttachedLoad(sample.descriptor().key(), cellOf(sample), 1,
                    PowerPriority.HIGH));
        }
        PowerAllocationView allocation = PowerAllocator.allocate(power,
                Map.of(), Map.of(), Map.of(), loads);
        List<ShipLintFinding> findings = new ArrayList<>();
        for (PowerAttachedLoad load : loads) {
            PowerConsumerShare share = allocation.attached().get(load.key());
            if (share == null || share.reason() == PowerShedReason.ISOLATED) {
                findings.add(finding(ShipLintSeverity.FAIL, "propulsion.power_isolated",
                        "actuator " + load.key()
                                + " is not face-adjacent to a conducting power node",
                        load.cell()));
            }
        }
        if (findings.isEmpty()) {
            findings.add(finding(ShipLintSeverity.PASS, "propulsion.power_adjacent",
                    "all actuators attach to the published power graph", null));
        }
        return List.copyOf(findings);
    }

    private static BlockCell cellOf(ActuatorSample sample) {
        ModelPoint point = sample.descriptor().applicationInModel();
        return new BlockCell((int) Math.floor(point.x()),
                (int) Math.floor(point.y()), (int) Math.floor(point.z()));
    }

    private static ShipLintFinding finding(
            ShipLintSeverity severity, String code, String message, BlockCell cell) {
        return new ShipLintFinding(severity, code, message, Optional.ofNullable(cell));
    }

    private record Axis(String name, ModelVector vector, boolean rotation) {
    }
}
