package dev.voidcraft.application.time;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * How fast Voidcraft's simulation runs against the server tick, in exact thousandths.
 *
 * <p>Developer tooling only (ADR-0059): {@code /voidcraftdev timescale}. The value is held as an
 * integer number of thousandths rather than a {@code double} so that {@link SimulationClock}'s
 * accumulator is exact: 0.5 steps every second server tick, 0.25 every fourth and 0.1 every tenth,
 * forever, with no drift for a long run to reveal.
 *
 * <p>The range stops at {@code 1.0}. A scale above one would have to run the P0 to P10 pipeline
 * more than once per server tick, and Valkyrien Skies integrates a hull only between server ticks:
 * the second pass would read the same physics results as the first and publish a second actuator
 * frame nothing had consumed yet. That is not a faster simulation, so it is refused rather than
 * offered.
 *
 * @param thousandths the scale times one thousand, from {@link #MIN_THOUSANDTHS} to {@link #MAX_THOUSANDTHS}
 */
public record SimulationTimescale(int thousandths) {

    /** One simulation step per ten server ticks. */
    public static final int MIN_THOUSANDTHS = 100;

    /** One simulation step per server tick: the production rate. */
    public static final int MAX_THOUSANDTHS = 1000;

    /** The production rate, and the rate every server starts at. */
    public static final SimulationTimescale NORMAL = new SimulationTimescale(MAX_THOUSANDTHS);

    public SimulationTimescale {
        if (thousandths < MIN_THOUSANDTHS || thousandths > MAX_THOUSANDTHS) {
            throw new IllegalArgumentException(
                    "timescale must be from 0.1 to 1.0 in thousandths, got " + thousandths + "/1000");
        }
    }

    /**
     * Parses what a developer typed.
     *
     * @param text a decimal from {@code 0.1} to {@code 1.0} with at most three decimal places
     * @return the scale
     * @throws IllegalArgumentException with a message fit to show the developer
     */
    public static SimulationTimescale parse(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("expected a timescale from 0.1 to 1.0, e.g. 0.25");
        }
        BigDecimal value;
        try {
            value = new BigDecimal(text.trim());
        } catch (NumberFormatException notANumber) {
            throw new IllegalArgumentException(
                    "'" + text + "' is not a number; expected a timescale from 0.1 to 1.0, e.g. 0.25");
        }
        if (value.compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException("timescale " + text + " is above 1.0; speeding the "
                    + "simulation up is not supported (Valkyrien Skies integrates a hull once per "
                    + "server tick), so the range is 0.1 to 1.0");
        }
        if (value.compareTo(new BigDecimal("0.1")) < 0) {
            throw new IllegalArgumentException("timescale " + text + " is below 0.1; the range is 0.1 to 1.0");
        }
        BigDecimal thousandths = value.movePointRight(3);
        if (thousandths.stripTrailingZeros().scale() > 0) {
            throw new IllegalArgumentException("timescale " + text
                    + " has more than three decimal places; use e.g. 0.125");
        }
        return new SimulationTimescale(thousandths.intValueExact());
    }

    /**
     * Whether this is the production rate.
     *
     * @return true at {@code 1.0}
     */
    public boolean isNormal() {
        return thousandths == MAX_THOUSANDTHS;
    }

    /**
     * The scale as a developer would type it: {@code 0.25}, {@code 0.1}, {@code 1.0}.
     *
     * @return the decimal text, with at least one decimal place
     */
    public String decimal() {
        BigDecimal value = BigDecimal.valueOf(thousandths, 3).stripTrailingZeros();
        if (value.scale() < 1) {
            value = value.setScale(1, RoundingMode.UNNECESSARY);
        }
        return value.toPlainString();
    }

    @Override
    public String toString() {
        return decimal() + "x";
    }
}
