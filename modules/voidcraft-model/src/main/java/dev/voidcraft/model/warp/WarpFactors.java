package dev.voidcraft.model.warp;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;

/**
 * ADR-0185: warp factors 1 to 9. A factor is how fast her crew asks the drive to go; her coils' class says how high she
 * can ask, and a drive core of a lower class holds Transwarp and Riptide lower still. Each class's top factor flies at
 * exactly that class's coil speed ({@link WarpCoilRatings}), so a ship at her top factor goes as fast as ships went
 * before factors existed. A lower factor goes slower and sustains the bubble on less power, with the square of the
 * speed.
 */
public final class WarpFactors {

    /** The lowest factor. */
    public static final int MIN = 1;
    /** The highest factor. */
    public static final int MAX = 9;

    /** Each factor's speed against a standard coil's light-year in 30 s, factor 1 first. */
    private static final double[] SPEEDS = {0.3, 0.5, 0.7, 0.85, 1.0, 1.2, 1.4, 1.7, 2.0};

    private WarpFactors() {
    }

    /**
     * @param factor 1 to 9
     * @return how fast that factor flies, against a standard coil's light-year in 30 s
     * @throws IllegalArgumentException outside 1 to 9
     */
    public static double speed(int factor) {
        if (factor < MIN || factor > MAX) {
            throw new IllegalArgumentException("a warp factor is 1 to 9, got " + factor);
        }
        return SPEEDS[factor - 1];
    }

    /**
     * @param coils the class of her coils (the lowest that works, when they differ)
     * @return the highest factor they reach: light 3, standard 5, capital 7, supercapital 8, strategic 9
     */
    public static int top(ComponentGrade coils) {
        return switch (Objects.requireNonNull(coils, "coils")) {
            case LIGHT -> 3;
            case STANDARD -> 5;
            case CAPITAL -> 7;
            case SUPERCAPITAL -> 8;
            case STRATEGIC -> 9;
        };
    }

    /**
     * @param factor the factor she flies at, 1 to 9
     * @param coils her coils' class
     * @return the share of her coils' rated sustain she draws at that factor: the square of its speed over her top's
     */
    public static double sustainScale(int factor, ComponentGrade coils) {
        double ratio = speed(factor) / speed(top(coils));
        return ratio * ratio;
    }

    /**
     * @param asked the factor asked for; zero or less means her top
     * @param top the highest she can reach
     * @return the factor she flies at: between 1 and her top
     */
    public static int clamp(int asked, int top) {
        int ceiling = Math.max(MIN, Math.min(MAX, top));
        if (asked == 0) {
            return ceiling;
        }
        return Math.max(MIN, Math.min(ceiling, asked));
    }
}
