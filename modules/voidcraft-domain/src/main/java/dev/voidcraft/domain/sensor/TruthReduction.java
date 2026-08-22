package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.DisclosurePrecision;
import dev.voidcraft.model.sensor.FieldDisclosure;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.station.CommandDomain;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Turns server truth into the values one tier and one role are allowed to hold.
 *
 * <p>This is the only place truth becomes belief, and it is one-way. Every output value is
 * constructed at the precision {@link DisclosureMatrix} grants — a bucket index, a quantised
 * vector, or an exact number — so the exact value simply does not exist downstream of this call
 * unless the tier granted it. Nothing later has to remember to redact.
 *
 * <p>It is a pure function of its inputs. The sensor issue that follows decides <em>when</em> to
 * call it and with what tier; it does not get to decide what a tier means.
 */
public final class TruthReduction {

    /** Buckets a {@link DisclosurePrecision#COARSE} disclosure uses. */
    public static final int COARSE_BUCKETS = 4;

    /** Buckets a {@link DisclosurePrecision#BANDED} disclosure uses. */
    public static final int BANDED_BUCKETS = 16;

    /** Grid a banded position or velocity is snapped to, in centimetres: 16 m. */
    public static final int BANDED_QUANTUM_CENTIMETRES = 1600;

    /** Top of the range scale a range band is bucketed against, in metres. */
    public static final double RANGE_SCALE_METRES = 4096.0;

    /** Top of the size scale a size band is bucketed against, in metres. */
    public static final double SIZE_SCALE_METRES = 512.0;

    private TruthReduction() {
    }

    /**
     * Reduces one ship's truth to what an observer at {@code tier} holding {@code grants} may know.
     *
     * @param truth the server's truth
     * @param geometry the observer-relative facts
     * @param tier the depth the observation earned
     * @param grants the command domains the observer's role holds
     * @return the believed values, each stamped with the precision the tier granted
     */
    public static List<BelievedField> reduce(
            ShipTruth truth,
            ObservationGeometry geometry,
            ScanTier tier,
            Set<CommandDomain> grants) {
        Objects.requireNonNull(truth, "truth");
        Objects.requireNonNull(geometry, "geometry");
        Objects.requireNonNull(tier, "tier");
        Objects.requireNonNull(grants, "grants");
        List<BelievedField> believed = new ArrayList<>();
        for (KnowledgeField field : KnowledgeField.values()) {
            FieldDisclosure row = DisclosureMatrix.INSTANCE.row(field);
            if (!row.disclosedTo(tier, grants)) {
                continue;
            }
            DisclosurePrecision precision = row.precisionAt(tier);
            for (DisclosedValue value : valuesFor(field, precision, truth, geometry)) {
                if (countOf(believed, field) >= row.maximumEntries()) {
                    break;
                }
                believed.add(new BelievedField(field, value, precision));
            }
        }
        return List.copyOf(believed);
    }

    private static List<DisclosedValue> valuesFor(
            KnowledgeField field,
            DisclosurePrecision precision,
            ShipTruth truth,
            ObservationGeometry geometry) {
        return switch (field) {
            case PRESENCE -> List.of(DisclosedValue.Existence.PRESENT);
            case BEARING -> List.of(bucketOf(geometry.bearingDegrees(), 360.0, precision));
            case RANGE_BAND ->
                    List.of(bucketOf(geometry.rangeMetres(), RANGE_SCALE_METRES, precision));
            case SIZE_BAND -> List.of(bucketOf(truth.sizeMetres(), SIZE_SCALE_METRES, precision));
            case MOTION_STATE -> List.of(new DisclosedValue.Bucket(geometry.underWay() ? 1 : 0, 2));
            case ESTIMATED_POSITION -> List.of(new DisclosedValue.Vector(
                    snap(truth.position().x(), precision),
                    snap(truth.position().y(), precision),
                    snap(truth.position().z(), precision),
                    quantumFor(precision)));
            case ESTIMATED_VELOCITY -> List.of(new DisclosedValue.Vector(
                    snap(truth.velocity().x(), precision),
                    snap(truth.velocity().y(), precision),
                    snap(truth.velocity().z(), precision),
                    quantumFor(precision)));
            default -> declaredValues(field, precision, truth);
        };
    }

    private static List<DisclosedValue> declaredValues(
            KnowledgeField field, DisclosurePrecision precision, ShipTruth truth) {
        List<ShipTruth.TruthVector> vectors = truth.vectors().get(field);
        if (vectors != null) {
            List<DisclosedValue> values = new ArrayList<>(vectors.size());
            for (ShipTruth.TruthVector vector : vectors) {
                values.add(new DisclosedValue.Vector(vector.x(), vector.y(), vector.z(), 1));
            }
            return values;
        }
        List<ShipTruth.TruthScalar> scalars = truth.scalars().get(field);
        if (scalars == null) {
            return List.of();
        }
        List<DisclosedValue> values = new ArrayList<>(scalars.size());
        for (ShipTruth.TruthScalar scalar : scalars) {
            values.add(switch (precision) {
                case EXISTENCE -> DisclosedValue.Existence.PRESENT;
                case COARSE -> bucket(scalar.value(), scalar.scaleMaximum(), COARSE_BUCKETS);
                case BANDED -> bucket(scalar.value(), scalar.scaleMaximum(), BANDED_BUCKETS);
                case EXACT -> new DisclosedValue.Exact(scalar.value());
                case ABSENT -> throw new IllegalStateException("an absent field is not reduced");
            });
        }
        return values;
    }

    private static DisclosedValue bucketOf(double value, double scale, DisclosurePrecision precision) {
        int buckets = precision == DisclosurePrecision.COARSE ? COARSE_BUCKETS : BANDED_BUCKETS;
        double clamped = Math.max(0.0, Math.min(value, scale));
        int index = (int) Math.min(buckets - 1L, (long) (clamped / scale * buckets));
        return new DisclosedValue.Bucket(index, buckets);
    }

    private static DisclosedValue bucket(long value, long scaleMaximum, int buckets) {
        long clamped = Math.max(0L, Math.min(value, scaleMaximum));
        int index = (int) Math.min(buckets - 1L, clamped * buckets / scaleMaximum);
        return new DisclosedValue.Bucket(index, buckets);
    }

    private static int quantumFor(DisclosurePrecision precision) {
        return precision == DisclosurePrecision.EXACT ? 1 : BANDED_QUANTUM_CENTIMETRES;
    }

    private static long snap(double metres, DisclosurePrecision precision) {
        long centimetres = Math.round(metres * 100.0);
        int quantum = quantumFor(precision);
        return Math.floorDiv(centimetres, (long) quantum) * quantum;
    }

    private static int countOf(List<BelievedField> believed, KnowledgeField field) {
        int count = 0;
        for (BelievedField entry : believed) {
            if (entry.field() == field) {
                count++;
            }
        }
        return count;
    }
}
