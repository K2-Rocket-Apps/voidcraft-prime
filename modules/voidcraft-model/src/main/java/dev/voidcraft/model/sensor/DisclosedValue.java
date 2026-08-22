package dev.voidcraft.model.sensor;

/**
 * A value an observer has earned, in the only shapes a payload may carry.
 *
 * <p>The permitted shapes are the whole point. A bucket index cannot be turned back into the
 * number behind it, and a quantised vector cannot be turned back into a finer one, so "the client
 * receives a band" is a property of the wire value rather than a promise about the user interface.
 * {@link DisclosureMatrix#requireCompatible} binds each shape to the precisions that may carry it,
 * which is what stops an exact value being shipped under a field the observer only earned coarsely.
 */
public sealed interface DisclosedValue {

    /**
     * Something exists. The shape for {@link DisclosurePrecision#EXISTENCE}.
     *
     * <p>It carries {@code true} only. A {@code false} would answer a question the observer did
     * not earn — "this contact has no shields" is knowledge, and an absent field is how the model
     * says nothing at all.
     *
     * @param present always true
     */
    record Existence(boolean present) implements DisclosedValue {

        public Existence {
            if (!present) {
                throw new IllegalArgumentException(
                        "absence is disclosed by omitting the field, not by a false existence");
            }
        }

        /** The only inhabited value. */
        public static final Existence PRESENT = new Existence(true);
    }

    /**
     * A bucket index out of a stated bucket count. The shape for
     * {@link DisclosurePrecision#COARSE} and {@link DisclosurePrecision#BANDED}.
     *
     * @param index the bucket, zero-based
     * @param bucketCount how many buckets the scale has, at least two
     */
    record Bucket(int index, int bucketCount) implements DisclosedValue {

        public Bucket {
            if (bucketCount < 2) {
                throw new IllegalArgumentException(
                        "a one-bucket scale discloses nothing, got " + bucketCount);
            }
            if (index < 0 || index >= bucketCount) {
                throw new IllegalArgumentException(
                        "bucket " + index + " is outside a " + bucketCount + "-bucket scale");
            }
        }
    }

    /**
     * A whole number as the server holds it. The shape for {@link DisclosurePrecision#EXACT}.
     *
     * @param value the value
     */
    record Exact(long value) implements DisclosedValue {
    }

    /**
     * A three-component value quantised to a stated resolution. The shape for
     * {@link DisclosurePrecision#BANDED} and {@link DisclosurePrecision#EXACT}.
     *
     * <p>The unit is fixed by the field that holds the value — centimetres for an estimated
     * position, blocks for a component cell — and the quantum is in that same unit. The components
     * must be multiples of it. A projector that rounds to a 16 m grid and ships the unrounded value
     * while claiming a 1,600 cm quantum is refused here rather than trusted, because the quantum is
     * what a client is told the resolution is.
     *
     * @param x the east component
     * @param y the up component
     * @param z the south component
     * @param quantum the resolution, at least one
     */
    record Vector(long x, long y, long z, int quantum) implements DisclosedValue {

        public Vector {
            if (quantum < 1) {
                throw new IllegalArgumentException("quantum must be at least one, got " + quantum);
            }
            requireMultiple(x, quantum, "x");
            requireMultiple(y, quantum, "y");
            requireMultiple(z, quantum, "z");
        }

        /**
         * Whether this value claims full resolution.
         *
         * @return true when the quantum is one
         */
        public boolean isFullResolution() {
            return quantum == 1;
        }

        private static void requireMultiple(long component, int quantum, String name) {
            if (Math.floorMod(component, (long) quantum) != 0L) {
                throw new IllegalArgumentException(
                        name + "=" + component + " is not a multiple of the claimed "
                                + quantum + " cm quantum");
            }
        }
    }
}
