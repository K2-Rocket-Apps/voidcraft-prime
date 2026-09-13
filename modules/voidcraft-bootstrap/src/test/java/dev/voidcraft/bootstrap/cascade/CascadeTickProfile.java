package dev.voidcraft.bootstrap.cascade;

import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.Map;
import java.util.Objects;

/**
 * One instrumented pass through the cascade harness's server phases.
 *
 * <p>This is evidence data, not production telemetry. It keeps the measurement boundary outside
 * every participating subsystem while still reading the work counters those systems publish from
 * their real P4 and P6 calls.
 *
 * @param tick server tick profiled
 * @param phaseNanos elapsed wall time for each ADR-0002 server phase
 * @param compartmentGraphVisits compartment topology visits spent in P4
 * @param powerGraphVisits power topology visits spent in P4
 * @param activeAtmosphereCompartments compartments the gas solver visited in P6
 * @param activeAtmosphereConnections connections that moved gas in P6
 * @param physicsResultsAccepted previous physics-step results accepted in P1
 * @param targetPhysicsRoundTrips target frames returned with the exact P10 frame version in P1
 * @param commandToPhysicsNanos elapsed time from the held Helm command entering P3 until the fake
 *     physics step read P10's actuator frame
 * @param commandFrameAgeTicks age of P10's actuator frame at the physics read, in server ticks
 */
record CascadeTickProfile(
        TickStamp tick,
        Map<TickPhase, Long> phaseNanos,
        int compartmentGraphVisits,
        int powerGraphVisits,
        int activeAtmosphereCompartments,
        int activeAtmosphereConnections,
        int physicsResultsAccepted,
        int targetPhysicsRoundTrips,
        long commandToPhysicsNanos,
        long commandFrameAgeTicks) {

    CascadeTickProfile {
        Objects.requireNonNull(tick, "tick");
        Objects.requireNonNull(phaseNanos, "phaseNanos");
        phaseNanos = Map.copyOf(phaseNanos);
        if (phaseNanos.size() != TickPhase.values().length) {
            throw new IllegalArgumentException(
                    "every tick phase must be measured, got " + phaseNanos.keySet());
        }
        if (compartmentGraphVisits < 0
                || powerGraphVisits < 0
                || activeAtmosphereCompartments < 0
                || activeAtmosphereConnections < 0
                || physicsResultsAccepted < 0
                || targetPhysicsRoundTrips < 0
                || commandToPhysicsNanos < 0L
                || commandFrameAgeTicks < 0L) {
            throw new IllegalArgumentException("profile counters must not be negative");
        }
    }
}
