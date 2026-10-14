package dev.voidcraft.client.seat;

import java.util.List;
import java.util.Objects;
import java.util.OptionalLong;

/**
 * Which contact a seated pilot means by "the one in my reticle" (ADR-0126 D6): of the contacts the seat's own
 * report places, the one nearest the line of sight, inside {@link #CONE_DEGREES}. A contact with a believed position
 * inside the cone always wins over one known only by a bearing sector: a sector's candidate is drawn at the look itself
 * whenever the reticle is inside it, so by angle alone a wide sector would take every designation in its arc, even
 * with a placed contact squarely under the reticle.
 *
 * <p>This only chooses which token to ask the server to designate; the server still decides whether that seat may.
 * Contacts are given as the believed directions the seat's own disclosed knowledge places them in, so the pick is
 * never better informed than the seat.
 */
public final class ReticlePicker {

    /** How far off the line of sight a contact may be and still be picked. */
    public static final double CONE_DEGREES = 25.0;

    private ReticlePicker() {
    }

    /**
     * One contact: its token and the direction to it from the eye.
     *
     * @param token the seat's own token for it
     * @param x direction x
     * @param y direction y
     * @param z direction z
     * @param placed true for the direction to a believed position, false for a bearing-only contact's nearest bearing
     */
    public record Candidate(long token, double x, double y, double z, boolean placed) {

        /**
         * A contact with a believed position.
         *
         * @param token the seat's own token for it
         * @param x direction x
         * @param y direction y
         * @param z direction z
         */
        public Candidate(long token, double x, double y, double z) {
            this(token, x, y, z, true);
        }
    }

    /**
     * @param lookX the line of sight, x
     * @param lookY the line of sight, y
     * @param lookZ the line of sight, z
     * @param candidates every placed contact
     * @return the token nearest the line of sight inside the cone, empty when none is
     */
    public static OptionalLong nearest(double lookX, double lookY, double lookZ, List<Candidate> candidates) {
        Objects.requireNonNull(candidates, "candidates");
        double lookLength = Math.sqrt(lookX * lookX + lookY * lookY + lookZ * lookZ);
        if (lookLength == 0.0 || !Double.isFinite(lookLength)) {
            return OptionalLong.empty();
        }
        OptionalLong placed = nearest(lookX, lookY, lookZ, lookLength, candidates, true);
        return placed.isPresent() ? placed : nearest(lookX, lookY, lookZ, lookLength, candidates, false);
    }

    private static OptionalLong nearest(double lookX, double lookY, double lookZ, double lookLength,
            List<Candidate> candidates, boolean placed) {
        double cosLimit = Math.cos(Math.toRadians(CONE_DEGREES));
        double best = cosLimit;
        OptionalLong chosen = OptionalLong.empty();
        for (Candidate candidate : candidates) {
            if (candidate.placed() != placed) {
                continue;
            }
            double length = Math.sqrt(candidate.x() * candidate.x() + candidate.y() * candidate.y()
                    + candidate.z() * candidate.z());
            if (length == 0.0 || !Double.isFinite(length)) {
                continue;
            }
            double dot = lookX * candidate.x() + lookY * candidate.y() + lookZ * candidate.z();
            double cos = dot / (lookLength * length);
            if (cos > best || (cos == best && chosen.isEmpty())) {
                best = cos;
                chosen = OptionalLong.of(candidate.token());
            }
        }
        return chosen;
    }
}
