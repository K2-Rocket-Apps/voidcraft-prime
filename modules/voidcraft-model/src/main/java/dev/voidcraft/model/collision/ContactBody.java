package dev.voidcraft.model.collision;

import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * One side of a contact as {@link ContactMath} reads it (Issue #646, A3).
 *
 * <p>The records here only refuse {@code null}. Every other check (finite, positive and bounded mass, a symmetric
 * positive-definite tensor, bounded speeds) is the kernel's, so that bad data comes back as a typed
 * {@link ContactSolution.Refused} rather than an exception thrown wherever the value happened to be built.
 */
public sealed interface ContactBody permits ContactBody.Free, ContactBody.Fixed, ContactBody.Absent {

    /** Which kind of body this is. */
    enum Kind { FREE, FIXED, ABSENT }

    /** @return the kind */
    Kind kind();

    /**
     * A free rigid body.
     *
     * <p><b>Conventions.</b> {@code centreOfMass}, both velocities and the contact point are on world axes in metres,
     * m/s and rad/s. {@code inertiaInModel} is ShipKinematics' tensor: about the centre of mass, on the ship's
     * <b>model</b> axes, row-major. {@code axes} rotates model axes onto world axes. The kernel never builds a
     * world-space tensor: it takes every lever-arm product in model space, {@code (R^T c) · I_model^-1 (R^T c)}, which
     * equals {@code c · I_world^-1 c} for {@code I_world = R I_model R^T}.
     *
     * @param massKg mass in kilograms
     * @param centreOfMass the centre of mass in world space
     * @param linearVelocity the centre of mass velocity, world axes, m/s
     * @param angularVelocity world axes, rad/s
     * @param axes the rotation from model axes onto world axes
     * @param inertiaInModel kg·m², about the centre of mass, model axes
     * @param frameVersion the reference transform version the sample was taken under
     */
    record Free(double massKg, WorldPoint centreOfMass, WorldVector linearVelocity, WorldVector angularVelocity,
            Rotation axes, InertiaTensor inertiaInModel, long frameVersion) implements ContactBody {
        public Free {
            Objects.requireNonNull(centreOfMass, "centreOfMass");
            Objects.requireNonNull(linearVelocity, "linearVelocity");
            Objects.requireNonNull(angularVelocity, "angularVelocity");
            Objects.requireNonNull(axes, "axes");
            Objects.requireNonNull(inertiaInModel, "inertiaInModel");
        }

        @Override public Kind kind() { return Kind.FREE; }

        /**
         * The body as one physics observation describes it, placed by that observation's own frame.
         *
         * @param kinematics the observation
         * @param frameVersion its frame version
         * @return the body
         */
        public static ContactBody of(ShipKinematics kinematics, long frameVersion) {
            Objects.requireNonNull(kinematics, "kinematics");
            return of(kinematics, kinematics.frame(), frameVersion);
        }

        /**
         * The body with the observation's velocities, mass and tensor, placed by another frame of the same ship (the
         * witness's frame at the instant of first contact). A scaled placement is {@link Absent}: ADR-0006 D3.
         *
         * @param kinematics the observation
         * @param placement where the body was at the contact
         * @param frameVersion the frame version
         * @return the body, or {@link Absent}
         */
        public static ContactBody of(ShipKinematics kinematics, ShipFrame placement, long frameVersion) {
            Objects.requireNonNull(kinematics, "kinematics");
            Objects.requireNonNull(placement, "placement");
            if (!placement.isUnitScale()) {
                return new Absent("placement has scale " + placement.scale());
            }
            return new Free(kinematics.mass().massKg(), placement.toWorld(kinematics.mass().centreOfMassInModel()),
                    kinematics.linearVelocityMetresPerSecond(), kinematics.angularVelocityRadiansPerSecond(),
                    placement.rotation(), kinematics.momentOfInertia(), frameVersion);
        }
    }

    /**
     * Stationary terrain or a body held static by the engine: inverse mass and inverse inertia are exactly zero and its
     * velocity is zero. It is never modelled as a very heavy ship.
     */
    record Fixed() implements ContactBody {
        @Override public Kind kind() { return Kind.FIXED; }
    }

    /**
     * No physics view: the body is unknown, not at rest. Any contact with one is refused.
     *
     * @param why what was missing
     */
    record Absent(String why) implements ContactBody {
        public Absent {
            Objects.requireNonNull(why, "why");
        }

        @Override public Kind kind() { return Kind.ABSENT; }
    }
}
