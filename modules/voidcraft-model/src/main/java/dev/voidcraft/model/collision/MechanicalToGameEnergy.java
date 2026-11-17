package dev.voidcraft.model.collision;

import java.util.Objects;

/**
 * The only place mechanical joules become game EU (Issue #660, master plan sections 5.2 and 8.2).
 *
 * <p>The conversion is deterministic, monotonic in the joules, and saturating at the calibration's bound. It rounds
 * toward less damage: EU is the floor of the exact amount, and the joules that did not pay for a whole EU stay on the
 * joule ledger as {@link Converted#remaining()}. Nothing disappears and nothing is counted twice:
 * {@code consumed + remaining == authorized} for every input, and {@code consumed} is the fewest joules that grant
 * the EU returned.
 *
 * <p>An implementation is a pure function of its calibration and its arguments. {@link #REFUSING} is the default: an
 * uncalibrated server deals no collision damage rather than wrong damage.
 */
public interface MechanicalToGameEnergy {

    /** The implementation used until a calibration is present. It refuses every conversion. */
    MechanicalToGameEnergy REFUSING = new Refusing();

    /**
     * @param calibration the rate to apply
     * @return a converter that applies it
     */
    static MechanicalToGameEnergy calibrated(CollisionCalibration calibration) {
        return new Calibrated(Objects.requireNonNull(calibration, "calibration"));
    }

    /**
     * @param authorized the joules of work authorized for one target layer
     * @param layer the kind of layer they would be spent on
     * @return the EU granted and the joules left over, or a refusal
     */
    Result convert(Joules authorized, CollisionLayerKind layer);

    /** @return the calibration's version, or 0 when there is none */
    int calibrationVersion();

    /** What a conversion answered. */
    sealed interface Result permits Converted, Refused {
    }

    /**
     * A successful conversion. It names the calibration version it used, so a stored result is never reinterpreted
     * under a later calibration.
     *
     * @param eu the game energy granted, whole EU
     * @param consumed the joules that paid for those EU
     * @param remaining the joules that stay on the joule ledger
     * @param layer the layer the work was authorized for
     * @param calibrationVersion the calibration the conversion used
     */
    record Converted(long eu, Joules consumed, Joules remaining, CollisionLayerKind layer, int calibrationVersion)
            implements Result {

        public Converted {
            Objects.requireNonNull(consumed, "consumed");
            Objects.requireNonNull(remaining, "remaining");
            Objects.requireNonNull(layer, "layer");
            if (eu < 0) {
                throw new IllegalArgumentException("EU must not be negative, got " + eu);
            }
        }
    }

    /**
     * A refused conversion: nothing is converted and every joule stays on the joule ledger.
     *
     * @param reason why, in words an operator can act on
     */
    record Refused(String reason) implements Result {

        public Refused {
            Objects.requireNonNull(reason, "reason");
        }
    }

    /** Refuses until a calibration is present. */
    final class Refusing implements MechanicalToGameEnergy {

        private static final Refused NO_CALIBRATION = new Refused(
                "no collision calibration is configured; set one in config/voidcraft-collision.properties");

        private Refusing() {
        }

        @Override
        public Result convert(Joules authorized, CollisionLayerKind layer) {
            Objects.requireNonNull(authorized, "authorized");
            Objects.requireNonNull(layer, "layer");
            return NO_CALIBRATION;
        }

        @Override
        public int calibrationVersion() {
            return 0;
        }
    }

    /** Applies one calibration. */
    final class Calibrated implements MechanicalToGameEnergy {

        private final CollisionCalibration calibration;

        private Calibrated(CollisionCalibration calibration) {
            this.calibration = calibration;
        }

        @Override
        public Result convert(Joules authorized, CollisionLayerKind layer) {
            Objects.requireNonNull(layer, "layer");
            long joules = authorized.value();
            long eu = euFor(calibration, joules);
            long consumed = joulesFor(calibration, eu);
            return new Converted(eu, new Joules(consumed), new Joules(joules - consumed), layer,
                    calibration.version());
        }

        @Override
        public int calibrationVersion() {
            return calibration.version();
        }
    }

    /**
     * The EU that {@code joules} grant: {@code floor(joules * euPerRate / joulesPerRate)}, at most the calibration's
     * bound. Primitive arithmetic only: no allocation, no overflow (the remainder's product is below 2^62).
     *
     * @param calibration the rate
     * @param joules joules, zero or more
     * @return whole EU
     */
    static long euFor(CollisionCalibration calibration, long joules) {
        if (joules < 0) {
            throw new IllegalArgumentException("joules must not be negative, got " + joules);
        }
        long whole = joules / calibration.joulesPerRate();
        long rest = joules % calibration.joulesPerRate();
        long max = calibration.maxEuPerConversion();
        long perRate = calibration.euPerRate();
        if (whole > max / perRate) {
            return max;
        }
        long eu = whole * perRate + rest * perRate / calibration.joulesPerRate();
        return Math.min(eu, max);
    }

    /**
     * The fewest joules that grant {@code eu} under the calibration: {@code ceil(eu * joulesPerRate / euPerRate)}.
     * For an {@code eu} that {@link #euFor} returned this never exceeds the joules it was given.
     *
     * @param calibration the rate
     * @param eu whole EU, zero or more
     * @return joules
     */
    static long joulesFor(CollisionCalibration calibration, long eu) {
        if (eu < 0) {
            throw new IllegalArgumentException("EU must not be negative, got " + eu);
        }
        long perRate = calibration.euPerRate();
        long whole = eu / perRate;
        long rest = eu % perRate;
        long joulesPerRate = calibration.joulesPerRate();
        long partial = (rest * joulesPerRate + perRate - 1) / perRate;
        return whole * joulesPerRate + partial;
    }
}
