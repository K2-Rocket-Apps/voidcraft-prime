package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.DisclosurePrecision;
import dev.voidcraft.model.sensor.FieldDisclosure;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.ShieldFaceReading;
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
 *
 * <p>Position and velocity are reduced from the observer's {@link ContactEstimate}, not from the
 * ship's actual transform. That is what makes {@code ESTIMATED_POSITION} an estimate rather than
 * truth at a nicer name, and it is what gives electronic warfare something to act on: a decoy
 * replaces the estimate, and the disclosed position follows it. Reducing straight from
 * {@link ShipTruth} would have made a decoy inert while the true coordinates shipped anyway.
 */
public final class TruthReduction {

    /** Top of the range scale a range band is bucketed against, in metres. */
    public static final double RANGE_SCALE_METRES = 4096.0;

    /** Top of the size scale a size band is bucketed against, in metres. */
    public static final double SIZE_SCALE_METRES = DisclosureMatrix.SIZE_SCALE_METRES;

    private TruthReduction() {
    }

    /**
     * Reduces one ship's truth to what an observer at {@code tier} holding {@code grants} may know.
     *
     * @param truth the server's truth
     * @param estimate the observer's believed kinematics, which position and velocity reduce from
     * @param geometry the observer-relative facts
     * @param tier the depth the observation earned
     * @param grants the command domains the observer's role holds
     * @return the believed values, each stamped with the precision the tier granted
     */
    public static List<BelievedField> reduce(
            ShipTruth truth,
            ContactEstimate estimate,
            ObservationGeometry geometry,
            ScanTier tier,
            Set<CommandDomain> grants) {
        Objects.requireNonNull(truth, "truth");
        Objects.requireNonNull(estimate, "estimate");
        Objects.requireNonNull(geometry, "geometry");
        Objects.requireNonNull(tier, "tier");
        Objects.requireNonNull(grants, "grants");
        List<BelievedField> believed = new ArrayList<>();
        boolean tactical = grants.contains(CommandDomain.WEAPONS) && !grants.contains(CommandDomain.SENSORS);
        for (KnowledgeField field : KnowledgeField.values()) {
            FieldDisclosure row = DisclosureMatrix.INSTANCE.row(field);
            // Only the Tactical scan adds the structural recount. A shared seat with the
            // full Science feed keeps its existing projection and payload budget.
            if ((field == KnowledgeField.HULL_INTEGRITY_BAND || field == KnowledgeField.HULL_POLARIZATION)
                    && !tactical) {
                continue;
            }
            if (field == KnowledgeField.SHIELD_ASPECT && (!tactical || geometry.aspect().isEmpty()
                    || countOf(believed, KnowledgeField.SHIELD_REGION_CHARGE) == 0)) {
                continue;
            }
            if (!row.disclosedTo(tier, grants)) {
                continue;
            }
            DisclosurePrecision precision = row.precisionAt(tier);
            var values = valuesFor(field, precision, truth, estimate, geometry);
            // A magazine and a launcher share an inventory class. Append only actual tubes
            // already located by this Tactical survey. Preserve the mount order for gun classes.
            if (field == KnowledgeField.WEAPON_MOUNT_CELLS && tactical && tier == ScanTier.DEEP
                    && DisclosureMatrix.INSTANCE.row(KnowledgeField.SUBSYSTEM_CELLS).disclosedTo(tier, grants)) {
                var inventory = truth.vectors().getOrDefault(KnowledgeField.SUBSYSTEM_CELLS, List.of());
                int limit = DisclosureMatrix.INSTANCE.row(KnowledgeField.SUBSYSTEM_CELLS).maximumEntries();
                values = new ArrayList<>(values);
                for (int i = 0; i < Math.min(inventory.size(), limit) && values.size() < row.maximumEntries(); i++) {
                    var cell = inventory.get(i);
                    if (cell.tube()) {
                        values.add(new DisclosedValue.Vector(cell.x(), cell.y(), cell.z(), 1));
                    }
                }
            }
            if (field == KnowledgeField.WEAPON_CLASS && tactical && tier == ScanTier.DEEP
                    && precision == DisclosurePrecision.BANDED
                    && DisclosureMatrix.INSTANCE.row(KnowledgeField.WEAPON_MOUNT_CELLS).disclosedTo(tier, grants)) {
                var mounts = truth.scalars().getOrDefault(field, List.of());
                var cells = truth.vectors().getOrDefault(KnowledgeField.WEAPON_MOUNT_CELLS, List.of());
                for (int i = 0; i < Math.min(mounts.size(), cells.size()); i++) {
                    var kind = mounts.get(i).mount();
                    if (kind.isPresent()) {
                        values.set(i, dev.voidcraft.model.sensor.TacticalWeaponClass.band(kind.orElseThrow()));
                    }
                }
            }
            if (field == KnowledgeField.SHIELD_REGION_CHARGE && precision == DisclosurePrecision.EXACT
                    && tactical
                    && !values.isEmpty() && values.size() < 6) {
                values = sparseFaces(truth, values);
            }
            for (DisclosedValue value : values) {
                if (countOf(believed, field) >= row.maximumEntries()) {
                    break;
                }
                believed.add(new BelievedField(field, value, precision));
            }
        }
        return List.copyOf(believed);
    }

    private static List<DisclosedValue> sparseFaces(ShipTruth truth, List<DisclosedValue> original) {
        var charges = truth.scalars().get(KnowledgeField.SHIELD_REGION_CHARGE);
        if (charges == null || charges.size() != original.size()) {
            return original;
        }
        int mask = 0;
        for (var charge : charges) {
            if (charge.face().isEmpty()) {
                return original;
            }
            mask |= 1 << charge.face().orElseThrow().ordinal();
        }
        if (Integer.bitCount(mask) != charges.size()) {
            return original;
        }
        List<DisclosedValue> named = new ArrayList<>(charges.size());
        for (var charge : charges) {
            int face = charge.face().orElseThrow().ordinal();
            var reading = new ShieldFaceReading(face, mask, (int) charge.value());
            named.add(new DisclosedValue.Exact(reading.encode()));
        }
        return named;
    }

    private static List<DisclosedValue> valuesFor(
            KnowledgeField field,
            DisclosurePrecision precision,
            ShipTruth truth,
            ContactEstimate estimate,
            ObservationGeometry geometry) {
        return switch (field) {
            case SHIELD_ASPECT -> List.of(new DisclosedValue.Bucket(geometry.aspect().orElseThrow().ordinal(), 6));
            case PRESENCE -> List.of(DisclosedValue.Existence.PRESENT);
            case BEARING ->
                    List.of(bucketOf(field, geometry.bearingDegrees(), 360.0, precision));
            case RANGE_BAND ->
                    List.of(bucketOf(field, geometry.rangeMetres(), RANGE_SCALE_METRES, precision));
            case SIZE_BAND ->
                    List.of(bucketOf(field, truth.sizeMetres(), SIZE_SCALE_METRES, precision));
            case MOTION_STATE -> List.of(new DisclosedValue.Bucket(
                    geometry.underWay() ? 1 : 0,
                    DisclosureMatrix.INSTANCE.row(field).coarseScale()));
            case ESTIMATED_POSITION -> List.of(quantised(estimate.position().x(),
                    estimate.position().y(), estimate.position().z(), precision));
            case ESTIMATED_VELOCITY -> List.of(quantised(estimate.velocity().x(),
                    estimate.velocity().y(), estimate.velocity().z(), precision));
            // Issue #224: the relation is a fact about the pair, so the geometry carries it. A
            // pair nothing assessed falls back to whatever the truth declares, which in production
            // is nothing: an unassessed relation stays unknown rather than defaulting to a side.
            case IFF_RELATION -> geometry.relation().isPresent()
                    ? List.of(geometry.relation().orElseThrow().bucket())
                    : declaredValues(field, precision, truth);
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
            FieldDisclosure row = DisclosureMatrix.INSTANCE.row(field);
            values.add(switch (precision) {
                case EXISTENCE -> DisclosedValue.Existence.PRESENT;
                case COARSE -> bucket(scalar.value(), scalar.scaleMaximum(), row.coarseScale());
                case BANDED -> bucket(scalar.value(), scalar.scaleMaximum(), row.bandedScale());
                case EXACT -> new DisclosedValue.Exact(scalar.value());
                case ABSENT -> throw new IllegalStateException("an absent field is not reduced");
            });
        }
        return values;
    }

    /**
     * Rebuilds the two kinematic fields for one estimate, at the resolution a precision grants.
     *
     * @param x the east component, metres
     * @param y the up component, metres
     * @param z the south component, metres
     * @param precision the precision the observer's tier grants
     * @return the quantised vector
     */
    public static DisclosedValue.Vector quantised(
            double x, double y, double z, DisclosurePrecision precision) {
        Objects.requireNonNull(precision, "precision");
        return new DisclosedValue.Vector(
                snap(x, precision), snap(y, precision), snap(z, precision), quantumFor(precision));
    }

    /**
     * A scalar as a band index, which is a different question from {@link #snap} and floors for a
     * reason. A {@code Bucket} says <em>which</em> band the value is in; nothing reconstructs a
     * metre value from one, and no consumer renders a band as its lower edge. Rounding to the
     * nearest band would put a value into a band it is not in, which is worse than the flooring
     * bias Issue #174 removed from the point estimates — that bias existed because a quantised
     * <em>point</em> is read as a position. The day anything plots a band edge as a number, this
     * comment is the thing to come back to.
     */
    private static DisclosedValue bucketOf(
            KnowledgeField field, double value, double scale, DisclosurePrecision precision) {
        FieldDisclosure row = DisclosureMatrix.INSTANCE.row(field);
        int buckets = precision == DisclosurePrecision.COARSE
                ? row.coarseScale()
                : row.bandedScale();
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
        return precision == DisclosurePrecision.EXACT
                ? 1
                : DisclosureMatrix.BANDED_QUANTUM_CENTIMETRES;
    }

    /**
     * One component of a disclosed vector, on the grid the precision declares.
     *
     * <p>Nearest grid line, not the one below it. This floored until Issue #174, which is the same
     * defect the issue was filed for in {@code SensorSweep.estimateOf} and, on this path, the
     * larger one: the banded grid is sixteen metres, so a floored disclosure moved every plotted
     * contact eight metres down on x, y and z at once, on average — a fixed direction in the world
     * rather than an error of unknown sign, and eight metres is a hull length. Two observers on
     * opposite sides of the same contact were displaced the same way and could have corrected for
     * it, which is the one thing a reduction must not permit.
     *
     * <p>{@code Math.rint} is odd about zero and ties to even, so the reduction is symmetric, its
     * error is bounded by half a grid step, and it stays exactly as deterministic as flooring was.
     *
     * <p><strong>One rounding, not two.</strong> The obvious shape — convert to centimetres with
     * {@code Math.round}, then reduce onto the grid — was written here first and was wrong, which
     * an independent review of Issue #174 caught. {@code Math.round} is {@code floor(x + 0.5)}: it
     * breaks a tie <em>upward</em> on both sides of zero, so composing it with {@code rint} is not
     * odd, and the reduction of a coordinate stopped being the reduction of its negation with the
     * sign flipped. It was not academic. At {@code BANDED}, {@code ±791.995} m disclosed as
     * {@code -78 400} cm and {@code +80 000} cm — the mirror image of a contact plotted a whole
     * sixteen-metre grid step away from the mirror of its plot, which is the very defect this
     * change exists to remove, reintroduced by the conversion beneath it. Scaling into grid units
     * and rounding once is odd by construction: negating {@code metres} negates the product and the
     * quotient exactly, and {@code rint} is odd, so the whole composition is.
     *
     * @param metres the believed component, in metres, finite and inside a world's coordinate range
     * @param precision the precision the observer's tier grants
     * @return the nearest grid point, in centimetres, as an exact multiple of the declared quantum
     */
    private static long snap(double metres, DisclosurePrecision precision) {
        int quantum = quantumFor(precision);
        return (long) Math.rint(metres * 100.0 / quantum) * quantum;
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
