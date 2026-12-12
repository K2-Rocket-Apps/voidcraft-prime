package dev.voidcraft.domain.collision;

import java.util.List;
import java.util.Objects;

/**
 * Issue #669 (C2): how one ship-against-ship slice's work divides between the two hulls (master plan section 5.3).
 *
 * <p>At the interface the contact force is common: equal and opposite. Each hull presents a stack of layers along the
 * contact normal, outermost first; a layer is the cells of one depth across the patch, with the impact yield pressure
 * at which that layer gives way and the work needed to crush all of it. Step by step:
 *
 * <ul>
 *   <li>if the contact pressure is below both fronts' yield, neither deforms: the remaining work is not deformation
 *   (it stays as rebound or retained motion) and is returned as {@link Split#retained};</li>
 *   <li>otherwise the front that yields at the lower pressure deforms and absorbs work until its layer is crushed, and
 *   the next layer of that hull becomes its front;</li>
 *   <li>when both fronts yield at the same pressure (within {@link #EQUAL_YIELD_BASIS_POINTS}), they share by
 *   compliance, the inverse of their yield, so equal blocks crush equally;</li>
 *   <li>a hull with no layer left (the patch went through it) can push no further: the rest is retained.</li>
 * </ul>
 *
 * <p>Nothing here knows a ship's name, class, mass or block count: the partition emerges from materials, depth and the
 * contact pressure alone. Integer joules throughout; {@code toA + toB + retained == budget} exactly.
 *
 * <p><b>The approximation and its error.</b> Real crush zones deform both sides at once, with the softer side taking
 * most of the strain; this discretisation gives the whole step to the weaker front until it is consumed. Against the
 * two analytic cases it is exact: equal materials split 50/50 (to the joule, the odd joule to A); a rigid side (a front
 * the contact pressure cannot yield) against a soft one puts all of the work on the soft side. Between those, a front
 * 10% weaker takes the step outright where a continuum model would give it about 52%: the error is bounded by one
 * layer's work per front change, and a layer is one block deep.
 */
public final class CoupledCrushFront {
    /** Yields within this many basis points of each other are treated as equal and shared by compliance. */
    public static final int EQUAL_YIELD_BASIS_POINTS = 100;

    private CoupledCrushFront() {
    }

    /**
     * One depth of one hull's front.
     *
     * @param yieldPa the impact yield pressure at which this layer gives way
     * @param workJoules the work to crush all of this layer's cells
     */
    public record Layer(long yieldPa, long workJoules) {
        public Layer {
            if (yieldPa < 0 || workJoules < 0) {
                throw new IllegalArgumentException("layer yield and work must be non-negative");
            }
        }
    }

    /**
     * How a slice's budget divides.
     *
     * @param toA joules A's hull absorbs as deformation
     * @param toB joules B's hull absorbs as deformation
     * @param retained joules that are not deformation (neither front yields, or a hull was passed through)
     * @param why the last rule that decided, for the inspector
     */
    public record Split(long toA, long toB, long retained, String why) {
        public Split {
            Objects.requireNonNull(why, "why");
            if (toA < 0 || toB < 0 || retained < 0) {
                throw new IllegalArgumentException("split parts must be non-negative");
            }
        }

        public long total() {
            return Math.addExact(Math.addExact(toA, toB), retained);
        }
    }

    /**
     * Divide one slice's budget.
     *
     * @param a A's layers, outermost first
     * @param b B's layers, outermost first
     * @param budget the slice's joules
     * @param contactPressurePa the common contact pressure
     * @return the split; {@code toA + toB + retained == budget}
     */
    public static Split split(List<Layer> a, List<Layer> b, long budget, double contactPressurePa) {
        Objects.requireNonNull(a, "a");
        Objects.requireNonNull(b, "b");
        if (budget < 0 || !(contactPressurePa >= 0)) {
            throw new IllegalArgumentException("budget and pressure must be non-negative");
        }
        long remaining = budget;
        long toA = 0;
        long toB = 0;
        int ia = 0;
        int ib = 0;
        long leftA = a.isEmpty() ? 0 : a.get(0).workJoules();
        long leftB = b.isEmpty() ? 0 : b.get(0).workJoules();
        String why = "work exhausted";
        int guard = 0;
        while (remaining > 0) {
            if (++guard > 4 * (a.size() + b.size()) + 8) {
                why = "layer limit";
                break;
            }
            // Skip empty layers (voids) on either side: the front moves on to what is behind them.
            while (ia < a.size() && leftA == 0) {
                ia++;
                leftA = ia < a.size() ? a.get(ia).workJoules() : 0;
            }
            while (ib < b.size() && leftB == 0) {
                ib++;
                leftB = ib < b.size() ? b.get(ib).workJoules() : 0;
            }
            if (ia >= a.size() || ib >= b.size()) {
                why = ia >= a.size() ? "A passed through" : "B passed through";
                break;
            }
            long yieldA = a.get(ia).yieldPa();
            long yieldB = b.get(ib).yieldPa();
            boolean aYields = contactPressurePa >= yieldA;
            boolean bYields = contactPressurePa >= yieldB;
            if (!aYields && !bYields) {
                why = "neither front yields";
                break;
            }
            boolean equal = aYields && bYields && Math.abs(yieldA - yieldB) * 10_000L
                    <= (long) EQUAL_YIELD_BASIS_POINTS * Math.max(1, Math.max(yieldA, yieldB));
            if (equal) {
                // Compliance is 1/yield: weight A by yieldB and B by yieldA. Step until either layer is crushed.
                long weightA = Math.max(1, yieldB);
                long weightB = Math.max(1, yieldA);
                long step = Math.min(remaining, capacity(leftA, leftB, weightA, weightB));
                long shareA = roundedShare(step, weightA, weightA + weightB);
                shareA = Math.min(shareA, Math.min(step, leftA));
                long shareB = Math.min(step - shareA, leftB);
                if (shareA + shareB == 0) {
                    shareA = Math.min(step, leftA);
                }
                toA += shareA;
                toB += shareB;
                leftA -= shareA;
                leftB -= shareB;
                remaining -= shareA + shareB;
                why = "equal fronts share by compliance";
            } else if (aYields && (!bYields || yieldA < yieldB)) {
                long step = Math.min(remaining, leftA);
                toA += step;
                leftA -= step;
                remaining -= step;
                why = "A's front is weaker";
            } else {
                long step = Math.min(remaining, leftB);
                toB += step;
                leftB -= step;
                remaining -= step;
                why = "B's front is weaker";
            }
        }
        return new Split(toA, toB, remaining, why);
    }

    /** {@code step * weight / total}, rounded half up (the odd joule of an even split goes to A). */
    private static long roundedShare(long step, long weight, long total) {
        java.math.BigInteger product = java.math.BigInteger.valueOf(step)
                .multiply(java.math.BigInteger.valueOf(weight));
        java.math.BigInteger[] qr = product.divideAndRemainder(java.math.BigInteger.valueOf(total));
        long q = qr[0].longValueExact();
        return qr[1].shiftLeft(1).compareTo(java.math.BigInteger.valueOf(total)) >= 0 ? q + 1 : q;
    }

    /** The largest step both layers can take at the compliance ratio before one of them is crushed. */
    private static long capacity(long leftA, long leftB, long weightA, long weightB) {
        long total = weightA + weightB;
        // leftA / (weightA/total) and leftB / (weightB/total), whichever is smaller.
        double byA = (double) leftA * total / weightA;
        double byB = (double) leftB * total / weightB;
        double cap = Math.min(byA, byB);
        return cap >= Long.MAX_VALUE ? Long.MAX_VALUE : Math.max(1, (long) Math.floor(cap));
    }
}
