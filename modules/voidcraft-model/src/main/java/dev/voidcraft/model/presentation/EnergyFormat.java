package dev.voidcraft.model.presentation;

import java.util.Locale;

/**
 * The one compact formatter for large energies and powers on a console or tooltip (ADR-0174 §4).
 *
 * <p>A strategic shield face holds 375,000 EU overcharged per emitter and a strategic plant declares hundreds of
 * kilowatts, so a raw integer no longer fits the console columns it was laid out for. Below 10,000 a value is shown
 * whole with thousands separators ({@code 9,999 W}); above it, to one decimal in the next unit that keeps it under a
 * thousand ({@code 16.4 kW}, {@code 375 kEU}, {@code 1.5 GW}), never truncated and never in scientific notation.
 * Every bar stays fed by permille; this only formats the numbers printed beside them.
 */
public final class EnergyFormat {

    private static final String[] PREFIXES = {"", "k", "M", "G", "T", "P", "E"};

    private EnergyFormat() {
    }

    /**
     * @param watts a power in watts
     * @return the power as a crew reads it, for example {@code 65.5 kW}
     */
    public static String watts(long watts) {
        return compact(watts, "W");
    }

    /**
     * @param energy an energy in EU
     * @return the energy as a crew reads it, for example {@code 375 kEU}
     */
    public static String energy(long energy) {
        return compact(energy, "EU");
    }

    /**
     * @param value any whole number
     * @return it with thousands separators, for example {@code 250,000}
     */
    public static String grouped(long value) {
        return String.format(Locale.ROOT, "%,d", value);
    }

    static String compact(long value, String unit) {
        double magnitude = Math.abs((double) value);
        if (magnitude < 10_000) {
            return grouped(value) + " " + unit;
        }
        int prefix = 0;
        double scaled = magnitude;
        while (prefix + 1 < PREFIXES.length && Math.round(scaled * 10) / 10.0 >= 1000) {
            scaled /= 1000;
            prefix++;
        }
        double rounded = Math.round(scaled * 10) / 10.0;
        String number = rounded == Math.rint(rounded)
                ? Long.toString((long) rounded)
                : String.format(Locale.ROOT, "%.1f", rounded);
        return (value < 0 ? "-" : "") + number + " " + PREFIXES[prefix] + unit;
    }
}
