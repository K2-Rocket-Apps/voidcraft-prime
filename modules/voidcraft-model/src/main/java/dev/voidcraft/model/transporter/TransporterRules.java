package dev.voidcraft.model.transporter;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * A server's transporter rules (ADR-0152 Amendment 9, plan sections 11 and 16, decision D-12): whether hostile ships
 * may be boarded, during a match and outside one, and whether involuntary transport is on. Read from
 * {@code config/voidcraft-transporter.properties}, version 1; an unknown key or a bad value is refused by name, and the
 * server keeps these defaults rather than guess.
 *
 * @param boarding who may board whom outside a match
 * @param matchBoarding who may board whom during a match
 * @param involuntary whether involuntary transport may be used at all (off by default)
 * @param involuntaryWarningTicks how long a target is warned before an involuntary transport commits, at least
 *     {@link #INVOLUNTARY_WARNING_FLOOR}
 */
public record TransporterRules(Boarding boarding, Boarding matchBoarding, boolean involuntary,
        int involuntaryWarningTicks) {

    /** The file's version. */
    public static final int VERSION = 1;
    /** The least warning an involuntary transport gives, ticks (plan section 11.4). */
    public static final int INVOLUNTARY_WARNING_FLOOR = 48;
    /** The warning by default, ticks. */
    public static final int INVOLUNTARY_WARNING_DEFAULT = 64;

    /** Who may be boarded. */
    public enum Boarding {
        /** Nobody. */
        OFF,
        /** Only a ship of an opposing match side. */
        OPPOSING_SIDES,
        /** Any ship that is not friendly. */
        ON
    }

    /** The defaults: boarding only between opposing sides, none during a Fleet Battle, involuntary off. */
    public static final TransporterRules DEFAULTS = new TransporterRules(Boarding.OPPOSING_SIDES, Boarding.OFF, false,
            INVOLUNTARY_WARNING_DEFAULT);

    private static final Set<String> KEYS = Set.of("version", "boarding", "boarding.match", "involuntary",
            "involuntary.warning_ticks");

    public TransporterRules {
        Objects.requireNonNull(boarding, "boarding");
        Objects.requireNonNull(matchBoarding, "matchBoarding");
        if (involuntaryWarningTicks < INVOLUNTARY_WARNING_FLOOR) {
            throw new IllegalArgumentException("an involuntary transport warns at least " + INVOLUNTARY_WARNING_FLOOR
                    + " ticks, got " + involuntaryWarningTicks);
        }
    }

    /**
     * @param properties the file's keys and values
     * @return the rules they name, the defaults for every key left out
     * @throws IllegalArgumentException naming the first bad key or value
     */
    public static TransporterRules parse(Map<String, String> properties) {
        Map<String, String> values = new LinkedHashMap<>();
        properties.forEach((key, value) -> values.put(key.trim(), value.trim()));
        for (String key : values.keySet()) {
            if (!KEYS.contains(key)) {
                throw new IllegalArgumentException("unknown transporter rule '" + key + "'");
            }
        }
        String version = values.getOrDefault("version", String.valueOf(VERSION));
        if (!version.equals(String.valueOf(VERSION))) {
            throw new IllegalArgumentException("transporter rules version " + version + " is not " + VERSION);
        }
        Boarding boarding = boarding(values, "boarding", DEFAULTS.boarding());
        Boarding match = boarding(values, "boarding.match", DEFAULTS.matchBoarding());
        String involuntary = values.getOrDefault("involuntary", "false").toLowerCase(Locale.ROOT);
        if (!involuntary.equals("true") && !involuntary.equals("false")) {
            throw new IllegalArgumentException("involuntary must be true or false, got '" + involuntary + "'");
        }
        int warning;
        try {
            warning = Integer.parseInt(values.getOrDefault("involuntary.warning_ticks",
                    String.valueOf(INVOLUNTARY_WARNING_DEFAULT)));
        } catch (NumberFormatException bad) {
            throw new IllegalArgumentException("involuntary.warning_ticks must be a whole number", bad);
        }
        return new TransporterRules(boarding, match, involuntary.equals("true"), warning);
    }

    private static Boarding boarding(Map<String, String> values, String key, Boarding fallback) {
        String value = values.get(key);
        if (value == null) {
            return fallback;
        }
        try {
            return Boarding.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException bad) {
            throw new IllegalArgumentException(key + " must be OFF, OPPOSING_SIDES or ON, got '" + value + "'", bad);
        }
    }
}
