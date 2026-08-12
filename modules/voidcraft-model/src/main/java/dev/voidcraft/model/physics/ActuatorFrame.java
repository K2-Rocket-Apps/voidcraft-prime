package dev.voidcraft.model.physics;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * What the game thread publishes for one ship at phase P10, and the only thing the physics thread
 * is allowed to read from Voidcraft.
 *
 * <p>The fields are ADR-0002 Decision D3's: ship, epoch (inside the handle), frame version, source
 * tick, actuator generation, and the requested force in a named space. An unread frame is replaced
 * rather than queued, so the physics thread always integrates the newest instruction and there is
 * no backlog to bound.
 *
 * @param ship the incarnation this frame was computed for; a later incarnation rejects it under R3
 * @param frameVersion strictly increasing per ship; the bridge refuses a frame that breaks it
 * @param sourceTick the server tick whose committed state produced this frame
 * @param generation the actuator set the force was computed from; a stale one is rejected under R6
 * @param wrench the net force and torque on ship axes
 */
public record ActuatorFrame(
        ShipHandle ship,
        long frameVersion,
        TickStamp sourceTick,
        ActuatorGeneration generation,
        Wrench wrench) {

    public ActuatorFrame {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(sourceTick, "sourceTick");
        Objects.requireNonNull(generation, "generation");
        Objects.requireNonNull(wrench, "wrench");
        if (frameVersion <= 0L) {
            throw new IllegalArgumentException("frame version must be positive, got " + frameVersion);
        }
    }
}
