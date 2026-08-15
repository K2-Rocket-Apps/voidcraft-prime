package dev.voidcraft.model.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Instrument-mode allocator cost across the ADR-0003 ship-class actuator counts.
 *
 * <p>The counts are each class's declared active-system-instance total — 24 patrol, 120 capital,
 * 400 mega — which is the worst case in which every active instance is a thruster group. The
 * layout is deliberately asymmetric and the demand deliberately saturating, which maximises the
 * nonzero command count; the printed sweep total shows how many sweeps that actually took, and
 * the assertion holds the hard cap either way. A demand engineered to converge slowly still
 * cannot exceed {@code maxSweeps × n} coordinate steps, which is the bound being evidenced.
 *
 * <p>Ceilings are generous instrument-mode numbers on shared CI hardware; ADR-0003's absolute
 * per-phase milliseconds stay blocked on the reference server, as every benchmark in this
 * repository records. The printed lines are the evidence a future absolute gate would consume.
 */
class ControlAllocatorBenchmarkTest {

    private static final int[] TIER_ACTUATORS = {24, 120, 400};
    private static final int SOLVES_PER_TIER = 1_000;
    private static final long CEILING_NS = TimeUnit.SECONDS.toNanos(8);

    @Test
    @DisplayName("1000 worst-case solves per ship class stay inside the instrument-mode ceiling")
    void tierSolvesStayBounded() {
        ModelPoint com = new ModelPoint(8, 8, 8);
        for (int count : TIER_ACTUATORS) {
            ActuatorFeasibility feasibility = asymmetricLayout(count, com);
            AllocationSettings settings = AllocationSettings.scaledTo(feasibility.feasible(), com);
            // Unattainable: far beyond total authority, so saturation keeps every sweep busy.
            Wrench demand = new Wrench(
                    new ModelVector(1e9, 1e9, 1e9), new ModelVector(1e9, -1e9, 1e9));

            AllocationResult warmup = null;
            for (int i = 0; i < 100; i++) {
                warmup = ControlAllocator.allocate(demand, feasibility, com, settings);
            }
            assertEquals(AllocationOutcome.SATURATED, warmup.outcome());

            long start = System.nanoTime();
            int sweeps = 0;
            for (int i = 0; i < SOLVES_PER_TIER; i++) {
                AllocationResult result = ControlAllocator.allocate(demand, feasibility, com, settings);
                sweeps += result.sweepsUsed();
            }
            long elapsed = System.nanoTime() - start;
            System.out.println(String.format(Locale.ROOT,
                    "issue-12 allocator actuators=%d solves=%d sweeps=%d ns=%d nsPerSolve=%.0f",
                    count, SOLVES_PER_TIER, sweeps, elapsed, elapsed / (double) SOLVES_PER_TIER));
            assertTrue(sweeps <= SOLVES_PER_TIER * settings.maxSweeps(),
                    "sweep bound violated at " + count + " actuators");
            assertTrue(elapsed < CEILING_NS,
                    count + " actuators took " + elapsed + " ns for " + SOLVES_PER_TIER + " solves");
        }
    }

    private static ActuatorFeasibility asymmetricLayout(int count, ModelPoint com) {
        List<FeasibleActuator> feasible = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            // Deterministic, lopsided, and varied: positions spiral out one flank, directions
            // rotate through all axes, thrusts vary by a factor of five.
            double angle = i * 0.7;
            ModelPoint at = new ModelPoint(
                    com.x() + 2 + (i % 7),
                    com.y() + Math.sin(angle) * 3,
                    com.z() + Math.cos(angle) * 5);
            ModelVector direction = new ModelVector(
                    Math.cos(angle), Math.sin(angle * 0.5), 1.0 + Math.sin(angle));
            feasible.add(FeasibleActuator.of(
                    ActuatorDescriptor.of(
                            new ComponentKey(i + 1),
                            i % 5 == 0 ? ActuatorClass.MAIN_ENGINE : ActuatorClass.MANEUVERING_THRUSTER,
                            at,
                            direction,
                            10_000.0 + (i % 5) * 10_000.0,
                            Optional.empty()),
                    1.0,
                    1.0));
        }
        return new ActuatorFeasibility(feasible, java.util.Map.of());
    }
}
