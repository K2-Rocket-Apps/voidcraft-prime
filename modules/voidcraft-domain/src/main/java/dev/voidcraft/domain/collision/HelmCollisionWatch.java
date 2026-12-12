package dev.voidcraft.domain.collision;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Issue #685 (E3): each Helm's collision warning, computed at most once a tick per ship and only for ships whose
 * Helm a readout is being built for (so the cost follows seated Helms, not every hull). The contacts are only those
 * her crew's sensors disclose, the nearest {@link CollisionWarning#MAX_CONTACTS}; the ground is a probe of at most
 * {@link CollisionWarning#MAX_SAMPLES} cells along her velocity, which loads nothing and reports unloaded ground as
 * no data. Game thread only.
 */
public final class HelmCollisionWatch {

    /** How far the ground probe reaches at most, metres. */
    public static final double MAX_PROBE_METRES = 256;

    /**
     * Where she is and how she moves.
     *
     * @param dimension her dimension
     * @param position her centre
     * @param velocity her velocity
     * @param radius her bounding radius
     */
    public record Own(DimensionKey dimension, WorldPoint position, WorldVector velocity, double radius) {
        public Own {
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(position, "position");
            Objects.requireNonNull(velocity, "velocity");
            if (!(radius >= 0) || !Double.isFinite(radius)) {
                throw new IllegalArgumentException("radius must be finite and not negative");
            }
        }
    }

    /** The ground along a line, sampled without loading anything. */
    @FunctionalInterface
    public interface TerrainProbe {

        /**
         * @param dimension the dimension
         * @param from where the line starts
         * @param direction its unit direction
         * @param length how far it reaches, metres
         * @param samples how many evenly spaced samples, at most {@link CollisionWarning#MAX_SAMPLES}
         * @return the samples, nearest first, stopping at the first solid or unloaded one
         */
        List<CollisionWarning.Sample> probe(DimensionKey dimension, WorldPoint from, WorldVector direction,
                double length, int samples);
    }

    private record Cached(long tick, Optional<CollisionWarning.Result> result) { }

    private final java.util.function.Function<ShipKey, Optional<Own>> own;
    private final java.util.function.Function<ShipKey, List<CollisionWarning.Contact>> contacts;
    private final TerrainProbe terrain;
    private final Map<ShipKey, Cached> cache = new HashMap<>();
    private long assessed;

    /**
     * @param own each ship's own state, empty when unknown
     * @param contacts the contacts her crew's sensors disclose
     * @param terrain the ground probe
     */
    public HelmCollisionWatch(java.util.function.Function<ShipKey, Optional<Own>> own,
            java.util.function.Function<ShipKey, List<CollisionWarning.Contact>> contacts, TerrainProbe terrain) {
        this.own = Objects.requireNonNull(own, "own");
        this.contacts = Objects.requireNonNull(contacts, "contacts");
        this.terrain = Objects.requireNonNull(terrain, "terrain");
    }

    /**
     * @param ship a ship whose Helm is being answered
     * @param tick the server tick
     * @return her warning, empty when her own state is unknown
     */
    public Optional<CollisionWarning.Result> of(ShipKey ship, long tick) {
        Cached cached = cache.get(ship);
        if (cached != null && cached.tick() == tick) {
            return cached.result();
        }
        if (cache.size() > 256) {
            cache.values().removeIf(entry -> entry.tick() != tick);
        }
        Optional<CollisionWarning.Result> result = own.apply(ship).map(state -> assess(ship, state));
        cache.put(ship, new Cached(tick, result));
        return result;
    }

    /** @return how many warnings were computed, for {@code collision stats} */
    public long assessed() {
        return assessed;
    }

    private CollisionWarning.Result assess(ShipKey ship, Own state) {
        assessed++;
        List<CollisionWarning.Contact> held = new ArrayList<>(contacts.apply(ship));
        if (held.size() > CollisionWarning.MAX_CONTACTS) {
            held.sort(Comparator.comparingDouble(contact -> contact.position().distanceTo(state.position())));
            held = held.subList(0, CollisionWarning.MAX_CONTACTS);
        }
        List<CollisionWarning.Sample> probe = List.of();
        double speed = state.velocity().length();
        if (speed >= CollisionWarning.MIN_CLOSING_SPEED) {
            WorldVector direction = state.velocity().scaled(1 / speed);
            double length = Math.min(MAX_PROBE_METRES, speed * CollisionWarning.HORIZON_SECONDS);
            probe = terrain.probe(state.dimension(), state.position().plus(direction.scaled(state.radius())),
                    direction, length, CollisionWarning.MAX_SAMPLES);
            if (probe.size() > CollisionWarning.MAX_SAMPLES) {
                probe = probe.subList(0, CollisionWarning.MAX_SAMPLES);
            }
        }
        return CollisionWarning.assess(state.position(), state.velocity(), state.radius(), held, probe);
    }
}
