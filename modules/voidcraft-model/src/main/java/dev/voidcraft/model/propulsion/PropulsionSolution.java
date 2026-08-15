package dev.voidcraft.model.propulsion;

import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * One ship's committed propulsion answer for one tick: what was asked, what is possible, and why.
 *
 * <p>This is the diagnostics payload the issue requires — requested versus achievable wrench and
 * each actuator's contribution — retained per ship so an inspector can answer "why did the ship
 * not turn?" after the tick that failed to turn it. It also carries what phase P10 publishes: the
 * achieved wrench, under the generation the actuator set had when it was solved, so a physics
 * result produced against a stale set is rejectable under ADR-0002 R6.
 *
 * @param ship the incarnation this was solved for
 * @param tick the tick whose committed state produced it
 * @param request the demanded accelerations
 * @param demand the wrench those accelerations require on this tick's mass and inertia
 * @param feasibility who was allowed to answer, and why the rest were not
 * @param allocation the commands, achieved wrench, residual, and outcome
 * @param generation the actuator-set generation the solution was computed from
 */
public record PropulsionSolution(
        ShipHandle ship,
        TickStamp tick,
        AccelerationRequest request,
        Wrench demand,
        ActuatorFeasibility feasibility,
        AllocationResult allocation,
        ActuatorGeneration generation) {

    public PropulsionSolution {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(demand, "demand");
        Objects.requireNonNull(feasibility, "feasibility");
        Objects.requireNonNull(allocation, "allocation");
        Objects.requireNonNull(generation, "generation");
    }
}
