package dev.voidcraft.domain.ewar;

import dev.voidcraft.model.ewar.EwarMath;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * One tick's electronic-warfare picture, as the systems that suffer for it read it.
 *
 * <p>The field is a value, not a cache. {@link EwarSystem#buildField} builds a new one every tick
 * out of the contributions it has just measured, so there is nothing here to invalidate and no way
 * for a stale emitter to keep jamming after it was shot off. The contribution list it is built from
 * is bounded twice over — emitters come from the registry's capability index, and the hulls they
 * are measured against come from a bounded candidate query — so the map is proportional to the work
 * the tick already did rather than to the size of the server.
 *
 * <p>Two maps, because there are two questions and they have different keys. Barrage noise is about
 * a hull: it raises the floor under everything a suite hears, so it is keyed by the hull being
 * interfered with. Targeted jamming is about a relationship: it pushes back on one seat's lock on
 * one ship, so it is keyed by that pair. Neither key names an emitter, its ship, its mode or its
 * position, which is what makes it structurally impossible for a lock, a round or a point-defense
 * mount to leak where the jamming came from.
 *
 * <p>Several sources on the same key combine through {@link EwarMath#combine}, which is
 * diminishing rather than additive: a hull surrounded by six jammers is heavily interfered with and
 * never more than completely interfered with.
 */
public final class EwarField implements InterferenceIndex {

    /** A tick on which nothing anywhere was emitting. */
    public static final EwarField EMPTY = builder(new TickStamp(0L)).build();

    private final TickStamp builtAt;
    private final Map<ShipKey, Integer> barrage;
    private final Map<LockPair, Integer> targeted;

    private EwarField(
            TickStamp builtAt, Map<ShipKey, Integer> barrage, Map<LockPair, Integer> targeted) {
        this.builtAt = builtAt;
        this.barrage = Map.copyOf(barrage);
        this.targeted = Map.copyOf(targeted);
    }

    /**
     * Starts a field for one tick.
     *
     * @param builtAt the tick being measured
     * @return an empty builder
     */
    public static Builder builder(TickStamp builtAt) {
        return new Builder(Objects.requireNonNull(builtAt, "builtAt"));
    }

    /**
     * The tick this field measured.
     *
     * <p>A field answers from the tick it was built on rather than going silent on the next one.
     * The alternative — returning zero once {@code now} moves past {@link #builtAt()} — would make
     * jamming flicker off between rebuilds on any schedule coarser than every tick, and a
     * countermeasure that stutters is a countermeasure nobody can reason about. The system replaces
     * the field wholesale each time it rebuilds, so staleness is bounded by the rebuild schedule.
     *
     * @return the tick
     */
    public TickStamp builtAt() {
        return builtAt;
    }

    @Override
    public int againstLock(ObserverId observer, ShipKey target, TickStamp now) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(now, "now");
        return targeted.getOrDefault(new LockPair(observer, target), 0);
    }

    @Override
    public int againstSuite(ShipKey observerShip, TickStamp now) {
        Objects.requireNonNull(observerShip, "observerShip");
        Objects.requireNonNull(now, "now");
        return barrage.getOrDefault(observerShip, 0);
    }

    /**
     * The coarse band one crew may honestly be told about their own suite.
     *
     * <p>Derived rather than stored, because the band is a disclosure and the permille is a
     * measurement — see {@link InterferenceBand} for why the crew never sees the second one.
     *
     * @param observerShip the hull whose suite is being interfered with
     * @param now the current tick
     * @return the band
     */
    public InterferenceBand bandAgainstSuite(ShipKey observerShip, TickStamp now) {
        return InterferenceBand.of(againstSuite(observerShip, now));
    }

    /** @return how many separate answers this field holds, across both keyings */
    public int size() {
        return barrage.size() + targeted.size();
    }

    /**
     * Accumulates one tick's contributions.
     *
     * <p>A builder rather than a constructor taking a list, because the caller measures emitter by
     * emitter and every added contribution has to be combined with what is already on its key
     * rather than replacing it. Doing that reduction here is what stops each caller inventing its
     * own way to add two jammers together.
     */
    public static final class Builder {

        private final TickStamp builtAt;
        private final Map<ShipKey, Integer> barrage = new LinkedHashMap<>();
        private final Map<LockPair, Integer> targeted = new LinkedHashMap<>();

        private Builder(TickStamp builtAt) {
            this.builtAt = builtAt;
        }

        /**
         * Adds barrage noise landing on one hull's sensor suite.
         *
         * @param observerShip the hull being interfered with
         * @param permille the landed interference, 0 to 1000
         * @return this builder
         */
        public Builder barrage(ShipKey observerShip, int permille) {
            Objects.requireNonNull(observerShip, "observerShip");
            requirePermille(permille);
            barrage.merge(observerShip, permille, EwarMath::combine);
            return this;
        }

        /**
         * Adds targeted jamming landing on one seat's lock on one ship.
         *
         * @param observer the seat holding the lock
         * @param target the ship the lock is on, which is the hull the jamming protects
         * @param permille the landed interference, 0 to 1000
         * @return this builder
         */
        public Builder targeted(ObserverId observer, ShipKey target, int permille) {
            Objects.requireNonNull(observer, "observer");
            Objects.requireNonNull(target, "target");
            requirePermille(permille);
            targeted.merge(new LockPair(observer, target), permille, EwarMath::combine);
            return this;
        }

        /**
         * Freezes the accumulated contributions into a field.
         *
         * @return the field
         */
        public EwarField build() {
            return new EwarField(builtAt, barrage, targeted);
        }

        /**
         * A contribution outside the permille range is a bug in whatever measured it, and letting
         * it through would put a number in the field that {@link EwarMath} would later refuse.
         * Checking on the way in is what keeps the refusal attached to the caller that caused it.
         */
        private static void requirePermille(int permille) {
            if (permille < 0 || permille > 1000) {
                throw new IllegalArgumentException(
                        "interference must be 0..1000 permille, got " + permille);
            }
        }
    }

    /**
     * One seat's lock on one ship: the key targeted jamming is measured against.
     *
     * @param observer the seat holding the lock
     * @param target the ship the lock is on
     */
    private record LockPair(ObserverId observer, ShipKey target) {
    }
}
