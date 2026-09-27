package dev.voidcraft.model.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Pure solver tests: symmetric, asymmetric, underactuated, saturated, damaged, depowered, and
 * changing-centre-of-mass layouts, with hand-derived expectations.
 *
 * <p>The {@code r × F} arithmetic here deliberately uses the same conventions
 * {@code ForceTorqueGoldenTest} pinned for Issue #11: arms are taken from the centre of mass, and
 * a contribution is exactly {@code Wrench.fromForceAt}.
 */
class ControlAllocatorTest {

    private static final ModelPoint COM = new ModelPoint(8, 8, 8);
    private static final ModelVector PLUS_Z = new ModelVector(0, 0, 1);
    private static final ModelVector MINUS_Z = new ModelVector(0, 0, -1);

    private static ActuatorDescriptor thruster(long key, ModelPoint at, ModelVector direction, double thrust) {
        return ActuatorDescriptor.of(
                new ComponentKey(key),
                ActuatorClass.MANEUVERING_THRUSTER,
                at,
                direction,
                thrust,
                Optional.empty());
    }

    private static ActuatorFeasibility feasibilityOf(ActuatorDescriptor... descriptors) {
        return new ActuatorFeasibility(
                List.of(descriptors).stream()
                        .map(descriptor -> FeasibleActuator.of(descriptor, 1.0, 1.0))
                        .toList(),
                java.util.Map.of());
    }

    private static AllocationResult allocate(Wrench demand, ActuatorFeasibility feasibility) {
        return ControlAllocator.allocate(
                demand,
                feasibility,
                COM,
                AllocationSettings.scaledTo(feasibility.feasible(), COM));
    }

    @Nested
    @DisplayName("symmetric layouts")
    class Symmetric {

        @Test
        @DisplayName("a symmetric pair splits a pure force demand evenly and adds no torque")
        void symmetricPairSplitsEvenly() {
            // Two identical +Z thrusters at x = 6 and x = 10, symmetric about the centre of mass.
            ActuatorFeasibility feasibility = feasibilityOf(
                    thruster(1, new ModelPoint(6, 8, 8), PLUS_Z, 100.0),
                    thruster(2, new ModelPoint(10, 8, 8), PLUS_Z, 100.0));
            AllocationResult result = allocate(
                    new Wrench(new ModelVector(0, 0, 100.0), ModelVector.ZERO), feasibility);

            assertEquals(AllocationOutcome.ACHIEVED, result.outcome());
            assertEquals(0.5, result.commands().get(0).throttle(), 1e-9);
            assertEquals(0.5, result.commands().get(1).throttle(), 1e-9);
            assertEquals(100.0, result.achieved().forceNewtons().z(), 1e-9);
            assertEquals(0.0, result.achieved().torqueNewtonMetres().length(), 1e-9);
            assertEquals(0.0, result.residual().forceNewtons().length(), 1e-6);
        }

        @Test
        @DisplayName("an opposed pair serves a pure yaw demand with zero net force")
        void opposedPairYaws() {
            // +Z thrust at port (x = 10) and −Z thrust at starboard (x = 6): both torque −Y.
            // r × F for the port unit: (2,0,0) × (0,0,100) = (0, −200, 0) N·m at full throttle.
            ActuatorFeasibility feasibility = feasibilityOf(
                    thruster(1, new ModelPoint(10, 8, 8), PLUS_Z, 100.0),
                    thruster(2, new ModelPoint(6, 8, 8), MINUS_Z, 100.0));
            AllocationResult result = allocate(
                    new Wrench(ModelVector.ZERO, new ModelVector(0, -400.0, 0)), feasibility);

            assertEquals(AllocationOutcome.ACHIEVED, result.outcome());
            assertEquals(1.0, result.commands().get(0).throttle(), 1e-9);
            assertEquals(1.0, result.commands().get(1).throttle(), 1e-9);
            assertEquals(0.0, result.achieved().forceNewtons().length(), 1e-9);
            assertEquals(-400.0, result.achieved().torqueNewtonMetres().y(), 1e-9);
        }
    }

    @Nested
    @DisplayName("asymmetric layouts and the centre of mass")
    class Asymmetric {

        @Test
        @DisplayName("off-centre placement creates torque the solver must trade against")
        void offCentreSingleThrusterTrades() {
            // One +Z thruster at x = 10: full throttle gives F = (0,0,100), τ = (0,−200,0).
            // For a pure-force demand the one-dimensional optimum is
            //   u = (c·b)/(c·c) in scaled space with sF = 100, sτ = 200:
            //   c = (F/sF, τ/sτ) = (…,1,…,−1), b = (1, 0) → u = 1/2.
            ActuatorFeasibility feasibility = feasibilityOf(
                    thruster(1, new ModelPoint(10, 8, 8), PLUS_Z, 100.0));
            AllocationResult result = allocate(
                    new Wrench(new ModelVector(0, 0, 100.0), ModelVector.ZERO), feasibility);

            assertEquals(0.5, result.commands().get(0).throttle(), 1e-9);
            assertEquals(50.0, result.achieved().forceNewtons().z(), 1e-9);
            assertEquals(-100.0, result.achieved().torqueNewtonMetres().y(), 1e-9);
            assertEquals(50.0, result.residual().forceNewtons().z(), 1e-9);
            assertNotEquals(AllocationOutcome.ACHIEVED, result.outcome());
        }

        @Test
        @DisplayName("a saturated lift bank off the centre of mass holds attitude before force")
        void saturatedOffCentreBankHoldsAttitudeFirst() {
            // The Endeavour's live failure in miniature: four +Y lift nozzles whose centre is
            // 1.5 m forward of the centre of mass, asked for far more lift than they have.
            ModelVector up = new ModelVector(0, 1, 0);
            ActuatorFeasibility feasibility = feasibilityOf(
                    thruster(1, new ModelPoint(8, 6, 8 - 10.5), up, 100.0),
                    thruster(2, new ModelPoint(8, 6, 8 - 8.5), up, 100.0),
                    thruster(3, new ModelPoint(8, 6, 8 + 11.5), up, 100.0),
                    thruster(4, new ModelPoint(8, 6, 8 + 13.5), up, 100.0));
            Wrench demand = new Wrench(new ModelVector(0, 1000.0, 0), ModelVector.ZERO);
            AllocationSettings settings = AllocationSettings.scaledTo(feasibility.feasible(), COM);

            AllocationResult traded = ControlAllocator.allocate(demand, feasibility, COM, settings);
            AllocationResult held =
                    ControlAllocator.allocateAttitudeFirst(demand, feasibility, COM, settings);

            // The plain trade keeps every nozzle at full and accepts the pitch torque.
            assertTrue(Math.abs(traded.achieved().torqueNewtonMetres().x()) > 500.0,
                    "plain trade torque " + traded.achieved().torqueNewtonMetres());
            // Attitude first: the aft pair at full, the forward pair backed off to u = 0.76,
            // which is 352 N of lift and no torque.
            assertEquals(0.0, held.achieved().torqueNewtonMetres().length(), 5.0);
            assertEquals(352.0, held.achieved().forceNewtons().y(), 6.0);
            assertEquals(AllocationOutcome.SATURATED, held.outcome());
            assertEquals(demand, held.requested());
            assertEquals(1000.0 - held.achieved().forceNewtons().y(),
                    held.residual().forceNewtons().y(), 1e-9);
        }

        @Test
        @DisplayName("a layout that cannot push without turning still pushes when saturated")
        void singleOffCentreNozzleKeepsThePlainTrade() {
            ActuatorFeasibility feasibility = feasibilityOf(
                    thruster(1, new ModelPoint(10, 8, 8), PLUS_Z, 100.0));
            Wrench demand = new Wrench(new ModelVector(0, 0, 1000.0), ModelVector.ZERO);
            AllocationSettings settings = AllocationSettings.scaledTo(feasibility.feasible(), COM);

            AllocationResult held =
                    ControlAllocator.allocateAttitudeFirst(demand, feasibility, COM, settings);

            assertEquals(ControlAllocator.allocate(demand, feasibility, COM, settings), held);
            assertEquals(1.0, held.commands().get(0).throttle(), 1e-9);
        }

        @Test
        @DisplayName("a demand the bank can meet is answered exactly as the plain allocator does")
        void unsaturatedDemandIsUnchanged() {
            ActuatorFeasibility feasibility = feasibilityOf(
                    thruster(1, new ModelPoint(10, 8, 8), PLUS_Z, 100.0),
                    thruster(2, new ModelPoint(6, 8, 8), PLUS_Z, 100.0));
            Wrench demand = new Wrench(new ModelVector(0, 0, 100.0), ModelVector.ZERO);
            AllocationSettings settings = AllocationSettings.scaledTo(feasibility.feasible(), COM);

            assertEquals(ControlAllocator.allocate(demand, feasibility, COM, settings),
                    ControlAllocator.allocateAttitudeFirst(demand, feasibility, COM, settings));
        }

        @Test
        @DisplayName("moving the centre of mass changes the same layout's answer")
        void movingComChangesTheSolution() {
            ActuatorDescriptor port = thruster(1, new ModelPoint(10, 8, 8), PLUS_Z, 100.0);
            ActuatorDescriptor starboard = thruster(2, new ModelPoint(6, 8, 8), PLUS_Z, 100.0);
            Wrench demand = new Wrench(new ModelVector(0, 0, 100.0), ModelVector.ZERO);
            ActuatorFeasibility feasibility = feasibilityOf(port, starboard);

            AllocationResult centred = ControlAllocator.allocate(demand, feasibility, COM,
                    AllocationSettings.scaledTo(feasibility.feasible(), COM));
            ModelPoint shifted = new ModelPoint(9, 8, 8);
            AllocationResult offset = ControlAllocator.allocate(demand, feasibility, shifted,
                    AllocationSettings.scaledTo(feasibility.feasible(), shifted));

            assertEquals(centred.commands().get(0).throttle(), centred.commands().get(1).throttle(), 1e-9);
            // With the mass moved toward port the starboard thruster has the longer arm, so equal
            // throttles would yaw; the solver must answer differently than the centred case.
            assertNotEquals(
                    offset.commands().get(0).throttle(), offset.commands().get(1).throttle());
            assertTrue(offset.commands().get(0).throttle() > offset.commands().get(1).throttle(),
                    "the shorter-arm thruster carries more of an even-force demand");
        }
    }

    @Nested
    @DisplayName("saturation and infeasibility are named, not hidden")
    class Limits {

        @Test
        @DisplayName("a demand beyond total authority saturates and reports the exact shortfall")
        void saturationIsExplicit() {
            ActuatorFeasibility feasibility = feasibilityOf(
                    thruster(1, new ModelPoint(6, 8, 8), PLUS_Z, 100.0),
                    thruster(2, new ModelPoint(10, 8, 8), PLUS_Z, 100.0));
            AllocationResult result = allocate(
                    new Wrench(new ModelVector(0, 0, 500.0), ModelVector.ZERO), feasibility);

            assertEquals(AllocationOutcome.SATURATED, result.outcome());
            assertEquals(2, result.saturatedKeys().size());
            assertEquals(200.0, result.achieved().forceNewtons().z(), 1e-9);
            assertEquals(300.0, result.residual().forceNewtons().z(), 1e-9);
        }

        @Test
        @DisplayName("a demand no actuator has authority over is INFEASIBLE with a full residual")
        void underactuatedIsInfeasible() {
            // Both thrusters push +Z through the centre of mass; the demand is +X.
            ActuatorFeasibility feasibility = feasibilityOf(
                    thruster(1, new ModelPoint(8, 8, 6), PLUS_Z, 100.0),
                    thruster(2, new ModelPoint(8, 8, 10), PLUS_Z, 100.0));
            AllocationResult result = allocate(
                    new Wrench(new ModelVector(100.0, 0, 0), ModelVector.ZERO), feasibility);

            assertEquals(AllocationOutcome.INFEASIBLE, result.outcome());
            assertEquals(0.0, result.achieved().forceNewtons().length(), 1e-9);
            assertEquals(100.0, result.residual().forceNewtons().x(), 1e-9);
            for (ActuatorCommand command : result.commands()) {
                assertEquals(0.0, command.throttle(), 1e-9);
            }
        }

        @Test
        @DisplayName("an empty feasible set achieves only the zero demand")
        void emptySetIsHonest() {
            AllocationResult idle = allocate(Wrench.ZERO, ActuatorFeasibility.EMPTY);
            assertEquals(AllocationOutcome.ACHIEVED, idle.outcome());

            AllocationResult asked = allocate(
                    new Wrench(new ModelVector(0, 0, 100.0), ModelVector.ZERO),
                    ActuatorFeasibility.EMPTY);
            assertEquals(AllocationOutcome.INFEASIBLE, asked.outcome());
            assertEquals(100.0, asked.residual().forceNewtons().z(), 1e-9);
        }
    }

    @Nested
    @DisplayName("damage and power reduce authority before the solver runs")
    class Condition {

        @Test
        @DisplayName("a damaged actuator contributes its scaled limit, so more of the pair saturates")
        void damageScalesAuthority() {
            List<ActuatorSample> samples = List.of(
                    new ActuatorSample(
                            thruster(1, new ModelPoint(6, 8, 8), PLUS_Z, 100.0),
                            ComponentOperatingState.DEGRADED,
                            0.5,
                            ActuatorControlState.ENABLED,
                            1.0),
                    new ActuatorSample(
                            thruster(2, new ModelPoint(10, 8, 8), PLUS_Z, 100.0),
                            ComponentOperatingState.OPERATIONAL,
                            1.0,
                            ActuatorControlState.ENABLED,
                            1.0));
            ActuatorFeasibility feasibility =
                    ActuatorFeasibility.reduce(samples, new ModelVector(0, 0, 1));
            assertEquals(50.0, feasibility.feasible().get(0).effectiveMaxThrustNewtons(), 1e-9);

            AllocationResult result = allocate(
                    new Wrench(new ModelVector(0, 0, 300.0), ModelVector.ZERO), feasibility);
            assertEquals(AllocationOutcome.SATURATED, result.outcome());
            assertEquals(150.0, result.achieved().forceNewtons().z(), 1e-9);
            assertEquals(150.0, result.residual().forceNewtons().z(), 1e-9);
        }

        @Test
        @DisplayName("a depowered actuator vanishes from the feasible set with a named reason")
        void depoweredIsExcluded() {
            List<ActuatorSample> samples = List.of(
                    new ActuatorSample(
                            thruster(1, new ModelPoint(6, 8, 8), PLUS_Z, 100.0),
                            ComponentOperatingState.OPERATIONAL,
                            1.0,
                            ActuatorControlState.ENABLED,
                            0.0),
                    new ActuatorSample(
                            thruster(2, new ModelPoint(10, 8, 8), PLUS_Z, 100.0),
                            ComponentOperatingState.OPERATIONAL,
                            1.0,
                            ActuatorControlState.ENABLED,
                            1.0));
            ActuatorFeasibility feasibility =
                    ActuatorFeasibility.reduce(samples, new ModelVector(0, 0, 1));

            assertEquals(1, feasibility.feasible().size());
            assertEquals(ActuatorExclusionReason.POWER_STARVED,
                    feasibility.exclusions().get(new ComponentKey(1)));

            // The surviving thruster is off-centre, so the same force demand now buys torque too:
            // losing one side changes the envelope rather than applying a generic debuff.
            AllocationResult result = allocate(
                    new Wrench(new ModelVector(0, 0, 100.0), ModelVector.ZERO), feasibility);
            assertNotEquals(0.0, result.achieved().torqueNewtonMetres().length());
        }
    }

    @Nested
    @DisplayName("accounting and determinism")
    class Accounting {

        @Test
        @DisplayName("requested equals achieved plus residual, exactly")
        void residualAccountsExactly() {
            ActuatorFeasibility feasibility = feasibilityOf(
                    thruster(1, new ModelPoint(10, 8, 8), PLUS_Z, 100.0),
                    thruster(2, new ModelPoint(6, 9, 8), MINUS_Z, 80.0));
            Wrench demand = new Wrench(new ModelVector(0, 0, 70.0), new ModelVector(0, -50.0, 25.0));
            AllocationResult result = allocate(demand, feasibility);

            Wrench recomposed = result.achieved().plus(result.residual());
            assertEquals(demand.forceNewtons().x(), recomposed.forceNewtons().x(), 1e-9);
            assertEquals(demand.forceNewtons().y(), recomposed.forceNewtons().y(), 1e-9);
            assertEquals(demand.forceNewtons().z(), recomposed.forceNewtons().z(), 1e-9);
            assertEquals(demand.torqueNewtonMetres().y(), recomposed.torqueNewtonMetres().y(), 1e-9);

            Wrench summed = result.commands().stream()
                    .map(ActuatorCommand::contribution)
                    .reduce(Wrench.ZERO, Wrench::plus);
            assertEquals(result.achieved(), summed, "achieved is exactly the sum of contributions");
        }

        @Test
        @DisplayName("the same versioned input produces the identical result")
        void deterministicRepeat() {
            ActuatorFeasibility feasibility = feasibilityOf(
                    thruster(1, new ModelPoint(10, 8, 8), PLUS_Z, 100.0),
                    thruster(2, new ModelPoint(6, 8, 8), MINUS_Z, 80.0),
                    thruster(3, new ModelPoint(8, 10, 8), new ModelVector(1, 0, 0), 60.0));
            Wrench demand = new Wrench(new ModelVector(20.0, 0, 55.0), new ModelVector(0, -35.0, 10.0));

            AllocationResult first = allocate(demand, feasibility);
            AllocationResult second = allocate(demand, feasibility);
            assertEquals(first, second, "bit-identical output for identical input");
        }

        @Test
        @DisplayName("the sweep bound holds however unreachable the demand")
        void sweepBoundHolds() {
            ActuatorFeasibility feasibility = feasibilityOf(
                    thruster(1, new ModelPoint(10, 8, 8), PLUS_Z, 100.0));
            AllocationResult result = allocate(
                    new Wrench(new ModelVector(0, 0, 1e9), new ModelVector(1e9, 0, 0)), feasibility);
            assertTrue(result.sweepsUsed() <= AllocationSettings.STANDARD_MAX_SWEEPS,
                    "used " + result.sweepsUsed() + " sweeps");
        }
    }
}
