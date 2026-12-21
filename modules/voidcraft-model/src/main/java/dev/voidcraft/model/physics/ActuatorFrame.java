package dev.voidcraft.model.physics;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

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
 * @param impulse a one-time linear impulse (N s, in its force half) and angular impulse (N m s, in its torque half) on
 *     ship axes about the centre of mass, applied on the first physics step this frame is read and never again
 *     (Issue #672: a shield bubble's resistance must not repeat when the game thread is late with the next frame)
 * @param station controlling cell and independent load, or null for a frame without station demand
 */
public record ActuatorFrame(
        ShipHandle ship,
        long frameVersion,
        TickStamp sourceTick,
        ActuatorGeneration generation,
        Wrench wrench,
        Wrench impulse,
        Control station) {

    public record Control(BlockCell cell, Wrench external) {
        public Control {
            Objects.requireNonNull(cell);
            Objects.requireNonNull(external);
        }
    }

    public ActuatorFrame(ShipHandle ship, long frameVersion, TickStamp sourceTick, ActuatorGeneration generation,
            Wrench wrench, Wrench impulse) {
        this(ship, frameVersion, sourceTick, generation, wrench, impulse, null);
    }

    /** Wrap only at the read site so the bridge can inspect the entire immutable record graph. */
    public Optional<Control> control() {
        return Optional.ofNullable(station);
    }

    /** Never repeat an impulse or discard a tow when the controlling console fails. */
    public ActuatorFrame withoutControl() {
        return station == null ? this : new ActuatorFrame(ship, frameVersion, sourceTick, generation,
                station.external(), impulse);
    }

    /** A frame with no one-time impulse. */
    public ActuatorFrame(ShipHandle ship, long frameVersion, TickStamp sourceTick, ActuatorGeneration generation,
            Wrench wrench) {
        this(ship, frameVersion, sourceTick, generation, wrench, Wrench.ZERO);
    }

    public ActuatorFrame {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(sourceTick, "sourceTick");
        Objects.requireNonNull(generation, "generation");
        Objects.requireNonNull(wrench, "wrench");
        Objects.requireNonNull(impulse, "impulse");
        if (frameVersion <= 0L) {
            throw new IllegalArgumentException("frame version must be positive, got " + frameVersion);
        }
    }
}
