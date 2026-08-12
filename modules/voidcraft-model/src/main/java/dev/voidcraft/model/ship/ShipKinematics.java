package dev.voidcraft.model.ship;

import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * An immutable, versioned observation of one ship's physical state.
 *
 * <p>This is the only shape in which physics observations reach gameplay. It is a record of
 * records with no collection and no reference to anything mutable, so it satisfies ADR-0002's
 * immutability gate by construction rather than by inspection, and the physics thread can publish
 * one without the game thread having to copy it.
 *
 * <p><b>Units.</b> Mass is kilograms, positions and offsets are metres, linear velocity is metres
 * per second, angular velocity is radians per second about the world axes. ADR-0005 measured that
 * {@code ShipPhysicsListener.physTick}'s documented-as-milliseconds delta is in fact seconds;
 * Issue #11 owns cadence, and the adapter owns converting whatever the backend reports into the
 * units named here.
 *
 * <p><b>Staleness.</b> {@code physTickIndex} is the backend's own counter, and ADR-0002's R4 and R5
 * rules are stated against it. ADR-0002 lists it on the result frame; carrying it on the snapshot
 * instead removes a second copy that could disagree with the first.
 *
 * @param ship the incarnation this observation belongs to
 * @param frame the ship's placement, including the dimension it is in
 * @param mass the ship's mass and centre of mass
 * @param linearVelocityMetresPerSecond the body's linear velocity on world axes
 * @param angularVelocityRadiansPerSecond the body's angular velocity on world axes
 * @param physTickIndex the physics backend's tick counter when the observation was taken
 */
public record ShipKinematics(
        ShipHandle ship,
        ShipFrame frame,
        MassProperties mass,
        WorldVector linearVelocityMetresPerSecond,
        WorldVector angularVelocityRadiansPerSecond,
        long physTickIndex) {

    public ShipKinematics {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(mass, "mass");
        Objects.requireNonNull(linearVelocityMetresPerSecond, "linearVelocityMetresPerSecond");
        Objects.requireNonNull(angularVelocityRadiansPerSecond, "angularVelocityRadiansPerSecond");
        if (physTickIndex < 0L) {
            throw new IllegalArgumentException("physics tick index must not be negative, got " + physTickIndex);
        }
    }
}
