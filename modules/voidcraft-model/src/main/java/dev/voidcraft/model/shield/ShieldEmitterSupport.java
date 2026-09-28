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
 */
public record ShieldEmitterSupport(int operationalEmitters, long weightPermille, boolean overchargeCapable) {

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
        boolean overcharge = false;
        for (ComponentGrade grade : grades) {
            count++;
            weight = Math.addExact(weight, weightPermille(grade));
            overcharge |= canOvercharge(grade);
        }
        return count == 0 ? NONE : new ShieldEmitterSupport(count, weight, overcharge);
    }

    /**
     * One emitter's weight in its class: 500 light, 1000 standard, 4000 capital. A capital emitter
     * adds four standard emitters' capacity, recharge rate and cooling; a light one half.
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
}
