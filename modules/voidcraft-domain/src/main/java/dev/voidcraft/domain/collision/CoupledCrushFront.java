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
 *   <li>if neither patch reaches its own yield pressure, neither deforms: the remaining work is not deformation
 *   (it stays as rebound or retained motion) and is returned as {@link Split#retained};</li>
 *   <li>otherwise the front that yields at the lower force deforms and absorbs work until its layer is crushed, and
 *   the next layer of that hull becomes its front;</li>
 *   <li>when both fronts yield at the same force (within {@link #EQUAL_YIELD_BASIS_POINTS}), they share by
 *   compliance, the inverse of their yield load;</li>
 *   <li>a hull with no layer left (the patch went through it) can push no further: the rest is retained.</li>
 * </ul>
 *
 * <p>Only materials, depth and the pressure on each face enter the division. The accounting uses integer
 * joules throughout, with {@code toA + toB + retained == budget} exactly.
 *
 * <p>This discretisation gives work to the lower resistance first. Equal materials under equal pressure
 * split the work evenly, with an odd joule going to A. A rigid front takes no work. Unequal areas can
 * make a narrow strut yield before a wide plate made from the same material. The discrete rule only
 * approximates simultaneous deformation when both fronts are above yield.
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
        return split(a, b, budget, contactPressurePa, contactPressurePa);
    }

    /**
     * Compare the load needed to yield each patch as a fraction of its applied load. For common
     * force F, pressure P = F / area, so yield / P = yield * area / F. In particular, spreading
     * into a wide backing can cause the narrower opposing member to fail first. Use the surveyed
     * pressure, never the cell count on this tick's page.
     */
    static Split split(List<Layer> a, List<Layer> b, long budget, double pressureA, double pressureB) {
        Objects.requireNonNull(a, "a");
        Objects.requireNonNull(b, "b");
        if (budget < 0 || !(pressureA >= 0) || !(pressureB >= 0) || !Double.isFinite(pressureA)
                || !Double.isFinite(pressureB)) {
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
            boolean aYields = pressureA >= yieldA;
            boolean bYields = pressureB >= yieldB;
            if (!aYields && !bYields) {
                why = "neither front yields";
                break;
            }
            // Scale both ratios by the lesser pressure. This keeps the weights bounded by
            // material yield and gives exactly the original comparison for equal footprints.
            double loadA = pressureA > pressureB ? yieldA * (pressureB / pressureA) : yieldA;
            double loadB = pressureB > pressureA ? yieldB * (pressureA / pressureB) : yieldB;
            boolean equal = aYields && bYields && Math.abs(loadA - loadB) * 10_000
                    <= EQUAL_YIELD_BASIS_POINTS * Math.max(loadA, loadB);
            if (equal) {
                // Share by inverse resistance until either layer is crushed.
                long weightA = Math.max(1, Math.round(loadB));
                long weightB = Math.max(1, Math.round(loadA));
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
            } else if (aYields && (!bYields || loadA < loadB)) {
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
