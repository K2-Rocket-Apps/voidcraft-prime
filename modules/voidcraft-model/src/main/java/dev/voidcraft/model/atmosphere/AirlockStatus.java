package dev.voidcraft.model.atmosphere;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;
import java.util.Optional;

/**
 * One airlock controller as everything downstream of the cycle reads it.
 *
 * <p>This is the record a dev inspector, a console readout, and a test all read, so it carries the
 * three things that are asked when a lock will not work: what phase it is in, why it is not
 * advancing, and what the interlock last decided about the door it is trying to move. The pressures
 * are here for the same reason {@link CompartmentAtmosphereStatus} derives its own — so that every
 * reader prints the number the decision was actually taken on rather than recomputing one that may
 * have moved since.
 *
 * <p>Both compartments and both doors are {@link Optional} because a controller in a room that is
 * not an airlock is a real, reportable state rather than an error: someone placed the block in an
 * ordinary corridor, and the honest answer is a row that says so.
 *
 * @param controller the controller component
 * @param cell where the controller block stands, in ship-local cells
 * @param phase where the cycle is
 * @param target which door the cycle is working toward
 * @param stall why it is not advancing, or {@link AirlockStall#NONE}
 * @param lock the compartment the controller serves, when it stands in one
 * @param interior the compartment on the other side of the interior door
 * @param interiorDoor the aperture joining the lock to the interior compartment
 * @param exteriorDoor the aperture joining the lock to vacuum
 * @param lockPressurePascals the lock's pressure at the moment the cycle was advanced
 * @param interiorPressurePascals the adjoining compartment's pressure, or zero when there is none
 * @param pumpedMoles gas the pump moved this tick, in moles; conserved, never created
 * @param demandWatts what the pump asked the allocator for this tick
 * @param servedWatts what the allocator delivered
 * @param ticksInPhase how long the cycle has been in this phase
 * @param interlock the last decision the interlock took for this lock
 */
public record AirlockStatus(
        ComponentKey controller,
        BlockCell cell,
        AirlockPhase phase,
        AirlockSide target,
        AirlockStall stall,
        Optional<CompartmentId> lock,
        Optional<CompartmentId> interior,
        Optional<ConnectionId> interiorDoor,
        Optional<ConnectionId> exteriorDoor,
        double lockPressurePascals,
        double interiorPressurePascals,
        double pumpedMoles,
        int demandWatts,
        int servedWatts,
        int ticksInPhase,
        PressureInterlock interlock) {

    public AirlockStatus {
        Objects.requireNonNull(controller, "controller");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(stall, "stall");
        Objects.requireNonNull(lock, "lock");
        Objects.requireNonNull(interior, "interior");
        Objects.requireNonNull(interiorDoor, "interiorDoor");
        Objects.requireNonNull(exteriorDoor, "exteriorDoor");
        Objects.requireNonNull(interlock, "interlock");
        requireFiniteNonNegative(lockPressurePascals, "lock pressure");
        requireFiniteNonNegative(interiorPressurePascals, "interior pressure");
        requireFiniteNonNegative(pumpedMoles, "pumped moles");
        if (demandWatts < 0 || servedWatts < 0) {
            throw new IllegalArgumentException("watts must not be negative");
        }
        if (servedWatts > demandWatts) {
            throw new IllegalArgumentException(
                    "served " + servedWatts + " exceeds demand " + demandWatts);
        }
        if (ticksInPhase < 0) {
            throw new IllegalArgumentException(
                    "ticks in phase must not be negative, got " + ticksInPhase);
        }
    }

    /** Whether this lock is sealed as far as its own state machine is concerned. */
    public boolean sealed() {
        return phase == AirlockPhase.IDLE;
    }

    private static void requireFiniteNonNegative(double value, String what) {
        if (!Double.isFinite(value) || value < 0.0) {
            throw new IllegalArgumentException(
                    what + " must be finite and not negative, got " + value);
        }
    }
}
