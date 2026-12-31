package dev.voidcraft.model.damage;

import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import java.util.UUID;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Exact energy accounting for a shot passing living bodies (ADR-0149).
 *
 * <p>A body is a penetrable interceptor, like one material cell: it stops energy up to its capacity (the energy that
 * would kill it, or for a stun shot the dose that would incapacitate it), and only what it does not stop goes on. So
 * a pistol shot stops in the first person it meets, and a capital beam kills an exposed crewman and still strikes the
 * hull behind him with what is left. Bodies are taken in path order; the ledger is exact:
 * {@code incoming == sum(absorbed) + remaining}.
 */
public final class BodyInterception {

    /**
     * One body on a shot's path.
     *
     * @param id an opaque identity the adapter resolves again when it applies the effect
     * @param entry where the shot meets it, as the parameter along the shot's segment, 0..1
     * @param capacity the most energy it stops, at least 1
     */
    public record Body(long id, double entry, int capacity, Optional<Contact> field) {
        public Body(long id, double entry, int capacity) {
            this(id, entry, capacity, Optional.empty());
        }

        public long reservation() {
            return field.isPresent() ? (1L << 32) + id : id;
        }

        public Body {
            if (!Double.isFinite(entry) || entry < 0.0 || entry > 1.0) {
                throw new IllegalArgumentException("entry must be in [0, 1]");
            }
            if (capacity < 1) {
                throw new IllegalArgumentException("capacity must be positive");
            }
        }
    }

    /**
     * One body's share.
     *
     * @param body the body
     * @param absorbed the energy it stopped, at least 1
     */
    public record Share(Body body, int absorbed) {
        public Share {
            Objects.requireNonNull(body, "body");
            if (absorbed < 1) {
                throw new IllegalArgumentException("a share is at least 1");
            }
        }
    }

    /**
     * What the bodies took and what went on.
     *
     * @param shares each body that stopped energy, in path order
     * @param remaining the energy that passed them all
     * @param stoppedAt the entry of the body that stopped the last of it, when one did
     */
    public record Result(List<Share> shares, int remaining, double stoppedAt) {
        public Result {
            shares = List.copyOf(shares);
            if (remaining < 0) {
                throw new IllegalArgumentException("remaining must not be negative");
            }
        }

        /** @return true when a body stopped the whole shot */
        public boolean stopped() {
            return remaining == 0 && !shares.isEmpty();
        }
    }

    /** Identity and exact entry, retained across hull planning until commit. */
    public record Contact(UUID device, WorldPoint point) {}

    private BodyInterception() {
    }

    /**
     * Distributes a shot's energy over the bodies met before a cutoff.
     *
     * @param energy the shot's energy, non-negative
     * @param bodies bodies on the path, any order
     * @param cutoff only bodies met strictly before this entry are considered (the first shield, hull or block)
     * @return the result
     */
    public static Result distribute(int energy, List<Body> bodies, double cutoff) {
        return distribute(energy, bodies, cutoff, share -> true);
    }

    /** Pay in path order. A field which has lost its lease offers no absorption. */
    public static Result distribute(int energy, List<Body> bodies, double cutoff,
            java.util.function.Predicate<Share> accept) {
        Objects.requireNonNull(accept, "accept");
        if (energy < 0) {
            throw new IllegalArgumentException("energy must not be negative");
        }
        Objects.requireNonNull(bodies, "bodies");
        List<Body> ordered = new ArrayList<>(bodies);
        ordered.sort(Comparator.comparingDouble(Body::entry).thenComparingLong(Body::id));
        List<Share> shares = new ArrayList<>();
        int remaining = energy;
        double stoppedAt = Double.NaN;
        for (Body body : ordered) {
            if (remaining <= 0 || !(body.entry() < cutoff)) {
                break;
            }
            int absorbed = Math.min(remaining, body.capacity());
            Share share = new Share(body, absorbed);
            if (!accept.test(share)) continue;
            shares.add(share);
            remaining -= absorbed;
            if (remaining == 0) {
                stoppedAt = body.entry();
            }
        }
        return new Result(shares, remaining, stoppedAt);
    }
}
