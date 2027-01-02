package dev.voidcraft.model.personal;

import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import java.util.Optional;

/**
 * How one handheld shot resolved, for presentation and for the shooter (ADR-0149). Every field is the server's
 * committed answer; a client draws it and decides nothing.
 *
 * @param request the shot
 * @param end what stopped it
 * @param endpoint where the beam ends, world space
 * @param bodies how many bodies took a share
 * @param shipEngineId the struck ship's engine id, when a ship field or hull stopped it
 * @param submitted whether a damage request was queued against that ship
 */
public record PersonalShotOutcome(
        PersonalShotRequest request,
        End end,
        WorldPoint endpoint,
        int bodies,
        Optional<Long> shipEngineId,
        boolean submitted,
        Optional<WorldPoint> firstBody,
        int continuationEu) {

    public PersonalShotOutcome(PersonalShotRequest request, End end, WorldPoint endpoint, int bodies,
            Optional<Long> shipEngineId, boolean submitted, Optional<WorldPoint> firstBody) {
        this(request, end, endpoint, bodies, shipEngineId, submitted, firstBody, 0);
    }

    public PersonalShotOutcome(PersonalShotRequest request, End end, WorldPoint endpoint, int bodies,
            Optional<Long> shipEngineId, boolean submitted) {
        this(request, end, endpoint, bodies, shipEngineId, submitted, Optional.empty());
    }

    /** What stopped a handheld shot. */
    public enum End {
        /** Nothing, to the end of its reach. */
        MISS(0),
        /** Living bodies took all of it. */
        PERSONNEL(1),
        /** A ship's charged shield face. */
        SHIELD(2),
        /** A ship's block (the damage pipeline then decides polarization, breach fields and materials). */
        HULL(3),
        /** An ordinary world block. */
        TERRAIN(4);

        private final int wireCode;

        End(int wireCode) {
            this.wireCode = wireCode;
        }

        /** @return the stable wire code */
        public int wireCode() {
            return wireCode;
        }

        /**
         * @param code a stable code
         * @return the end, {@link #MISS} for an unknown one
         */
        public static End fromWireCode(int code) {
            for (End end : values()) {
                if (end.wireCode == code) {
                    return end;
                }
            }
            return MISS;
        }
    }

    public PersonalShotOutcome {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(end, "end");
        Objects.requireNonNull(endpoint, "endpoint");
        Objects.requireNonNull(firstBody, "firstBody");
        Objects.requireNonNull(shipEngineId, "shipEngineId");
        if (continuationEu < 0 || continuationEu > request.shot().energyEu()) {
            throw new IllegalArgumentException("Invalid remaining shot energy");
        }
        if (bodies < 0) {
            throw new IllegalArgumentException("bodies must not be negative");
        }
    }

    /** @return true when the shot met something (anything but a miss) */
    public boolean hit() {
        return end != End.MISS;
    }
}
