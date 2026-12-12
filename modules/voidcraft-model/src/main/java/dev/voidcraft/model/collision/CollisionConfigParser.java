package dev.voidcraft.model.collision;

import dev.voidcraft.model.gravity.DamperRatings;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Reads {@code voidcraft-collision.properties} (Issue #660). An unknown key, a bad value, a value above a ceiling, a
 * newer version, or a gate turned on before its implementation exists refuses the whole file by name; the caller then
 * keeps collisions off. Nothing is clamped and nothing falls back to "on". A key left out takes its default: every
 * implemented gate on ({@link CollisionConfig#DEFAULT_GATES}, owner decision D-18) and, with no calibration keys,
 * {@link CollisionCalibration#SURVIVAL_DEFAULT}.
 *
 * <pre>
 * version=1
 * gate.shipTerrainDamage=false          (one line per {@link CollisionGate})
 * dimension.overworld=true              (and dimension.space)
 * caps.max_joules_per_episode=...       caps.max_cells_per_patch=...   caps.max_pending_per_ship=...
 * caps.max_pending_server=...           caps.max_impact_speed=...
 * caps.shock_permille=...
 * calibration.version=1                 (the four calibration keys: all or none, max_eu optional)
 * calibration.eu_per_rate=1             calibration.joules_per_rate=1000   calibration.max_eu=...
 * </pre>
 */
public final class CollisionConfigParser {

    /** The largest file the loader reads, bytes. A larger file is refused unread. */
    public static final int MAX_FILE_BYTES = 64 * 1024;
    /** The default saturation bound while a calibration names none, EU. */
    public static final long DEFAULT_MAX_EU = 1_000_000_000L;

    private static final String GATE = "gate.";
    private static final String DIMENSION = "dimension.";
    private static final Set<String> OTHER_KEYS = Set.of("version", "caps.max_joules_per_episode",
            "caps.max_cells_per_patch", "caps.max_pending_per_ship", "caps.max_pending_server",
            "caps.max_impact_speed", "calibration.version", "calibration.eu_per_rate", "calibration.joules_per_rate",
            "calibration.max_eu", "caps.shock_permille", "damper.standard_acceleration",
            "damper.capital_acceleration", "damper.standard_pulse", "damper.capital_pulse",
            "damper.recovery_permille", "damper.transient_joules");

    private CollisionConfigParser() {
    }

    /**
     * @param properties the file's keys and values
     * @param implemented the gates whose behaviour exists in this build; turning on any other is refused
     * @return the configuration they name, the defaults for every key left out
     * @throws IllegalArgumentException naming the first bad key or value
     */
    public static CollisionConfig parse(Map<String, String> properties, Set<CollisionGate> implemented) {
        Map<String, String> values = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : properties.entrySet()) {
            String key = entry.getKey().trim();
            if (values.put(key, entry.getValue().trim()) != null) {
                throw new IllegalArgumentException("collision setting '" + key + "' is given twice");
            }
        }
        for (String key : new TreeSet<>(values.keySet())) {
            if (!known(key)) {
                throw new IllegalArgumentException("unknown collision setting '" + key + "'");
            }
        }
        String version = values.getOrDefault("version", String.valueOf(CollisionConfig.VERSION));
        if (!version.equals(String.valueOf(CollisionConfig.VERSION))) {
            throw new IllegalArgumentException("collision config version '" + version + "' is not "
                    + CollisionConfig.VERSION + (isNewer(version) ? "; it was written by a newer build" : ""));
        }
        Set<CollisionGate> gates = EnumSet.noneOf(CollisionGate.class);
        for (CollisionGate gate : CollisionGate.values()) {
            if (flag(values, GATE + gate.key(),
                    CollisionConfig.DEFAULT_GATES.contains(gate) && implemented.contains(gate))) {
                if (!implemented.contains(gate)) {
                    throw new IllegalArgumentException("gate " + gate.key() + " cannot be turned on: its behaviour ("
                            + gate.owner() + ") is not in this build");
                }
                gates.add(gate);
            }
        }
        Set<CollisionDimension> dimensions = EnumSet.noneOf(CollisionDimension.class);
        for (CollisionDimension dimension : CollisionDimension.values()) {
            if (flag(values, DIMENSION + dimension.key(), true)) {
                dimensions.add(dimension);
            }
        }
        CollisionCaps defaults = CollisionCaps.DEFAULTS;
        CollisionCaps caps = new CollisionCaps(
                whole(values, "caps.max_joules_per_episode", defaults.maxJoulesPerEpisode()),
                (int) bounded(values, "caps.max_cells_per_patch", defaults.maxCellsPerPatch()),
                (int) bounded(values, "caps.max_pending_per_ship", defaults.maxPendingEpisodesPerShip()),
                (int) bounded(values, "caps.max_pending_server", defaults.maxPendingEpisodesServer()),
                decimal(values, "caps.max_impact_speed", defaults.maxImpactSpeed()),
                (int) bounded(values, "caps.shock_permille", defaults.shockPermille()));
        DamperRatings damperDefaults = DamperRatings.DEFAULTS;
        DamperRatings dampers = new DamperRatings(
                decimal(values, "damper.standard_acceleration", damperDefaults.standardAcceleration()),
                decimal(values, "damper.capital_acceleration", damperDefaults.capitalAcceleration()),
                decimal(values, "damper.standard_pulse", damperDefaults.standardPulse()),
                decimal(values, "damper.capital_pulse", damperDefaults.capitalPulse()),
                (int) bounded(values, "damper.recovery_permille", damperDefaults.recoveryPermillePerSecond()),
                whole(values, "damper.transient_joules", damperDefaults.transientJoulesPerMetrePerSecond()));
        return new CollisionConfig(gates, dimensions, caps, calibration(values), dampers);
    }

    private static boolean known(String key) {
        if (OTHER_KEYS.contains(key)) {
            return true;
        }
        if (key.startsWith(GATE)) {
            return CollisionGate.byKey(key.substring(GATE.length())).isPresent();
        }
        if (key.startsWith(DIMENSION)) {
            for (CollisionDimension dimension : CollisionDimension.values()) {
                if (key.equals(DIMENSION + dimension.key())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isNewer(String version) {
        try {
            return Long.parseLong(version) > CollisionConfig.VERSION;
        } catch (NumberFormatException notANumber) {
            return false;
        }
    }

    private static Optional<CollisionCalibration> calibration(Map<String, String> values) {
        String[] required = {"calibration.version", "calibration.eu_per_rate", "calibration.joules_per_rate"};
        boolean any = values.containsKey("calibration.max_eu");
        for (String key : required) {
            any |= values.containsKey(key);
        }
        if (!any) {
            return Optional.of(CollisionCalibration.SURVIVAL_DEFAULT);
        }
        for (String key : required) {
            if (!values.containsKey(key)) {
                throw new IllegalArgumentException("a calibration needs " + String.join(", ", required)
                        + "; " + key + " is missing");
            }
        }
        long version = whole(values, "calibration.version", 0);
        if (version > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("calibration.version is too large: " + version);
        }
        return Optional.of(new CollisionCalibration((int) version, whole(values, "calibration.eu_per_rate", 0),
                whole(values, "calibration.joules_per_rate", 0),
                whole(values, "calibration.max_eu", DEFAULT_MAX_EU)));
    }

    private static boolean flag(Map<String, String> values, String key, boolean fallback) {
        String value = values.get(key);
        if (value == null) {
            return fallback;
        }
        String word = value.toLowerCase(Locale.ROOT);
        if (!word.equals("true") && !word.equals("false")) {
            throw new IllegalArgumentException(key + " must be true or false, got '" + value + "'");
        }
        return word.equals("true");
    }

    private static long whole(Map<String, String> values, String key, long fallback) {
        String value = values.get(key);
        if (value == null) {
            return fallback;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException bad) {
            throw new IllegalArgumentException(key + " must be a whole number, got '" + value + "'", bad);
        }
    }

    private static long bounded(Map<String, String> values, String key, long fallback) {
        long value = whole(values, key, fallback);
        if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(key + " is out of range: " + value);
        }
        return value;
    }

    private static double decimal(Map<String, String> values, String key, double fallback) {
        String value = values.get(key);
        if (value == null) {
            return fallback;
        }
        try {
            double parsed = Double.parseDouble(value);
            if (!Double.isFinite(parsed)) {
                throw new IllegalArgumentException(key + " must be finite, got '" + value + "'");
            }
            return parsed;
        } catch (NumberFormatException bad) {
            throw new IllegalArgumentException(key + " must be a number, got '" + value + "'", bad);
        }
    }
}
