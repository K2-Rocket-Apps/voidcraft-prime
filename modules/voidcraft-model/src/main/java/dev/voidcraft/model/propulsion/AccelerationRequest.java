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
 * <p><b>Support is not a maneuver.</b> {@link #supportMetresPerSecondSquared} is the part of the
 * linear ask that only holds the hull up against gravity (the Helm's hover assist), together with
 * hover's climb-rate term, which sets how fast she rises or sinks on that support. It is force the
 * actuators have to find like any other, so it is in {@link #demandedWrench}; but it is not a
 * direction the pilot asked to go, so it is left out of {@link #maneuverForce}, which is what a
 * main engine's alignment cone judges. Without the split a ship in gravity could never use a main
 * engine at all: forward stick plus one gravity of support points 27 degrees off the bow, outside
 * a 15 degree cone, and the engines built to push her forward would sit out every forward press.
 *
 * @param linearMetresPerSecondSquared demanded linear acceleration on ship axes: the maneuver
 * @param angularRadiansPerSecondSquared demanded angular acceleration on ship axes
 * @param supportMetresPerSecondSquared linear acceleration asked for only to carry the hull's
 *     weight and set her climb rate, on ship axes; zero when no hover assist is armed
 */
public record AccelerationRequest(
        ModelVector linearMetresPerSecondSquared,
        ModelVector angularRadiansPerSecondSquared,
        ModelVector supportMetresPerSecondSquared) {

    /** No demanded motion: what an idle helm asks for. */
    public static final AccelerationRequest ZERO =
            new AccelerationRequest(ModelVector.ZERO, ModelVector.ZERO, ModelVector.ZERO);

    public AccelerationRequest {
        Objects.requireNonNull(linearMetresPerSecondSquared, "linearMetresPerSecondSquared");
        Objects.requireNonNull(angularRadiansPerSecondSquared, "angularRadiansPerSecondSquared");
        Objects.requireNonNull(supportMetresPerSecondSquared, "supportMetresPerSecondSquared");
    }

    /**
     * A request with no weight support.
     *
     * @param linearMetresPerSecondSquared demanded linear acceleration on ship axes
     * @param angularRadiansPerSecondSquared demanded angular acceleration on ship axes
     */
    public AccelerationRequest(
            ModelVector linearMetresPerSecondSquared, ModelVector angularRadiansPerSecondSquared) {
        this(linearMetresPerSecondSquared, angularRadiansPerSecondSquared, ModelVector.ZERO);
    }

    /**
     * The same request without its weight support: what is left when no actuator on the hull can
     * push against gravity, so the allocator is not asked for a force nothing aboard can give.
     *
     * @return this request with zero support
     */
    public AccelerationRequest withoutSupport() {
        return supportMetresPerSecondSquared.length() == 0.0 ? this
                : new AccelerationRequest(linearMetresPerSecondSquared, angularRadiansPerSecondSquared);
    }

    /**
     * The linear force the maneuver alone asks for, without weight support: what a main engine's
     * alignment cone is judged against.
     *
     * @param mass the tick's committed mass
     * @return the maneuver's force on ship axes
     */
    public ModelVector maneuverForce(MassProperties mass) {
        Objects.requireNonNull(mass, "mass");
        return linearMetresPerSecondSquared.scaled(mass.massKg());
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
                linearMetresPerSecondSquared.plus(supportMetresPerSecondSquared).scaled(mass.massKg()),
                momentOfInertia.times(angularRadiansPerSecondSquared));
    }

    /**
     * Whether this request demands any motion at all.
     *
     * @return true when every acceleration, support included, is zero
     */
    public boolean isZero() {
        return linearMetresPerSecondSquared.length() == 0.0
                && angularRadiansPerSecondSquared.length() == 0.0
                && supportMetresPerSecondSquared.length() == 0.0;
    }
}
