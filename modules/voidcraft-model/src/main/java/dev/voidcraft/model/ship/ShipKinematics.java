package dev.voidcraft.model.ship;

import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * An immutable, versioned observation of one ship's physical state.
 *
 * <p>This is the only shape in which physics observations reach gameplay. It is a record of
 * records with no collection and no reference to anything mutable, so it satisfies ADR-0002's
 * immutability gate by construction rather than by inspection, and the physics thread can publish
 * one without the game thread having to copy it.
 *
 * <p><b>It cannot carry a scaled ship.</b> ADR-0006 D3 refuses a ship whose scale is not exactly
 * one, and a review found that refusing it only in {@code frameOf} left the identical frame
 * reachable through {@code kinematicsOf(ship).frame()} — the rule was documentation on one method
 * rather than a property of the API. Refusing it here makes the physics view structurally unable
 * to carry one, so an adapter cannot leak it by implementing the contract to the letter.
 *
 * <p><b>Units.</b> Mass is kilograms, positions and offsets are metres, linear velocity is metres
 * per second, angular velocity is radians per second about the world axes. ADR-0005 measured that
 * {@code ShipPhysicsListener.physTick}'s documented-as-milliseconds delta is in fact seconds;
 * ADR-0011 confirmed that cadence ({@code 1/60} s, ~3 physics steps per server tick), and the
 * adapter owns converting whatever the backend reports into the units named here.
 *
 * <p><b>Two clocks, because there are two.</b> {@code physTickIndex} is the <i>backend's</i> own
 * counter, and ADR-0002's R4 and R5 rules are stated against it; it is meaningful only for
 * detecting a renumbered or replayed physics stream. {@code sourceTick} is a <i>server</i> tick and
 * is the one a gameplay consumer wants: it is the tick whose committed state produced the actuator
 * frame this observation was integrated under, so it answers "how old is what I am looking at?" in
 * the units the rest of the tick pipeline is stated in. A snapshot with only a backend counter
 * could not answer that at all, and ADR-0006's inventory row for velocity promises the adapter
 * stamps a version the engine does not supply. This is that stamp.
 *
 * <p>Every {@code ACTIVE} ship has an actuator frame published for it in phase P10 of every tick —
 * a ship with no thrust publishes a zero wrench — so {@code sourceTick} is always available and
 * always current to within one tick.
 *
 * <p><b>The inertia tensor is Issue #12's consumption of ADR-0011's measurement.</b> It is on
 * model axes and taken about the centre of mass in {@link MassProperties#centreOfMassInModel()},
 * which is the only reference point consistent with ADR-0011 D2: the engine takes a force's torque
 * about the centre of mass, and an integrator that does that divides those torques by an inertia
 * about the same point. ADR-0014 records the decision and the live experiment that would falsify
 * it. Control allocation demands {@code τ = I·α} through this field; no caller reads the tensor
 * from {@link dev.voidcraft.model.physics.PhysicsForceSnapshot} for gameplay.
 *
 * @param ship the incarnation this observation belongs to
 * @param frame the ship's placement, including the dimension it is in
 * @param mass the ship's mass and centre of mass
 * @param momentOfInertia the inertia tensor on model axes about the centre of mass, in kg·m²
 * @param linearVelocityMetresPerSecond the body's linear velocity on world axes
 * @param angularVelocityRadiansPerSecond the body's angular velocity on world axes
 * @param sourceTick the server tick whose committed state produced the actuator frame this
 *     observation was integrated under
 * @param physTickIndex the physics backend's tick counter when the observation was taken
 */
public record ShipKinematics(
        ShipHandle ship,
        ShipFrame frame,
        MassProperties mass,
        InertiaTensor momentOfInertia,
        WorldVector linearVelocityMetresPerSecond,
        WorldVector angularVelocityRadiansPerSecond,
        TickStamp sourceTick,
        long physTickIndex) {

    public ShipKinematics {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(mass, "mass");
        Objects.requireNonNull(momentOfInertia, "momentOfInertia");
        Objects.requireNonNull(linearVelocityMetresPerSecond, "linearVelocityMetresPerSecond");
        Objects.requireNonNull(angularVelocityRadiansPerSecond, "angularVelocityRadiansPerSecond");
        Objects.requireNonNull(sourceTick, "sourceTick");
        if (physTickIndex < 0L) {
            throw new IllegalArgumentException("physics tick index must not be negative, got " + physTickIndex);
        }
        if (!frame.isUnitScale()) {
            throw new IllegalArgumentException(
                    "a physics view cannot carry a ship at scale " + frame.scale()
                            + "; ADR-0006 D3 refuses a non-unit scale, and a snapshot that carried one"
                            + " would hand every consumer the scaled frame that frameOf refused");
        }
    }
}
