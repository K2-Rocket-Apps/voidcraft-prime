package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * What the server actually knows about one ship.
 *
 * <p>This is the object the confidentiality boundary exists to contain. It lives in
 * {@code voidcraft-domain}, and ADR-0002's module graph gives {@code voidcraft-contract} — where
 * the projection and the wire codec live — no edge to {@code voidcraft-domain}. So the serialiser
 * cannot name this type. Not "must not": cannot. The compile classpath does not contain it.
 *
 * <p>Nothing here is ever copied into a contact record either. {@link TruthReduction} converts
 * truth into the reduced values a tier grants, and the ledger stores only those, so even an
 * observer's own server-side store holds no number they have not earned.
 *
 * @param ship the ship this describes
 * @param position the actual world position
 * @param velocity the actual world velocity, metres per second
 * @param sizeMetres the actual largest hull dimension, positive
 * @param scalars exact single-number truth per field, with the scale each is bucketed against
 * @param vectors exact three-component truth per field, in the unit that field defines
 */
public record ShipTruth(
        ShipKey ship,
        WorldPoint position,
        WorldVector velocity,
        double sizeMetres,
        Map<KnowledgeField, List<TruthScalar>> scalars,
        Map<KnowledgeField, List<TruthVector>> vectors) {

    /**
     * One exact number the server holds, and the scale a coarse or banded disclosure buckets it
     * against.
     *
     * <p>The scale travels with the value because bucketing without one is either a magic constant
     * or a leak: dividing a shield charge by a hard-coded maximum discloses that maximum, and
     * guessing one makes every band meaningless.
     *
     * @param value the exact value, non-negative
     * @param scaleMaximum the top of the scale it is bucketed against, positive
     * @param face the face of a physical region charge, absent for ordinary scalars
     * @param mount the firing family for a physical mount, absent for a generic class
     */
    public record TruthScalar(long value, long scaleMaximum, java.util.Optional<ShieldRegion> face,
            java.util.Optional<dev.voidcraft.model.weapon.WeaponKind> mount) {
        public TruthScalar(long value, long scaleMaximum, java.util.Optional<ShieldRegion> face) {
            this(value, scaleMaximum, face, java.util.Optional.empty());
        }
        public TruthScalar(long value, long scaleMaximum) {
            this(value, scaleMaximum, java.util.Optional.empty());
        }

        public TruthScalar {
            Objects.requireNonNull(mount, "mount");
            Objects.requireNonNull(face, "face");
            if (face.isPresent() && (scaleMaximum != 1000 || value > 1000)) {
                throw new IllegalArgumentException("invalid shield charge");
            }
            if (value < 0L) {
                throw new IllegalArgumentException("truth scalar must not be negative, got " + value);
            }
            if (scaleMaximum < 1L) {
                throw new IllegalArgumentException(
                        "scale maximum must be positive, got " + scaleMaximum);
            }
        }
    }

    /**
     * One exact three-component value the server holds, in the unit its field defines.
     *
     * @param x the east component
     * @param y the up component
     * @param z the south component
     * @param tube whether this subsystem cell is a physical torpedo tube
     */
    public record TruthVector(long x, long y, long z, boolean tube) {
        public TruthVector(long x, long y, long z) {
            this(x, y, z, false);
        }
    }

    public ShipTruth {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(velocity, "velocity");
        Objects.requireNonNull(scalars, "scalars");
        Objects.requireNonNull(vectors, "vectors");
        if (!Double.isFinite(sizeMetres) || sizeMetres <= 0.0) {
            throw new IllegalArgumentException("size must be finite and positive, got " + sizeMetres);
        }
        scalars = copy(scalars);
        vectors = copy(vectors);
        for (KnowledgeField field : scalars.keySet()) {
            if (vectors.containsKey(field)) {
                throw new IllegalArgumentException(
                        field + " cannot be both a scalar and a vector truth");
            }
        }
    }

    private static <T> Map<KnowledgeField, List<T>> copy(Map<KnowledgeField, List<T>> source) {
        EnumMap<KnowledgeField, List<T>> copy = new EnumMap<>(KnowledgeField.class);
        source.forEach((field, values) -> {
            Objects.requireNonNull(field, "field");
            copy.put(field, List.copyOf(Objects.requireNonNull(values, "values")));
        });
        return Map.copyOf(copy);
    }

    /**
     * A builder, because a ship's truth is assembled field by field from several subsystems.
     *
     * @param ship the ship
     * @param position the actual position
     * @param velocity the actual velocity
     * @param sizeMetres the actual size
     * @return a builder
     */
    public static Builder of(
            ShipKey ship, WorldPoint position, WorldVector velocity, double sizeMetres) {
        return new Builder(ship, position, velocity, sizeMetres);
    }

    /** Assembles a {@link ShipTruth}. */
    public static final class Builder {

        private final ShipKey ship;
        private final WorldPoint position;
        private final WorldVector velocity;
        private final double sizeMetres;
        private final Map<KnowledgeField, List<TruthScalar>> scalars =
                new EnumMap<>(KnowledgeField.class);
        private final Map<KnowledgeField, List<TruthVector>> vectors =
                new EnumMap<>(KnowledgeField.class);

        private Builder(ShipKey ship, WorldPoint position, WorldVector velocity, double sizeMetres) {
            this.ship = ship;
            this.position = position;
            this.velocity = velocity;
            this.sizeMetres = sizeMetres;
        }

        /**
         * Records one exact number.
         *
         * @param field the datum
         * @param value the exact value
         * @param scaleMaximum the scale coarse disclosures bucket it against
         * @return this builder
         */
        public Builder scalar(KnowledgeField field, long value, long scaleMaximum) {
            scalars.computeIfAbsent(field, key -> new ArrayList<>())
                    .add(new TruthScalar(value, scaleMaximum));
            return this;
        }

        Builder mountClass(long value, long scale, java.util.Optional<dev.voidcraft.model.weapon.WeaponKind> family) {
            scalars.computeIfAbsent(KnowledgeField.WEAPON_CLASS, key -> new ArrayList<>())
                    .add(new TruthScalar(value, scale, java.util.Optional.empty(), family));
            return this;
        }

        Builder subsystem(long x, long y, long z, boolean tube) {
            vectors.computeIfAbsent(KnowledgeField.SUBSYSTEM_CELLS, key -> new ArrayList<>())
                    .add(new TruthVector(x, y, z, tube));
            return this;
        }

        Builder raisedFace(ShieldRegion region, long permille) {
            scalars.computeIfAbsent(KnowledgeField.SHIELD_REGION_CHARGE, key -> new ArrayList<>())
                    .add(new TruthScalar(permille, 1000, java.util.Optional.of(region)));
            return this;
        }

        /**
         * Records one exact three-component value.
         *
         * @param field the datum
         * @param x the east component
         * @param y the up component
         * @param z the south component
         * @return this builder
         */
        public Builder vector(KnowledgeField field, long x, long y, long z) {
            vectors.computeIfAbsent(field, key -> new ArrayList<>())
                    .add(new TruthVector(x, y, z));
            return this;
        }

        /**
         * @return the assembled truth
         */
        public ShipTruth build() {
            return new ShipTruth(ship, position, velocity, sizeMetres, scalars, vectors);
        }
    }
}
