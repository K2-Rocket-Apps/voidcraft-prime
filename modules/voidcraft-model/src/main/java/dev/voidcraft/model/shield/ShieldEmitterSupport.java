package dev.voidcraft.model.shield;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;

/**
 * What a region's operational emitters support, summed over their classes (Issue #271, ADR-0070).
 *
 * <p>Before classes existed {@link ShieldPowerMath} scaled capacity, recharge and cooling by an
 * operational-emitter count. It now scales them by {@code weightPermille / 1000}, where every
 * emitter contributes its class's {@link #weightPermille(ComponentGrade) weight}. A standard
 * emitter weighs exactly 1000, so a region of {@code n} standard emitters sums to {@code 1000·n}
 * and every quantity comes out as the same integer the count produced — see
 * {@link ShieldPowerMath#nominalCapacity(ShieldTuning, ShieldEmitterSupport)}.
 *
 * <p>Whether the region may overcharge is carried alongside, because it is not a function of the
 * weight: a region held up by light emitters alone has no overcharge headroom however many of them
 * there are.
 *
 * @param operationalEmitters how many emitters are operational, whatever their class; reported,
 *     and zero exactly when {@code weightPermille} is zero
 * @param weightPermille the sum of every operational emitter's class weight, in thousandths of a
 *     standard emitter
 * @param overchargeCapable whether any operational emitter's class can hold an overcharge
 * @param rechargeWeightPermille the sum of every operational emitter's recharge and cooling weight (ADR-0174):
 *     equal to {@code weightPermille} for light, standard and capital emitters, so a region of those alone
 *     recharges and cools exactly as before; a supercapital or strategic emitter recharges at a fraction of
 *     its capacity multiple, so its field takes longer to fill
 * @param thermalWeightPermille the sum of the thermal weight only supercapital and strategic emitters carry:
 *     a region's heat thresholds are multiplied by {@code 1 + thermalWeightPermille / 1000}, so a large face
 *     does not trip within ticks of overcharging; zero, and every threshold unchanged, for the original three
 * @param recoveryPermille how much longer than the tuning's own this region's trip cooldown and collapse
 *     recovery run, in thousandths: 1000 unless a supercapital (1500) or strategic (2000) emitter is present
 */
public record ShieldEmitterSupport(
        int operationalEmitters,
        long weightPermille,
        boolean overchargeCapable,
        long rechargeWeightPermille,
        long thermalWeightPermille,
        int recoveryPermille) {

    /** A region with no operational emitter. */
    public static final ShieldEmitterSupport NONE = new ShieldEmitterSupport(0, 0L, false);

    /**
     * The summed weight {@link ShieldTuning}'s exactness bound is stated for, restated from its
     * "4,096 emitters" as weight: 4,096 standard emitters, 1,024 capital or 8,192 light ones.
     * {@link ShieldTuning#MAX_PER_EMITTER_CAPACITY} ({@code 2^18}) times this, divided by 1000, is
     * {@code 2^30}. Up to it every region quantity fits an {@code int} and is exact; the
     * {@code long} product formed on the way ({@code 2^18} times a weight) cannot overflow for any
     * weight an {@code int} count of capital emitters can reach. Beyond it the arithmetic still
     * refuses rather than wraps — {@link Math#toIntExact} throws the same {@link ArithmeticException}
     * the count-based {@code Math.multiplyExact} did — so this is a statement, not a new refusal.
     */
    public static final long EXACT_WEIGHT_PERMILLE_BOUND = 4_096_000L;

    /**
     * The largest summed weight a region may hold (ADR-0174): {@code 2^30} thousandths, so 4,096 strategic
     * emitters (250,000 each, 1.024 × 10^9) fit, and at the default 1,000 per weight unit nominal capacity stays
     * below {@code ShieldRegionState}'s {@code 2^30} and nominal plus a 1,500‰ overcharge below
     * {@code Integer.MAX_VALUE}. Unlike {@link #EXACT_WEIGHT_PERMILLE_BOUND} this one is enforced.
     */
    public static final long MAX_WEIGHT_PERMILLE = 1L << 30;

    public ShieldEmitterSupport {
        if (operationalEmitters < 0) {
            throw new IllegalArgumentException(
                    "operational emitter count must not be negative, got " + operationalEmitters);
        }
        if (weightPermille < 0L) {
            throw new IllegalArgumentException("emitter weight must not be negative, got " + weightPermille);
        }
        if ((operationalEmitters == 0) != (weightPermille == 0L)) {
            throw new IllegalArgumentException("a region has weight exactly when it has emitters, got "
                    + operationalEmitters + " emitters weighing " + weightPermille);
        }
        if (operationalEmitters == 0 && overchargeCapable) {
            throw new IllegalArgumentException("a region with no emitter cannot overcharge");
        }
        if (rechargeWeightPermille < 0L || thermalWeightPermille < 0L) {
            throw new IllegalArgumentException("recharge and thermal weights must not be negative");
        }
        if ((operationalEmitters == 0) != (rechargeWeightPermille == 0L)) {
            throw new IllegalArgumentException("a region has recharge weight exactly when it has emitters");
        }
        if (recoveryPermille < 1000) {
            throw new IllegalArgumentException("recovery permille must be at least 1000, got " + recoveryPermille);
        }
        if (weightPermille > MAX_WEIGHT_PERMILLE) {
            throw new IllegalArgumentException("a region's emitter weight " + weightPermille
                    + " exceeds the exactness bound " + MAX_WEIGHT_PERMILLE);
        }
    }

    /**
     * The support of emitters of the original three classes, whose recharge weight is their weight and which
     * carry no thermal weight: the shape this record had before ADR-0174.
     *
     * @param operationalEmitters how many emitters are operational
     * @param weightPermille their summed class weight
     * @param overchargeCapable whether any can overcharge
     */
    public ShieldEmitterSupport(int operationalEmitters, long weightPermille, boolean overchargeCapable) {
        this(operationalEmitters, weightPermille, overchargeCapable, weightPermille, 0L, 1000);
    }

    /**
     * {@code n} standard emitters: exactly what an operational-emitter count meant before
     * Issue #271.
     *
     * @param operationalEmitters the count
     * @return the support
     */
    public static ShieldEmitterSupport standard(int operationalEmitters) {
        if (operationalEmitters < 0) {
            throw new IllegalArgumentException(
                    "operational emitter count must not be negative, got " + operationalEmitters);
        }
        return operationalEmitters == 0
                ? NONE
                : new ShieldEmitterSupport(operationalEmitters, 1000L * operationalEmitters, true);
    }

    /**
     * The support of a set of operational emitters, one class each.
     *
     * @param grades every operational emitter's class
     * @return the summed support
     */
    public static ShieldEmitterSupport of(Iterable<ComponentGrade> grades) {
        Objects.requireNonNull(grades, "grades");
        int count = 0;
        long weight = 0L;
        long recharge = 0L;
        long thermal = 0L;
        int recovery = 1000;
        boolean overcharge = false;
        for (ComponentGrade grade : grades) {
            count++;
            weight = Math.addExact(weight, weightPermille(grade));
            recharge = Math.addExact(recharge, rechargeWeightPermille(grade));
            thermal = Math.addExact(thermal, thermalWeightPermille(grade));
            recovery = Math.max(recovery, recoveryPermille(grade));
            overcharge |= canOvercharge(grade);
        }
        return count == 0 ? NONE : new ShieldEmitterSupport(count, weight, overcharge, recharge, thermal, recovery);
    }

    /**
     * One emitter's capacity weight in its class: 500 light, 1000 standard, 4000 capital, 32,000
     * supercapital and 250,000 strategic (ADR-0174). At the shipped 1,000 per standard emitter that is
     * 500 / 1,000 / 4,000 / 32,000 / 250,000 EU of nominal capacity an emitter. A capital emitter adds four
     * standard emitters' capacity, recharge rate and cooling; a light one half.
     *
     * @param grade the emitter's class
     * @return thousandths of a standard emitter
     */
    public static int weightPermille(ComponentGrade grade) {
        Objects.requireNonNull(grade, "grade");
        return switch (grade) {
            case LIGHT -> 500;
            case STANDARD -> 1000;
            case CAPITAL -> 4000;
            case SUPERCAPITAL -> 32_000;
            case STRATEGIC -> 250_000;
        };
    }

    /**
     * One emitter's recharge and cooling weight (ADR-0174): its capacity weight for the original three
     * classes; 16,000 supercapital and 75,000 strategic, so a supercapital field takes 500 ticks to fill from
     * empty and a strategic one about 833, where every original class takes 250.
     *
     * @param grade the emitter's class
     * @return thousandths of a standard emitter's recharge rate
     */
    public static int rechargeWeightPermille(ComponentGrade grade) {
        Objects.requireNonNull(grade, "grade");
        return switch (grade) {
            case LIGHT, STANDARD, CAPITAL -> weightPermille(grade);
            case SUPERCAPITAL -> 16_000;
            case STRATEGIC -> 75_000;
        };
    }

    /**
     * One emitter's thermal weight (ADR-0174): zero for the original three classes, whose thresholds are
     * the tuning's own; equal to the recharge weight above capital, so a large face's heat thresholds grow
     * with the cooling and overcharge heat its emitters bring.
     *
     * @param grade the emitter's class
     * @return thousandths added to the threshold multiplier
     */
    public static int thermalWeightPermille(ComponentGrade grade) {
        Objects.requireNonNull(grade, "grade");
        return switch (grade) {
            case LIGHT, STANDARD, CAPITAL -> 0;
            case SUPERCAPITAL, STRATEGIC -> rechargeWeightPermille(grade);
        };
    }

    /**
     * How long a region with an emitter of this class takes to come back from a trip or a collapse, in
     * thousandths of the tuning's own time (ADR-0174).
     *
     * @param grade the emitter's class
     * @return 1000 through capital, 1400 supercapital, 1800 strategic
     */
    public static int recoveryPermille(ComponentGrade grade) {
        Objects.requireNonNull(grade, "grade");
        return switch (grade) {
            case LIGHT, STANDARD, CAPITAL -> 1000;
            case SUPERCAPITAL -> 1400;
            case STRATEGIC -> 1800;
        };
    }

    /**
     * Whether an emitter of this class can hold a field above its nominal capacity. A light
     * emitter cannot, which is the feature a light shield gives up.
     *
     * @param grade the emitter's class
     * @return false only for {@link ComponentGrade#LIGHT}
     */
    public static boolean canOvercharge(ComponentGrade grade) {
        return Objects.requireNonNull(grade, "grade") != ComponentGrade.LIGHT;
    }

    /**
     * {@code perEmitter · weight / 1000}, exact for any standard-only region and floored for a
     * mixed one.
     *
     * @param perEmitter a per-standard-emitter quantity
     * @return the region's quantity
     */
    int scaled(int perEmitter) {
        return Math.toIntExact(perEmitter * weightPermille / 1000L);
    }

    /**
     * {@code perEmitter · rechargeWeight / 1000}: a recharge rate or cooling rate for the region. Identical to
     * {@link #scaled} for a region of the original three classes.
     *
     * @param perEmitter a per-standard-emitter rate
     * @return the region's rate
     */
    int rechargeScaled(int perEmitter) {
        return Math.toIntExact(perEmitter * rechargeWeightPermille / 1000L);
    }

    /**
     * A heat threshold for this region: the tuning's own, times {@code 1 + thermalWeight / 1000}.
     *
     * @param threshold the tuning's threshold
     * @return the region's threshold
     */
    public int thermalScaled(int threshold) {
        return Math.toIntExact(threshold + threshold * thermalWeightPermille / 1000L);
    }

    /**
     * A trip cooldown or collapse recovery for this region, in ticks.
     *
     * @param ticks the tuning's own
     * @return the region's
     */
    public int recoveryScaled(int ticks) {
        return Math.toIntExact((long) ticks * recoveryPermille / 1000L);
    }
}
