package dev.voidcraft.model.farhull;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * One line of the far-hull motion stream (Issue #999): where a hull the player can see but Valkyrien Skies does not
 * send is now, or that she is gone and why. A hull is named by her engine id and incarnation; the revision says which
 * shape of her is current, so a client asks for a new one only when it changed.
 */
public sealed interface FarHullEntry permits FarHullEntry.Update, FarHullEntry.Gone {

    /** Update flag: do not interpolate from the previous sample, she jumped. */
    int DISCONTINUOUS = 1;
    /** Update flag: she appeared inside visual range rather than entering it (a warp or jump arrival). */
    int ARRIVED = 2;

    /** @return the engine id */
    long id();

    /** @return the incarnation (the ship epoch's low 32 bits) */
    int incarnation();

    /** @return the current shape revision, 0 when none exists yet */
    int revision();

    /** Why a hull stopped being sent. */
    enum Reason {
        /** She is farther than her visual range, or the player left her dimension. */
        LEFT_RANGE,
        /** Her stealth field hides her from this player. */
        HIDDEN,
        /** She no longer exists. */
        RETIRED,
        /** She left in one step: a warp or a jump. */
        JUMPED
    }

    /**
     * Where she is.
     *
     * @param worldAnchor where her model anchor stands in the world
     * @param modelAnchor her ship-local model anchor (the body origin)
     * @param rotation model axes onto world axes
     * @param velocity metres a second
     * @param angularVelocity radians a second, world axes
     * @param radius her bounding sphere radius, metres
     * @param flags {@link #DISCONTINUOUS} and {@link #ARRIVED}
     */
    record Update(long id, int incarnation, int revision, WorldPoint worldAnchor, ModelPoint modelAnchor,
            Rotation rotation, WorldVector velocity, WorldVector angularVelocity, float radius, int flags)
            implements FarHullEntry {

        public Update {
            Objects.requireNonNull(worldAnchor, "worldAnchor");
            Objects.requireNonNull(modelAnchor, "modelAnchor");
            Objects.requireNonNull(rotation, "rotation");
            Objects.requireNonNull(velocity, "velocity");
            Objects.requireNonNull(angularVelocity, "angularVelocity");
            if (!(radius >= 0) || !Float.isFinite(radius)) {
                throw new IllegalArgumentException("radius must be finite and not negative");
            }
            if ((flags & ~(DISCONTINUOUS | ARRIVED)) != 0) {
                throw new IllegalArgumentException("unknown flags");
            }
        }

        public boolean discontinuous() {
            return (flags & DISCONTINUOUS) != 0;
        }

        public boolean arrived() {
            return (flags & ARRIVED) != 0;
        }
    }

    /**
     * She is no longer sent.
     *
     * @param reason why
     */
    record Gone(long id, int incarnation, int revision, Reason reason) implements FarHullEntry {

        public Gone {
            Objects.requireNonNull(reason, "reason");
        }
    }
}
