package dev.voidcraft.model.environment;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Reads {@code voidcraft-environment.properties}. An unknown key, a bad value, or a newer version
 * refuses the whole file by name. A missing key keeps {@link EnvironmentTuning#defaults()}.
 * Nothing is clamped.
 */
public final class EnvironmentTuningParser {

    /** The largest file a loader should read, bytes. */
    public static final int MAX_FILE_BYTES = 16 * 1024;

    private static final Set<String> KEYS = Set.of(
            "version",
            "enabled",
            "degrees_per_solar",
            "comfort_celsius",
            "hull_time_constant_seconds",
            "interior_time_constant_seconds",
            "warm_celsius",
            "warning_celsius",
            "strain_celsius",
            "damage_celsius",
            "max_celsius",
            "shield_watts_at_one_solar",
            "shield_thermal_permille",
            "shield_radiation_permille",
            "hull_attenuation_permille",
            "dose_nanogray_per_solar_second",
            "notice_dose_nanogray",
            "strain_dose_nanogray",
            "harm_dose_nanogray",
            "acute_nanogray_per_second",
            "sample_interval_ticks",
            "ships_per_tick",
            "warning_interval_ticks",
            "strain_interval_ticks",
            "damage_interval_ticks",
            "warning_health",
            "strain_health",
            "damage_health",
            "strikes_per_interval",
            "hull_energy",
            "recovery_below_nanogray_per_second",
            "dose_recovery_half_life_seconds",
            "shelters_enabled");

    private EnvironmentTuningParser() {
    }

    /**
     * Parses a property map.
     *
     * @param properties the file's keys and values
     * @return the tuning
     * @throws IllegalArgumentException naming the first bad key or value
     */
    public static EnvironmentTuning parse(Map<String, String> properties) {
        Map<String, String> values = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : properties.entrySet()) {
            String key = entry.getKey() == null ? "" : entry.getKey().trim();
            String value = entry.getValue() == null ? "" : entry.getValue().trim();
            if (values.put(key, value) != null) {
                throw new IllegalArgumentException("environment setting '" + key + "' is given twice");
            }
        }
        for (String key : new TreeSet<>(values.keySet())) {
            if (!KEYS.contains(key)) {
                throw new IllegalArgumentException("unknown environment setting '" + key + "'");
            }
        }
        String version = values.getOrDefault("version", Integer.toString(EnvironmentTuning.VERSION));
        if (!version.equals(Integer.toString(EnvironmentTuning.VERSION))) {
            throw new IllegalArgumentException(
                    "environment config version '" + version + "' is not " + EnvironmentTuning.VERSION);
        }
        EnvironmentTuning defaults = EnvironmentTuning.defaults();
        return new EnvironmentTuning(
                flag(values, "enabled", defaults.enabled()),
                decimal(values, "degrees_per_solar", defaults.degreesPerSolar()),
                decimal(values, "comfort_celsius", defaults.comfortCelsius()),
                decimal(values, "hull_time_constant_seconds", defaults.hullTimeConstantSeconds()),
                decimal(values, "interior_time_constant_seconds", defaults.interiorTimeConstantSeconds()),
                decimal(values, "warm_celsius", defaults.warmCelsius()),
                decimal(values, "warning_celsius", defaults.warningCelsius()),
                decimal(values, "strain_celsius", defaults.strainCelsius()),
                decimal(values, "damage_celsius", defaults.damageCelsius()),
                decimal(values, "max_celsius", defaults.maxCelsius()),
                integer(values, "shield_watts_at_one_solar", defaults.shieldWattsAtOneSolar()),
                integer(values, "shield_thermal_permille", defaults.shieldThermalPermille()),
                integer(values, "shield_radiation_permille", defaults.shieldRadiationPermille()),
                integer(values, "hull_attenuation_permille", defaults.hullAttenuationPermille()),
                integer(values, "dose_nanogray_per_solar_second", defaults.doseNanoGrayPerSolarSecond()),
                longInteger(values, "notice_dose_nanogray", defaults.noticeDoseNanoGray()),
                longInteger(values, "strain_dose_nanogray", defaults.strainDoseNanoGray()),
                longInteger(values, "harm_dose_nanogray", defaults.harmDoseNanoGray()),
                integer(values, "acute_nanogray_per_second", defaults.acuteNanoGrayPerSecond()),
                integer(values, "sample_interval_ticks", defaults.sampleIntervalTicks()),
                integer(values, "ships_per_tick", defaults.shipsPerTick()),
                integer(values, "warning_interval_ticks", defaults.warningIntervalTicks()),
                integer(values, "strain_interval_ticks", defaults.strainIntervalTicks()),
                integer(values, "damage_interval_ticks", defaults.damageIntervalTicks()),
                integer(values, "warning_health", defaults.warningHealth()),
                integer(values, "strain_health", defaults.strainHealth()),
                integer(values, "damage_health", defaults.damageHealth()),
                integer(values, "strikes_per_interval", defaults.strikesPerInterval()),
                integer(values, "hull_energy", defaults.hullEnergy()),
                integer(values, "recovery_below_nanogray_per_second", defaults.recoveryBelowNanoGrayPerSecond()),
                decimal(values, "dose_recovery_half_life_seconds", defaults.doseRecoveryHalfLifeSeconds()),
                flag(values, "shelters_enabled", defaults.sheltersEnabled()));
    }

    private static boolean flag(Map<String, String> values, String key, boolean fallback) {
        String raw = values.get(key);
        if (raw == null) {
            return fallback;
        }
        String normalized = raw.toLowerCase(Locale.ROOT);
        if (normalized.equals("true")) {
            return true;
        }
        if (normalized.equals("false")) {
            return false;
        }
        throw new IllegalArgumentException("environment setting '" + key + "' must be true or false");
    }

    private static double decimal(Map<String, String> values, String key, double fallback) {
        String raw = values.get(key);
        if (raw == null) {
            return fallback;
        }
        try {
            double parsed = Double.parseDouble(raw);
            if (!Double.isFinite(parsed)) {
                throw new NumberFormatException(raw);
            }
            return parsed;
        } catch (NumberFormatException failed) {
            throw new IllegalArgumentException("environment setting '" + key + "' is not a number");
        }
    }

    private static int integer(Map<String, String> values, String key, int fallback) {
        String raw = values.get(key);
        if (raw == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException failed) {
            throw new IllegalArgumentException("environment setting '" + key + "' is not an integer");
        }
    }

    private static long longInteger(Map<String, String> values, String key, long fallback) {
        String raw = values.get(key);
        if (raw == null) {
            return fallback;
        }
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException failed) {
            throw new IllegalArgumentException("environment setting '" + key + "' is not an integer");
        }
    }
}
