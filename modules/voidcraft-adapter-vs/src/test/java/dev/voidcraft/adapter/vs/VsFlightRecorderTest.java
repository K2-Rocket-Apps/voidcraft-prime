package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Issue #599: the flight recorder's residual is the velocity change that neither Voidcraft's force, gravity nor
 * Valkyrien Skies' own aerodynamics explain, and an unexplained jump is written out as an incident.
 */
class VsFlightRecorderTest {

    private static final double DT = 1.0 / 60.0;
    private static final double MASS = 1.0e6;
    private static final double G = -10.0;
    private static final double[] ZERO = {0, 0, 0};

    /** Callbacks advance by several per step, as the engine fires one per physics level; that must not matter. */
    private static final long CALLBACKS_PER_STEP = 4;

    private final VsFlightRecorder recorder = new VsFlightRecorder(2.0, 150.0, 10.0);
    private long epoch;
    private long callback;
    private long nanos;

    private double y;

    private double step(double vy, double forceY, double liftY) {
        y += vy * DT;
        return stepAt(y, vy, forceY, liftY);
    }

    private double stepAt(double atY, double vy, double forceY, double liftY) {
        callback += CALLBACKS_PER_STEP;
        nanos += 16_666_667L;
        return recorder.record(7L, epoch, callback, nanos, DT, new double[] {0, atY, 0}, new double[] {0, vy, 0}, ZERO,
                MASS, G, new double[] {0, forceY, 0}, ZERO, 1L, 1L, false,
                new VsAirSample(nanos, new VsAirSample.Force(0, 0, 0, true),
                        new VsAirSample.Force(0, liftY, 0, true)));
    }

    @Test
    void aHoverCarriedByItsOwnThrustHasNoResidual() {
        assertTrue(Double.isNaN(step(0.0, MASS * 10.0, 0.0)), "the first step of a track has nothing to compare");
        for (int i = 0; i < 20; i++) {
            assertEquals(0.0, step(0.0, MASS * 10.0, 0.0), 1.0e-9);
        }
    }

    @Test
    void aNewIncarnationDoesNotReadTheTransferAsAnImpulse() {
        stepAt(5.0, 3.0, MASS * 10.0, 0.0);
        epoch++;
        assertTrue(Double.isNaN(stepAt(200.0, 25.0, MASS * 10.0, 0.0)),
                "the first sample after transfer has no previous sample in its incarnation");
        assertEquals(0.0, step(25.0, MASS * 10.0, 0.0), 1.0e-9);
    }

    @Test
    void aFallUnderGravityIsExplained() {
        double v = 0.0;
        step(v, 0.0, 0.0);
        for (int i = 0; i < 20; i++) {
            v += G * DT;
            assertEquals(0.0, step(v, 0.0, 0.0), 1.0e-9);
        }
    }

    @Test
    void liftStoredBeforeItsMultiplierIsSubtractedFromTheNextStep() {
        // The controller stores lift before multiplying it by ten; 1e5 N stored is 1e6 N applied, 1 m/s^2 on 1e6 kg.
        step(0.0, MASS * 10.0, 0.0);
        double residual = step(1.0 * DT, MASS * 10.0, 1.0e5);
        assertEquals(0.0, residual, 1.0e-9);
    }

    @Test
    void anUnexplainedJumpIsAnIncidentNamingTheStep() {
        step(0.0, MASS * 10.0, 0.0);
        for (int i = 0; i < 10; i++) {
            step(0.0, MASS * 10.0, 0.0);
        }
        double residual = step(25.0, MASS * 10.0, 0.0);
        assertEquals(25.0, residual, 1.0e-9);
        for (int i = 0; i < VsFlightRecorder.AFTER; i++) {
            step(25.0, MASS * 10.0, 0.0);
        }
        List<List<String>> drained = new ArrayList<>();
        recorder.drain(drained::add);
        assertEquals(1, drained.size());
        String header = drained.get(0).get(0);
        assertTrue(header.startsWith("FLIGHTTRACE INCIDENT ship=7 cause=residual"), header);
        assertTrue(header.contains("worst_residual=25.000"), header);
        assertTrue(drained.get(0).stream().anyMatch(line -> line.contains("rel=0 ") && line.contains("|res|=25.0000")),
                "the triggering step is in the trace");
    }

    @Test
    void aPoseHeldWhileTheEngineReportsVelocityIsCapturedThroughItsRelease() {
        for (int i = 0; i < 10; i++) {
            step(0.0, MASS * 10.0, 0.0);
        }
        // Held: the pose does not move while the engine reports a velocity, as under its load freeze.
        for (int i = 0; i < 300; i++) {
            stepAt(5.0, 2.0, MASS * 10.0, 0.0);
        }
        for (int i = 0; i < VsFlightRecorder.AFTER + 2; i++) {
            step(2.0, MASS * 10.0, 0.0);
        }
        List<List<String>> drained = new ArrayList<>();
        recorder.drain(drained::add);
        List<String> incident = drained.stream().filter(lines -> lines.get(0).contains("INCIDENT")).findFirst()
                .orElseThrow();
        assertTrue(incident.get(0).contains("cause=held"), incident.get(0));
        assertTrue(incident.stream().filter(line -> line.contains("held=true")).count() >= 299,
                "every held step is in the trace");
        assertTrue(incident.get(incident.size() - 2).contains("held=false"), "the capture runs past the release");
    }

    @Test
    void aSummaryReportsCallbacksPerStep() {
        for (int i = 0; i < 1200; i++) {
            step(0.0, MASS * 10.0, 0.0);
        }
        List<List<String>> drained = new ArrayList<>();
        recorder.drain(drained::add);
        assertEquals(1, drained.size());
        String summary = drained.get(0).get(0);
        assertTrue(summary.contains("steps=1200 max_residual=0.0000"), summary);
        assertTrue(summary.contains("callbacks_per_step=4.00"), summary);
    }
}
