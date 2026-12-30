package dev.voidcraft.model.environment;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Reads {@code voidcraft-environment.properties}. An unknown key, a bad value, or a newer version refuses the whole
 * file by name. A missing key keeps {@link EnvironmentTuning#defaults()}. Nothing is clamped.
 *
 * <p>Schema 1 is still read (issue #1055): its keys for the flat shield block, the fixed hull energy and the
 * component wear ladder describe shortcuts the engine no longer has, so they are accepted and ignored, and
 * {@link #retiredKeys} names them for the server log. Every other schema 1 key means what it meant.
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
            "hull_attenuation_permille",
            "dose_nanogray_per_solar_second",
            "notice_dose_nanogray",
            "strain_dose_nanogray",
            "harm_dose_nanogray",
            "acute_nanogray_per_second",
            "sample_interval_ticks",
            "ships_per_tick",
            "recovery_below_nanogray_per_second",
            "dose_recovery_half_life_seconds",
            "shelters_enabled",
            "thermal_energy_per_cell_solar_second",
            "ionizing_energy_per_cell_solar_second",
            "exposure_window_seconds",
            "rays_per_sample",
            "radiation_halving_cost",
            "room_energy_per_degree",
            "survey_reads_per_tick");

    /** Schema 1 keys for shortcuts the engine no longer has: read, ignored, and logged. */
    private static final Set<String> RETIRED = Set.of(
            "shield_watts_at_one_solar",
            "shield_thermal_permille",
            "shield_radiation_permille",
            "warning_interval_ticks",
            "strain_interval_ticks",
            "damage_interval_ticks",
            "warning_health",
            "strain_health",
            "damage_health",
            "strikes_per_interval",
            "hull_energy");

    private EnvironmentTuningParser() {
    }

    /**
     * The retired schema 1 keys a file carries, sorted, so the loader can say they were ignored.
     *
     * @param properties the file's keys and values
     * @return the retired keys present, possibly empty
     */
    public static List<String> retiredKeys(Map<String, String> properties) {
        TreeSet<String> found = new TreeSet<>();
        for (String key : properties.keySet()) {
            String trimmed = key == null ? "" : key.trim();
            if (RETIRED.contains(trimmed)) {
                found.add(trimmed);
            }
        }
        return List.copyOf(found);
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
        String version = values.getOrDefault("version", Integer.toString(EnvironmentTuning.VERSION));
        boolean legacy = version.equals("1");
        if (!legacy && !version.equals(Integer.toString(EnvironmentTuning.VERSION))) {
            throw new IllegalArgumentException(
                    "environment config version '" + version + "' is not 1 or " + EnvironmentTuning.VERSION);
        }
        for (String key : new TreeSet<>(values.keySet())) {
            if (KEYS.contains(key)) {
                continue;
            }
            if (legacy && RETIRED.contains(key)) {
                values.remove(key);
                continue;
            }
            throw new IllegalArgumentException("unknown environment setting '" + key + "'");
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
                integer(values, "hull_attenuation_permille", defaults.hullAttenuationPermille()),
                integer(values, "dose_nanogray_per_solar_second", defaults.doseNanoGrayPerSolarSecond()),
                longInteger(values, "notice_dose_nanogray", defaults.noticeDoseNanoGray()),
                longInteger(values, "strain_dose_nanogray", defaults.strainDoseNanoGray()),
                longInteger(values, "harm_dose_nanogray", defaults.harmDoseNanoGray()),
                integer(values, "acute_nanogray_per_second", defaults.acuteNanoGrayPerSecond()),
                integer(values, "sample_interval_ticks", defaults.sampleIntervalTicks()),
                integer(values, "ships_per_tick", defaults.shipsPerTick()),
                integer(values, "recovery_below_nanogray_per_second", defaults.recoveryBelowNanoGrayPerSecond()),
                decimal(values, "dose_recovery_half_life_seconds", defaults.doseRecoveryHalfLifeSeconds()),
                flag(values, "shelters_enabled", defaults.sheltersEnabled()),
                decimal(values, "thermal_energy_per_cell_solar_second", defaults.thermalEnergyPerCellSolarSecond()),
                decimal(values, "ionizing_energy_per_cell_solar_second",
                        defaults.ionizingEnergyPerCellSolarSecond()),
                decimal(values, "exposure_window_seconds", defaults.exposureWindowSeconds()),
                integer(values, "rays_per_sample", defaults.raysPerSample()),
                decimal(values, "radiation_halving_cost", defaults.radiationHalvingCost()),
                decimal(values, "room_energy_per_degree", defaults.roomEnergyPerDegree()),
                integer(values, "survey_reads_per_tick", defaults.surveyReadsPerTick()));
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
