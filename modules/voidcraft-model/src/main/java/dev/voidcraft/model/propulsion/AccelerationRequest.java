package dev.voidcraft.model.propulsion;

import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;

/**
 * What a controller asks for: linear and angular acceleration on ship axes.
 *
 * <p>Acceleration rather than force, because the caller — Helm, an assist, an enemy commander —
 * reasons about how the ship should move, not about how many newtons that takes on today's mass
 * distribution. The conversion to a demanded {@link Wrench} happens in {@link #demandedWrench}
 * against the tick's committed mass and inertia, so the same request on a heavier or lopsided
 * ship demands more force and different torque without the caller knowing anything changed.
 *
 * @param linearMetresPerSecondSquared demanded linear acceleration on ship axes
 * @param angularRadiansPerSecondSquared demanded angular acceleration on ship axes
 */
public record AccelerationRequest(
        ModelVector linearMetresPerSecondSquared, ModelVector angularRadiansPerSecondSquared) {

    /** No demanded motion: what an idle helm asks for. */
    public static final AccelerationRequest ZERO =
            new AccelerationRequest(ModelVector.ZERO, ModelVector.ZERO);

    public AccelerationRequest {
        Objects.requireNonNull(linearMetresPerSecondSquared, "linearMetresPerSecondSquared");
        Objects.requireNonNull(angularRadiansPerSecondSquared, "angularRadiansPerSecondSquared");
    }

    /**
     * The wrench this request demands on a given mass distribution.
     *
     * <p>{@code F = m·a} and {@code τ = I·α}, with the tensor on model axes about the centre of
     * mass — the convention {@link dev.voidcraft.model.ship.ShipKinematics#momentOfInertia()}
     * documents and ADR-0014 records. The demand is what the allocator tries to meet; feasibility
     * and the per-actuator commands remain exact {@code r × F} physics, so an imperfect tensor
     * mis-sizes the ask, never the authority of what answers it.
     *
     * @param mass the tick's committed mass and centre of mass
     * @param momentOfInertia the tick's committed tensor, on model axes about the centre of mass
     * @return the demanded wrench about the centre of mass
     */
    public Wrench demandedWrench(MassProperties mass, InertiaTensor momentOfInertia) {
        Objects.requireNonNull(mass, "mass");
        Objects.requireNonNull(momentOfInertia, "momentOfInertia");
        return new Wrench(
                linearMetresPerSecondSquared.scaled(mass.massKg()),
                momentOfInertia.times(angularRadiansPerSecondSquared));
    }

    /**
     * Whether this request demands any motion at all.
     *
     * @return true when both accelerations are zero
     */
    public boolean isZero() {
        return linearMetresPerSecondSquared.length() == 0.0
                && angularRadiansPerSecondSquared.length() == 0.0;
    }
}
