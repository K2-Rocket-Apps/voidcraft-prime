package dev.voidcraft.model.physics;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKinematics;
import java.util.Objects;

/**
 * What the physics thread publishes back, and the only thing phase P1 drains.
 *
 * <p>It echoes the identity fields of the {@link ActuatorFrame} it was produced under so that
 * ADR-0002's rejection rules R3 through R6 have something to test against, and carries the
 * kinematic snapshot the game thread is allowed to use for the rest of the tick.
 *
 * @param ship the incarnation the observation belongs to
 * @param frameVersion the actuator frame version that was in effect
 * @param generation the actuator set that was in effect
 * @param kinematics the observation; its handle must match {@code ship}
 */
public record PhysicsResultFrame(
        ShipHandle ship,
        long frameVersion,
        ActuatorGeneration generation,
        ShipKinematics kinematics) {

    public PhysicsResultFrame {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(generation, "generation");
        Objects.requireNonNull(kinematics, "kinematics");
        if (frameVersion <= 0L) {
            throw new IllegalArgumentException("frame version must be positive, got " + frameVersion);
        }
        if (!ship.equals(kinematics.ship())) {
            throw new IllegalArgumentException(
                    "result frame for " + ship + " carries kinematics for " + kinematics.ship());
        }
    }

    /**
     * The physics backend's tick counter when the observation was taken.
     *
     * <p>Read from the snapshot rather than stored again, so the frame and its payload cannot
     * disagree about when it happened. ADR-0002's rules R4 and R5 are stated against this number.
     *
     * @return the backend's tick index
     */
    public long physTickIndex() {
        return kinematics.physTickIndex();
    }
}
