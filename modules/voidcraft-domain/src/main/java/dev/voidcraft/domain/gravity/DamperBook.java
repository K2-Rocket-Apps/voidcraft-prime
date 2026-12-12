package dev.voidcraft.domain.gravity;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.gravity.DamperRatings;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Every gravity generator's damper headroom (Issue #682, ADR-0079 Amendment 2), and the one place a collision pulse
 * is put against it.
 *
 * <p>Coverage follows the existing assignment: the damper that serves a point is the generator whose field holds it,
 * the nearest when several do ({@link ArtificialGravity#sourceAt}). Capacities do not add; the best placed one wins,
 * exactly as one generator holds a player.
 *
 * <p>Headroom is the only state. It is recovered lazily, when it is read, from the server tick it was last written
 * at, so nothing here runs per tick. It is not persisted: a restart gives every damper full headroom, deliberately,
 * because a pulse is over in a fraction of a second and a server down for longer than a recovery would have refilled
 * it anyway.
 *
 * <p>Server thread only.
 */
public final class DamperBook {

    /** Server ticks a second. */
    public static final int TICKS_PER_SECOND = 20;
    /** The most generators one ship's view lists. */
    public static final int MAX_VIEWED = ArtificialGravity.MAX_GENERATORS_CONSIDERED;

    /** How the network answers a damper's power transient. */
    @FunctionalInterface
    public interface TransientPort {

        /** Every transient served in full; for fixtures with no power simulation. */
        TransientPort ALWAYS = (ship, generator, joules) -> 1.0;

        /**
         * @param ship the generator's ship
         * @param generator the generator
         * @param joules the transient the pulse asks for, at least 0
         * @return the fraction of it served, 0 to 1
         */
        double serve(ShipKey ship, ComponentKey generator, long joules);

        /**
         * The production answer while the transient has no storage draw of its own: a network serves a damper's
         * transient in the same proportion it serves the generator's continuous load, so a starved network gives a
         * starved damper.
         *
         * @param power the generator's power port
         * @return the port
         */
        static TransientPort proportionalTo(GravityPowerPort power) {
            Objects.requireNonNull(power, "power");
            return (ship, generator, joules) -> joules <= 0 ? 1.0 : power.servedFraction(ship, generator);
        }
    }

    private final ComponentRegistry components;
    private final GravityPowerPort power;
    private final ArtificialGravity gravity;
    private final Supplier<DamperRatings> ratings;
    private final TransientPort transients;
    private final Map<ComponentKey, Headroom> headroom = new HashMap<>();
    private long pulses;
    private long saturated;

    /**
     * @param components the authoritative component index
     * @param power the generators' power
     * @param ratings the configured ratings, read at each use so a reload applies
     * @param transients how the network answers a pulse's transient
     */
    public DamperBook(ComponentRegistry components, GravityPowerPort power, Supplier<DamperRatings> ratings,
            TransientPort transients) {
        this.components = Objects.requireNonNull(components, "components");
        this.power = Objects.requireNonNull(power, "power");
        this.ratings = Objects.requireNonNull(ratings, "ratings");
        this.transients = Objects.requireNonNull(transients, "transients");
        this.gravity = new ArtificialGravity(components, power);
    }

    /**
     * A generator's damper capacity as its hardware stands.
     *
     * @param ship its ship
     * @param generator its component
     * @return its capacity; {@link DamperCapacity#NONE} out of service
     */
    public DamperCapacity capacity(ShipKey ship, ComponentRecord generator) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(generator, "generator");
        if (GravityGeneratorTypes.tuningOf(generator).isEmpty() || !ArtificialGravity.inService(generator)) {
            return DamperCapacity.NONE;
        }
        return DamperCapacity.of(generator.grade(), power.servedFraction(ship, generator.key()), generator.health(),
                ratings.get());
    }

    /**
     * Which damper serves a ship-local point: the generator whose field holds it.
     *
     * @param ship the ship
     * @param point the point, ship-local
     * @return the generator, empty when no field holds the point
     */
    public Optional<ComponentKey> servingAt(ShipKey ship, ModelPoint point) {
        return gravity.sourceAt(Objects.requireNonNull(ship, "ship"), Objects.requireNonNull(point, "point"));
    }

    /**
     * Puts one pulse against the damper serving a ship-local point.
     *
     * @param ship the ship
     * @param point where the crew member stands, ship-local
     * @param pulse the pulse's velocity change, m/s
     * @param peak its peak acceleration, m/s^2
     * @param tick the server tick
     * @return what the crew there feel, and which damper took the rest
     */
    public Outcome pulse(ShipKey ship, ModelPoint point, double pulse, double peak, long tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(point, "point");
        pulses++;
        Optional<ComponentKey> source = gravity.sourceAt(ship, point);
        Optional<ComponentRecord> generator = source.flatMap(key -> components.get(key, ship).value());
        if (generator.isEmpty()) {
            saturated++;
            return new Outcome(Optional.empty(), DamperCapacity.NONE,
                    new DamperCapacity.Absorption(0.0, pulse, peak, 0.0));
        }
        DamperCapacity capacity = capacity(ship, generator.get());
        double left = headroomAt(generator.get().key(), capacity, tick);
        double ask = Math.min(pulse, left);
        long joules = Math.round(ask * ratings.get().transientJoulesPerMetrePerSecond());
        double served = transients.serve(ship, generator.get().key(), joules);
        DamperCapacity.Absorption absorption = capacity.absorb(pulse, peak, left, served);
        headroom.put(generator.get().key(), new Headroom(absorption.headroomAfter(), tick));
        if (!absorption.none()) {
            saturated++;
        }
        return new Outcome(source, capacity, absorption);
    }

    /**
     * Every generator of a ship, as Engineering and the inspector read it.
     *
     * @param ship the ship
     * @param tick the server tick
     * @return at most {@value #MAX_VIEWED} rows
     */
    public List<View> view(ShipKey ship, long tick) {
        Objects.requireNonNull(ship, "ship");
        List<View> rows = new ArrayList<>();
        for (ComponentRecord generator : components.byCapability(ship, GravityGeneratorTypes.GENERATOR_CAPABILITY)) {
            if (rows.size() >= MAX_VIEWED) {
                break;
            }
            DamperCapacity capacity = capacity(ship, generator);
            rows.add(new View(generator.key(), capacity, headroomAt(generator.key(), capacity, tick),
                    power.servedFraction(ship, generator.key()), DamperCapacity.healthFraction(generator.health())));
        }
        return List.copyOf(rows);
    }

    /** @return pulses put against a damper since start */
    public long pulses() {
        return pulses;
    }

    /** @return pulses some of which reached the crew since start */
    public long saturated() {
        return saturated;
    }

    /** Forgets a ship's dampers, when she is unloaded or removed. */
    public void forget(ShipKey ship) {
        for (ComponentRecord generator : components.byCapability(ship, GravityGeneratorTypes.GENERATOR_CAPABILITY)) {
            headroom.remove(generator.key());
        }
    }

    /** Forgets every damper. */
    public void clear() {
        headroom.clear();
    }

    private double headroomAt(ComponentKey key, DamperCapacity capacity, long tick) {
        Headroom stored = headroom.get(key);
        if (stored == null) {
            return capacity.pulse();
        }
        double seconds = Math.max(0L, tick - stored.tick()) / (double) TICKS_PER_SECOND;
        double now = capacity.recover(Math.min(stored.metresPerSecond(), capacity.pulse()), seconds,
                ratings.get().recoveryPermillePerSecond());
        if (now >= capacity.pulse()) {
            headroom.remove(key);
        }
        return now;
    }

    private record Headroom(double metresPerSecond, long tick) {
    }

    /**
     * One pulse's outcome at one point.
     *
     * @param generator the damper that served the point, empty when none did
     * @param capacity its capacity when the pulse came
     * @param absorption what it took and what the crew felt
     */
    public record Outcome(Optional<ComponentKey> generator, DamperCapacity capacity,
            DamperCapacity.Absorption absorption) {
    }

    /**
     * One generator's damper, for Engineering and the inspector.
     *
     * @param generator its component
     * @param capacity its capacity now
     * @param headroom its headroom now, m/s
     * @param served the fraction of its demand served
     * @param health its health fraction
     */
    public record View(ComponentKey generator, DamperCapacity capacity, double headroom, double served,
            double health) {

        /** @return the line the inspector prints */
        public String line() {
            return String.format(java.util.Locale.ROOT,
                    "damper %s: %.1f m/s^2, headroom %.1f/%.1f m/s, served %.0f%%, health %.0f%%", generator,
                    capacity.acceleration(), headroom, capacity.pulse(), served * 100.0, health * 100.0);
        }
    }
}
