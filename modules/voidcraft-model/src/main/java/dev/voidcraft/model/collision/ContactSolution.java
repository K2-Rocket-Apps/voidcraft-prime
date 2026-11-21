package dev.voidcraft.model.collision;

import java.util.Objects;

/** The answer {@link ContactMath} gives for one contact patch: a trace, or a typed refusal (Issue #646, A3). */
public sealed interface ContactSolution permits ContactSolution.Solved, ContactSolution.Refused {

    /** Why a contact was refused. A refused contact authorizes no work. */
    enum Refusal {
        /** A body has no physics view. */
        PHYSICS_VIEW_ABSENT,
        /** Both bodies are fixed: there is no free body to move. */
        NO_FREE_BODY,
        /** A mass, restitution, work or time value is NaN or infinite. */
        NON_FINITE_INPUT,
        /** A mass is zero or negative. */
        NON_POSITIVE_MASS,
        /** A mass, speed, spin, coordinate or lever arm is above the numeric policy's bound. */
        OUT_OF_RANGE,
        /** The normal is zero or not unit length. */
        DEGENERATE_NORMAL,
        /** An inertia tensor is asymmetric, singular or not positive definite. */
        INVALID_INERTIA,
        /** The restitution is outside [0, 1]. */
        RESTITUTION_OUT_OF_RANGE,
        /** The contact step or a free body's frame version is not positive. */
        INVALID_STEP,
        /** The observation's bodies do not match the contact's. */
        OBSERVATION_INCONSISTENT,
        /** The witness's own point velocity or closing speed disagrees with its bodies. */
        WITNESS_INCONSISTENT
    }

    /** @param trace the result */
    record Solved(ContactTrace trace) implements ContactSolution {
        public Solved {
            Objects.requireNonNull(trace, "trace");
        }
    }

    /**
     * @param refusal why
     * @param detail what was wrong, for a developer
     */
    record Refused(Refusal refusal, String detail) implements ContactSolution {
        public Refused {
            Objects.requireNonNull(refusal, "refusal");
            Objects.requireNonNull(detail, "detail");
        }
    }
}
