package dev.voidcraft.model.collision;

import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Everything {@link ContactMath} computed for one contact patch (Issue #646, A3). Immutable, server-side only, and
 * never replicated: it names masses and velocities of the two bodies at one point, and nothing about the components,
 * rooms or blocks of either ship.
 *
 * <p>Units: metres, m/s, kg, N·s, joules. The normal points from B toward A. Impulses are the ideal isolated estimate,
 * {@code +J n} on A and {@code -J n} on B, equal and opposite by construction; nothing here applies them.
 *
 * @param contactStep the physics step the contact belongs to
 * @param normalBToA the unit normal, B toward A
 * @param bodyA A's terms
 * @param bodyB B's terms
 * @param relativeVelocity {@code v_A,contact - v_B,contact}, m/s
 * @param signedNormalVelocity {@code (v_A - v_B) · n}; negative while closing
 * @param motion whether the contact is closing, inside resting noise, or separating
 * @param closingSpeed {@code u}: {@code -(v_A - v_B) · n} when closing above the noise floor, else exactly zero
 * @param tangentialSlip the relative velocity's component in the contact plane, kept for later shear (C9 #676)
 * @param slipSpeed its magnitude, m/s
 * @param reducedMassKg the translational reduced mass {@code mA mB / (mA + mB)}; A's mass against a fixed B
 * @param effectiveNormalMassKg {@code m_eff} along the normal, including both lever arms
 * @param effectiveTangentialMassKg the same along the slip direction; zero when there is no slip
 * @param restitution the candidate restitution used
 * @param idealNormalImpulse {@code J_n = (1 + e) m_eff u}, N·s
 * @param ledger the joule ledger
 * @param impulseCheck the comparison with a measured impulse, when one was supplied
 */
public record ContactTrace(long contactStep, WorldVector normalBToA, Side bodyA, Side bodyB,
        WorldVector relativeVelocity, double signedNormalVelocity, Motion motion, double closingSpeed,
        WorldVector tangentialSlip, double slipSpeed, double reducedMassKg, double effectiveNormalMassKg,
        double effectiveTangentialMassKg, double restitution, double idealNormalImpulse, Ledger ledger,
        ImpulseCheck impulseCheck) {

    public ContactTrace {
        Objects.requireNonNull(normalBToA, "normalBToA");
        Objects.requireNonNull(bodyA, "bodyA");
        Objects.requireNonNull(bodyB, "bodyB");
        Objects.requireNonNull(relativeVelocity, "relativeVelocity");
        Objects.requireNonNull(motion, "motion");
        Objects.requireNonNull(tangentialSlip, "tangentialSlip");
        Objects.requireNonNull(ledger, "ledger");
        Objects.requireNonNull(impulseCheck, "impulseCheck");
    }

    /** Whether the patch is closing. */
    public enum Motion {
        /** Closing faster than the resting noise floor: {@code u > 0}. */
        CLOSING,
        /** Closing, but no faster than measured resting noise: treated as zero. */
        RESTING_NOISE,
        /** Not closing: the bodies are separating or sliding exactly in the contact plane. */
        SEPARATING
    }

    /**
     * One body's terms.
     *
     * @param kind free or fixed
     * @param frameVersion the frame version it was read under; zero for a fixed body
     * @param massKg its mass; empty when fixed
     * @param inverseMass {@code 1/m}, exactly zero when fixed
     * @param centreOfMass world centre of mass; empty when fixed (B8 #666 reads it)
     * @param leverArm {@code r}: the contact point minus the centre of mass; zero when fixed
     * @param pointVelocity {@code v + omega x r} at the contact, m/s; zero when fixed
     * @param angularCompliance {@code (r x n) · I^-1 (r x n)}, 1/kg; zero when fixed or when r is along n
     * @param idealImpulse the ideal impulse on this body, N·s
     */
    public record Side(ContactBody.Kind kind, long frameVersion, OptionalDouble massKg, double inverseMass,
            Optional<WorldPoint> centreOfMass, WorldVector leverArm, WorldVector pointVelocity,
            double angularCompliance, WorldVector idealImpulse) {
        public Side {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(massKg, "massKg");
            Objects.requireNonNull(centreOfMass, "centreOfMass");
            Objects.requireNonNull(leverArm, "leverArm");
            Objects.requireNonNull(pointVelocity, "pointVelocity");
            Objects.requireNonNull(idealImpulse, "idealImpulse");
        }
    }

    /** What the authorized work was bounded by. */
    public enum Basis {
        /** No closing speed above the noise floor: no new kinetic crash work. */
        NOT_CLOSING,
        /** No measurement was supplied: the ideal isolated normal loss. */
        IDEAL_ONLY,
        /** The measurement agrees with the ideal loss within tolerance; the smaller of the two. */
        CONSISTENT,
        /** The measurement shows less loss than the ideal model: the measured loss. */
        MEASURED_BELOW_IDEAL,
        /** The measurement shows more loss than the ideal model: the ideal loss; the excess is unattributed. */
        IDEAL_BELOW_MEASURED,
        /** The measurement shows the pair gained energy no known force supplied: nothing is authorized. */
        ENERGY_GAINED
    }

    /**
     * The physics joule ledger for one patch. Joules only: {@link MechanicalToGameEnergy} is the one way to EU.
     *
     * <p>Identities, each held within {@link ContactMath#IDENTITY_RELATIVE_TOLERANCE} of {@code priorNormalEnergy}:
     * {@code priorNormalEnergy = idealRebound + idealDissipated}; {@code authorizedDissipated <= idealDissipated}; with
     * a measurement, {@code preKinetic + externalWork = postKinetic + observedDissipated} exactly, and
     * {@code authorizedDissipated + unattributed = max(0, observedDissipated)} when energy was not gained.
     *
     * @param priorNormalEnergy {@code E_n = 1/2 m_eff u^2}, the ideal energy available along the normal; not a damage
     *     budget
     * @param idealRebound {@code e^2 E_n}, kept in motion by an isolated rebound
     * @param idealDissipated {@code (1 - e^2) E_n}, the ideal isolated normal loss
     * @param tangentialAvailable {@code 1/2 m_t s^2} in the contact plane: available for shear (C9 #676), never crush
     * @param observed the measured ledger, when supplied
     * @param basis what bounded the authorized work
     * @param authorizedDissipated the most crush work any later solver may assign to this patch, A and B together
     * @param authorizedJoules the same, floored to whole joules (toward less damage)
     * @param saturated whether the floor saturated at {@code Long.MAX_VALUE} joules
     */
    public record Ledger(double priorNormalEnergy, double idealRebound, double idealDissipated,
            double tangentialAvailable, Optional<Observed> observed, Basis basis, double authorizedDissipated,
            Joules authorizedJoules, boolean saturated) {
        public Ledger {
            Objects.requireNonNull(observed, "observed");
            Objects.requireNonNull(basis, "basis");
            Objects.requireNonNull(authorizedJoules, "authorizedJoules");
        }

        /** @return the authorized work as a budget a crush solver draws from */
        public ContactWorkBudget budget() {
            return new ContactWorkBudget(authorizedJoules);
        }
    }

    /**
     * The measured side of the ledger.
     *
     * @param preKinetic the pair's kinetic energy before, translational plus rotational, J
     * @param postKinetic after, J
     * @param externalWork known work by other forces in the window, J
     * @param observedDissipated {@code preKinetic + externalWork - postKinetic}, J; negative is energy gained
     * @param tolerance the band within which ideal and measured are said to agree, J
     * @param unattributed measured loss the ideal normal model does not explain (friction, shear, damping, other
     *     patches): reported, never authorized as crush, J
     */
    public record Observed(double preKinetic, double postKinetic, double externalWork, double observedDissipated,
            double tolerance, double unattributed) {
    }

    /** How a measured normal impulse compares with the ideal model. Report only: it never changes authorization. */
    public enum ImpulseAgreement {
        /** No impulse was measured, or nothing was closing. */
        NOT_MEASURED,
        /** The implied restitution is within [0, 1] up to the tolerance. */
        WITHIN_RESTITUTION_RANGE,
        /** The implied restitution is outside it: another patch, an external force, or a solver disagreement. */
        OUTSIDE_RESTITUTION_RANGE
    }

    /**
     * @param measuredNormalImpulse the measured impulse on A along n, N·s
     * @param impliedRestitution {@code J_measured / (m_eff u) - 1}
     * @param agreement how they compare
     */
    public record ImpulseCheck(OptionalDouble measuredNormalImpulse, OptionalDouble impliedRestitution,
            ImpulseAgreement agreement) {
        public ImpulseCheck {
            Objects.requireNonNull(measuredNormalImpulse, "measuredNormalImpulse");
            Objects.requireNonNull(impliedRestitution, "impliedRestitution");
            Objects.requireNonNull(agreement, "agreement");
        }
    }
}
