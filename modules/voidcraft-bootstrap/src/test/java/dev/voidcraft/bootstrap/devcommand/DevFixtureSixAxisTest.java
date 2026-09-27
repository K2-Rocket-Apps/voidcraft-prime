package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.propulsion.AllocationOutcome;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import java.util.Optional;
import java.util.function.ToDoubleFunction;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Issue #12: the fixture's {@code ControlAllocator} has always supported placement-aware
 * thrusters with arbitrary local position and orientation — what could not answer a Helm request
 * for anything but forward and back was {@code DevFixtureRig}'s own geometry, which installed
 * thrust on the z axis only. Pressing Up on a real Helm console showed {@code Control: HELD},
 * {@code Status: INFEASIBLE}, and zero vertical velocity, not because the allocator refused the
 * request but because no installed actuator could produce a newton of y force to give it.
 *
 * <p>This class is the regression suite for the fix: every one of the six translation directions,
 * achieved with the residual torque a correctly placed mirrored pair produces — nothing, to the
 * allocator's own floating-point precision — on two hulls whose centres of mass are not related by
 * any symmetry the layout could special-case. Yaw gets the same exact result on the hull whose
 * centre of mass sits off the half-cell grid, and a documented bounded one on the hull where it
 * sits on a cell boundary — see {@link #yawOnTheBoundaryHullIsBoundedNotExact} for why translation
 * does not share that caveat but yaw does. {@link #aHelmUpRequestIsNoLongerInfeasible} names the
 * exact defect the issue reported; the rest is the coverage a fix that only handled Up would still
 * be missing.
 */
class DevFixtureSixAxisTest {

    private static final double EXACT = 1e-6;

    @ParameterizedTest(name = "{0} on the {1}")
    @MethodSource("translationCases")
    @DisplayName("a full-deflection translation stick achieves force on its own axis and nothing else")
    void aFullDeflectionTranslationAchievesItsAxisAlone(
            String label, String hullLabel, ModelVector direction,
            ToDoubleFunction<ModelVector> axis, boolean boundary) {
        DevCommandFixtureHarness harness = boundary ? boundaryHull() : defaultHull();
        harness.runTick(HelmIntent.IDLE);
        harness.runTick(translate(direction));

        PropulsionSolution solution = harness.propulsion().solutionOf(harness.ship()).orElseThrow();
        assertEquals(AllocationOutcome.ACHIEVED, solution.allocation().outcome(),
                label + " on the " + hullLabel + " must be met, not reported infeasible: "
                        + solution.allocation().achieved());

        ModelVector achievedForce = solution.allocation().achieved().forceNewtons();
        assertTrue(axis.applyAsDouble(achievedForce) > 0.0,
                label + " on the " + hullLabel + " must push along its own axis: " + achievedForce);
        assertEquals(achievedForce.length(), Math.abs(axis.applyAsDouble(achievedForce)), EXACT,
                label + " on the " + hullLabel + " must not leak force onto the other two axes: "
                        + achievedForce);
        assertEquals(0.0, solution.allocation().achieved().torqueNewtonMetres().length(), EXACT,
                label + " on the " + hullLabel + " must not pitch, yaw, or roll the hull: "
                        + solution.allocation().achieved());
    }

    static Stream<Arguments> translationCases() {
        List<Object[]> directions = List.of(
                new Object[]{"forward", FORWARD, (ToDoubleFunction<ModelVector>) ModelVector::z},
                new Object[]{"back", AFT, (ToDoubleFunction<ModelVector>) v -> -v.z()},
                new Object[]{"up", UP, (ToDoubleFunction<ModelVector>) ModelVector::y},
                new Object[]{"down", DOWN, (ToDoubleFunction<ModelVector>) v -> -v.y()},
                new Object[]{"port", PORT, (ToDoubleFunction<ModelVector>) ModelVector::x},
                new Object[]{"starboard", STARBOARD, (ToDoubleFunction<ModelVector>) v -> -v.x()});
        List<Object[]> hulls = List.of(
                new Object[]{"default hull", false},
                new Object[]{"boundary hull", true});
        return directions.stream().flatMap(direction -> hulls.stream().map(hull -> Arguments.of(
                direction[0], hull[0], direction[1], direction[2], hull[1])));
    }

    @Test
    @DisplayName("full-deflection yaw achieves torque about the yaw axis and no translation")
    void yawLeftAndRightAchieveTorqueAlone() {
        DevCommandFixtureHarness harness = defaultHull();
        harness.runTick(HelmIntent.IDLE);

        for (double sign : new double[]{-1.0, 1.0}) {
            harness.runTick(yaw(sign));
            PropulsionSolution solution = harness.propulsion().solutionOf(harness.ship()).orElseThrow();
            assertEquals(AllocationOutcome.ACHIEVED, solution.allocation().outcome(),
                    "yaw " + sign + " must be met, not reported infeasible: "
                            + solution.allocation().achieved());
            assertEquals(0.0, solution.allocation().achieved().forceNewtons().length(), EXACT,
                    "a pure yaw stick must not translate the hull: " + solution.allocation().achieved());
            ModelVector torque = solution.allocation().achieved().torqueNewtonMetres();
            assertTrue(Math.signum(torque.y()) == Math.signum(sign),
                    "yaw " + sign + " must produce torque in the requested sense: "
                            + solution.allocation().achieved());
            assertEquals(torque.length(), Math.abs(torque.y()), EXACT,
                    "yaw " + sign + " must not pitch or roll the hull: " + solution.allocation().achieved());
        }
    }

    @Test
    @DisplayName("full-deflection yaw on the boundary hull stays close to on-axis, within a documented bound")
    void yawOnTheBoundaryHullIsBoundedNotExact() {
        // Yaw is answered by throttling the axial bank's two columns against each other, but a
        // lateral-bank thruster's own torque about y (az * Fx, see registerLateralMember's
        // Javadoc) is not zero — X-thrust and yaw share an axis the way Y-thrust and roll do not.
        // On the default hull the coordinate-descent solve never finds it worth recruiting one:
        // yawLeftAndRightAchieveTorqueAlone above measures exactly zero pitch and roll. On the
        // boundary hull it does, chasing a fraction more scaled-residual reduction than the axial
        // bank alone can supply within the sweep cap, and that recruitment does not fully converge:
        // measured, a full-deflection yaw here achieves 99.8% of the on-axis torque the default
        // hull gets exactly, plus an off-axis (pitch and roll) leak of about 50 N·m and a force
        // leak under 2 N — both tiny next to the roughly 8 200 N·m of yaw torque and the
        // multi-hundred-thousand-newton forces the six-axis translation cases above measure, but
        // real, and the same twelve-actuator shared-torque-scale conditioning
        // aBoundaryHullDoesNotPitchAtAPartialStick documents for translation. The bounds below are
        // an order of magnitude looser than the measured numbers, so a regression that made this
        // meaningfully worse — not just numerically different — still fails here.
        DevCommandFixtureHarness harness = boundaryHull();
        harness.runTick(HelmIntent.IDLE);

        for (double sign : new double[]{-1.0, 1.0}) {
            harness.runTick(yaw(sign));
            PropulsionSolution solution = harness.propulsion().solutionOf(harness.ship()).orElseThrow();
            ModelVector force = solution.allocation().achieved().forceNewtons();
            ModelVector torque = solution.allocation().achieved().torqueNewtonMetres();
            assertTrue(Math.signum(torque.y()) == Math.signum(sign),
                    "yaw " + sign + " must still produce torque in the requested sense: " + torque);
            assertTrue(Math.abs(torque.y()) > 8_000.0,
                    "yaw " + sign + " must still deliver nearly all of its on-axis torque: " + torque);
            double offAxisTorque = Math.sqrt(torque.x() * torque.x() + torque.z() * torque.z());
            assertTrue(offAxisTorque < 500.0,
                    "yaw " + sign + " leaked more pitch/roll than the documented bound: " + torque);
            assertTrue(force.length() < 50.0,
                    "yaw " + sign + " leaked more translation than the documented bound: " + force);
        }
    }

    @Test
    @DisplayName("a Helm Up request is no longer infeasible, and the ship actually rises")
    void aHelmUpRequestIsNoLongerInfeasible() {
        // The exact live repro this issue reported: spawn on a dev fixture, open Helm, press Up.
        // Forward worked because the rig's only thrust was on z; Up asked the allocator for y
        // force no installed actuator could produce, so the allocator correctly reported
        // INFEASIBLE and vertical velocity stayed 0.0 forever, no matter how long the stick was
        // held. That is not a bug in the allocator being fixed here — placement-aware allocation
        // has supported an arbitrary actuator at an arbitrary orientation since Issue #12 shipped
        // — it is this fixture's own geometry finally installing an actuator capable of answering
        // the request it is given.
        DevCommandFixtureHarness harness = defaultHull();
        harness.runTick(HelmIntent.IDLE);
        // World axes, not model axes — matching aForwardIntentMovesTheShip's own speed check,
        // since the ship's kinematics are reported on world axes and this must hold regardless of
        // the test ship's orientation.
        double speedBefore = harness.ships().state().kinematicsOf(harness.handle())
                .orElseThrow().linearVelocityMetresPerSecond().length();

        for (int i = 0; i < 5; i++) {
            harness.runTick(translate(UP));
        }

        PropulsionSolution solution = harness.propulsion().solutionOf(harness.ship()).orElseThrow();
        assertNotEquals(AllocationOutcome.INFEASIBLE, solution.allocation().outcome(),
                "Up must not be reported infeasible: " + solution.allocation().achieved());
        assertTrue(solution.allocation().achieved().forceNewtons().y() > 0.0,
                "Up must achieve a nonzero upward wrench: " + solution.allocation().achieved());

        double speedAfter = harness.ships().state().kinematicsOf(harness.handle())
                .orElseThrow().linearVelocityMetresPerSecond().length();
        assertTrue(speedAfter > speedBefore,
                "the published wrench must actually move the ship: "
                        + speedBefore + " -> " + speedAfter + " m/s");
    }

    @Test
    @DisplayName("the rig installs four actuators per axis, not four actuators total")
    void theRigInstallsFourThrustersPerAxis() {
        // The structural fact the rest of this class exercises in flight: the old fixture had
        // THRUSTER_COUNT == 4, every one of them z-only, so no combination of throttles could ever
        // produce a y or x newton. A count check alone would not have caught a rig that grew to
        // twelve thrusters all still facing z, so this also asserts at least one installed
        // actuator points along the other two axes each.
        DevCommandFixtureHarness harness = defaultHull();

        assertEquals(4, DevFixtureRig.Z_AXIS_THRUSTER_COUNT);
        assertEquals(4, DevFixtureRig.Y_AXIS_THRUSTER_COUNT);
        assertEquals(4, DevFixtureRig.X_AXIS_THRUSTER_COUNT);
        assertEquals(12, DevFixtureRig.THRUSTER_COUNT);

        List<ComponentRecord> actuators = harness.context().registry()
                .byCapability(harness.ship(), ThrusterTypes.PROPULSION_ACTUATOR);
        assertEquals(DevFixtureRig.THRUSTER_COUNT, actuators.size());

        long zCapable = actuators.stream()
                .filter(a -> Math.abs(a.placement().forward().z()) > 0.0)
                .count();
        long yCapable = actuators.stream()
                .filter(a -> Math.abs(a.placement().forward().y()) > 0.0)
                .count();
        long xCapable = actuators.stream()
                .filter(a -> Math.abs(a.placement().forward().x()) > 0.0)
                .count();
        assertEquals(DevFixtureRig.Z_AXIS_THRUSTER_COUNT, zCapable,
                "the pre-existing axial bank must still be exactly four; this is the bank the old"
                        + " fixture had entirely");
        assertEquals(DevFixtureRig.Y_AXIS_THRUSTER_COUNT, yCapable,
                "the old four-thruster fixture had none of these; Up and Down were structurally"
                        + " unreachable, not merely unsolved");
        assertEquals(DevFixtureRig.X_AXIS_THRUSTER_COUNT, xCapable,
                "the old four-thruster fixture had none of these; Port and Starboard were"
                        + " structurally unreachable, not merely unsolved");
    }

    private static DevCommandFixtureHarness defaultHull() {
        DevCommandFixtureHarness harness = new DevCommandFixtureHarness();
        DevFixtureRig.install(harness.context(), harness.ship());
        harness.drainPowerTopology();
        return harness;
    }

    private static DevCommandFixtureHarness boundaryHull() {
        DevCommandFixtureHarness harness = new DevCommandFixtureHarness();
        harness.ships().setMass(harness.ship(),
                new MassProperties(122_500.0, new ModelPoint(8.0, 9.0, 8.0)));
        DevFixtureRig.install(harness.context(), harness.ship());
        harness.drainPowerTopology();
        return harness;
    }

    private static final ModelVector FORWARD = new ModelVector(0, 0, 1);
    private static final ModelVector AFT = new ModelVector(0, 0, -1);
    private static final ModelVector UP = new ModelVector(0, 1, 0);
    private static final ModelVector DOWN = new ModelVector(0, -1, 0);
    private static final ModelVector PORT = new ModelVector(1, 0, 0);
    private static final ModelVector STARBOARD = new ModelVector(-1, 0, 0);

    private static HelmIntent translate(ModelVector direction) {
        return new HelmIntent(direction, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                1.0, AssistFlags.NONE, false);
    }

    private static HelmIntent yaw(double sign) {
        return new HelmIntent(ModelVector.ZERO, new ModelVector(0, sign, 0), Optional.empty(),
                Optional.empty(), 1.0, AssistFlags.NONE, false);
    }
}
