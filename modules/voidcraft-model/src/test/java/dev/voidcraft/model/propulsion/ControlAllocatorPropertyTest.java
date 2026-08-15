package dev.voidcraft.model.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Property tests over randomised layouts and demands, with a fixed seed so a failure replays.
 *
 * <p>The properties are the issue's invariants: throttles stay in the box (nonnegative control),
 * no command exceeds its actuator's effective limit, requested always equals achieved plus
 * residual, the solver never does worse than commanding nothing, and the same input twice is the
 * same output twice.
 */
class ControlAllocatorPropertyTest {

    private static final int CASES = 250;
    private static final long SEED = 0x12C0FFEEL;

    @Test
    @DisplayName("bounds, limit compliance, exact accounting, progress, and determinism hold")
    void invariantsHoldAcrossRandomLayouts() {
        Random random = new Random(SEED);
        for (int trial = 0; trial < CASES; trial++) {
            int count = 1 + random.nextInt(12);
            ModelPoint com = new ModelPoint(
                    4 + random.nextDouble() * 8,
                    4 + random.nextDouble() * 8,
                    4 + random.nextDouble() * 8);
            List<FeasibleActuator> feasible = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                ModelVector direction = randomDirection(random);
                double health = 0.05 + random.nextDouble() * 0.95;
                double power = 0.05 + random.nextDouble() * 0.95;
                feasible.add(FeasibleActuator.of(
                        ActuatorDescriptor.of(
                                new ComponentKey(i + 1),
                                random.nextBoolean()
                                        ? ActuatorClass.MANEUVERING_THRUSTER
                                        : ActuatorClass.MAIN_ENGINE,
                                new ModelPoint(
                                        random.nextDouble() * 16,
                                        random.nextDouble() * 16,
                                        random.nextDouble() * 16),
                                direction,
                                10.0 + random.nextDouble() * 100_000.0,
                                Optional.empty()),
                        health,
                        power));
            }
            ActuatorFeasibility feasibility = new ActuatorFeasibility(feasible, java.util.Map.of());
            Wrench demand = new Wrench(
                    randomVector(random, 200_000.0), randomVector(random, 400_000.0));
            AllocationSettings settings = AllocationSettings.scaledTo(feasible, com);

            AllocationResult result = ControlAllocator.allocate(demand, feasibility, com, settings);
            AllocationResult replay = ControlAllocator.allocate(demand, feasibility, com, settings);
            assertEquals(result, replay, "trial " + trial + ": determinism");

            assertTrue(result.sweepsUsed() <= settings.maxSweeps(), "trial " + trial + ": bound");
            for (int i = 0; i < count; i++) {
                ActuatorCommand command = result.commands().get(i);
                double throttle = command.throttle();
                assertTrue(throttle >= 0.0 && throttle <= 1.0,
                        "trial " + trial + ": throttle " + throttle);
                double limit = feasible.get(i).effectiveMaxThrustNewtons();
                assertTrue(command.forceNewtons().length() <= limit * (1.0 + 1e-9),
                        "trial " + trial + ": force " + command.forceNewtons().length()
                                + " over limit " + limit);
            }

            Wrench recomposed = result.achieved().plus(result.residual());
            assertVectorClose(demand.forceNewtons(), recomposed.forceNewtons(), trial);
            assertVectorClose(demand.torqueNewtonMetres(), recomposed.torqueNewtonMetres(), trial);

            double solved = scaledNorm(result.residual(), settings);
            double idle = scaledNorm(demand, settings);
            assertTrue(solved <= idle + 1e-9,
                    "trial " + trial + ": solver did worse than doing nothing: "
                            + solved + " > " + idle);
        }
    }

    private static void assertVectorClose(ModelVector expected, ModelVector actual, int trial) {
        double scale = Math.max(1.0, expected.length());
        assertTrue(expected.minus(actual).length() <= 1e-9 * scale,
                "trial " + trial + ": expected " + expected + " got " + actual);
    }

    private static double scaledNorm(Wrench wrench, AllocationSettings settings) {
        double forceScaled = wrench.forceNewtons().length() / settings.forceScaleNewtons();
        double torqueScaled = wrench.torqueNewtonMetres().length() / settings.torqueScaleNewtonMetres();
        return Math.sqrt(forceScaled * forceScaled + torqueScaled * torqueScaled);
    }

    private static ModelVector randomDirection(Random random) {
        while (true) {
            ModelVector candidate = new ModelVector(
                    random.nextDouble() * 2 - 1,
                    random.nextDouble() * 2 - 1,
                    random.nextDouble() * 2 - 1);
            if (candidate.length() > 0.1) {
                return candidate;
            }
        }
    }

    private static ModelVector randomVector(Random random, double magnitude) {
        return new ModelVector(
                (random.nextDouble() * 2 - 1) * magnitude,
                (random.nextDouble() * 2 - 1) * magnitude,
                (random.nextDouble() * 2 - 1) * magnitude);
    }
}
