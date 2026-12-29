package dev.voidcraft.bootstrap.warp;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;
import java.util.Properties;

/**
 * {@code config/voidcraft-warp.properties} (Issue #43, ADR-0171 D8): the operator's warp switches.
 *
 * <ul>
 *   <li>{@code enabled} (default true): whether ships may arm a warp. {@code -Dvoidcraft.warp=off} turns it off
 *       regardless. A warp already under way is always finished or recovered.</li>
 *   <li>{@code seconds_per_light_year} (default 30, 1 to 600): a standard coil's transit time a light-year. A live
 *       check or a small server sets it lower.</li>
 *   <li>{@code arrival_standoff_metres} (default 120000, 20000 to 1000000): how far short of the destination star,
 *       along the lane, she drops out.</li>
 *   <li>{@code arrival_speed} (default 120, 0 to 400): the speed she drops out at, m/s, along the lane.</li>
 *   <li>{@code half_turn_seconds} (default 15, 4 to 60) and {@code turn_bank_degrees} (default 10, 0 to 25): her swing
 *       onto her lane as her field charges.</li>
 *   <li>{@code transwarp_speed} (default 3) and {@code riptide_speed} (default 1), 1 to 20: how many times faster
 *       than an ordinary warp each is.</li>
 * </ul>
 * An unreadable file or value keeps the defaults and says so.
 *
 * @param enabled whether warp may be armed
 * @param secondsPerLightYear a standard coil's transit seconds a light-year
 * @param arrivalStandoffMetres how far short of the star an arrival is placed
 * @param arrivalSpeed her speed at drop-out, m/s
 * @param halfTurnSeconds how long she takes to swing half round onto her lane while her field charges; less for a
 *     smaller turn, and never longer than the charge
 * @param turnBankDegrees the most she leans into that swing
 * @param transwarpSpeed how many times faster than an ordinary warp transwarp is
 * @param riptideSpeed how many times faster than an ordinary warp Riptide is
 * @param origin where these values came from, for {@code /vcadmin warp status}
 */
public record WarpConfig(boolean enabled, double secondsPerLightYear, double arrivalStandoffMetres,
        double arrivalSpeed, double halfTurnSeconds, double turnBankDegrees, double transwarpSpeed,
        double riptideSpeed, String origin) {

    /** The file's name under the config directory. */
    public static final String FILE = "voidcraft-warp.properties";

    public WarpConfig {
        Objects.requireNonNull(origin, "origin");
    }

    /** @return the defaults */
    public static WarpConfig defaults() {
        return new WarpConfig(!switchedOff(), 30.0, 120_000.0, 120.0, 15.0, 10.0, 3.0, 1.0, "defaults");
    }

    /**
     * @param configDirectory the server's config directory
     * @return the file's values, or the defaults
     */
    public static WarpConfig load(Path configDirectory) {
        Path file = configDirectory.resolve(FILE);
        if (!Files.exists(file)) {
            return defaults();
        }
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IOException | IllegalArgumentException unreadable) {
            return new WarpConfig(!switchedOff(), 30.0, 120_000.0, 120.0, 15.0, 10.0, 3.0, 1.0,
                    FILE + " is unreadable (" + unreadable.getMessage() + "); defaults kept");
        }
        boolean enabled = !"false".equalsIgnoreCase(properties.getProperty("enabled", "true").trim())
                && !switchedOff();
        double seconds = bounded(properties, "seconds_per_light_year", 30.0, 1.0, 600.0);
        double standoff = bounded(properties, "arrival_standoff_metres", 120_000.0, 20_000.0, 1_000_000.0);
        double speed = bounded(properties, "arrival_speed", 120.0, 0.0, 400.0);
        double halfTurn = bounded(properties, "half_turn_seconds", 15.0, 4.0, 60.0);
        double bank = bounded(properties, "turn_bank_degrees", 10.0, 0.0, 25.0);
        double transwarp = bounded(properties, "transwarp_speed", 3.0, 1.0, 20.0);
        double riptide = bounded(properties, "riptide_speed", 1.0, 1.0, 20.0);
        return new WarpConfig(enabled, seconds, standoff, speed, halfTurn, bank, transwarp, riptide,
                FILE + (switchedOff() ? " (and -Dvoidcraft.warp=off)" : ""));
    }

    /**
     * How long a trip lasts by one way.
     *
     * @param ticks an ordinary warp's ticks
     * @param way which way she goes
     * @return its ticks; never so short that her going and her coming overlap
     */
    public long transitTicks(long ticks, dev.voidcraft.model.warp.Warp.Kind way) {
        return switch (way) {
            case NORMAL -> ticks;
            case TRANSWARP -> Math.max(MIN_TICKS, (long) Math.ceil(ticks / transwarpSpeed));
            case RIPTIDE -> Math.max(MIN_TICKS, (long) Math.ceil(ticks / riptideSpeed));
        };
    }

    /** The shortest transwarp or Mix: 6 s. */
    private static final long MIN_TICKS = 120;

    private static boolean switchedOff() {
        String flag = System.getProperty("voidcraft.warp", "on").trim().toLowerCase(Locale.ROOT);
        return flag.equals("off") || flag.equals("false");
    }

    private static double bounded(Properties properties, String key, double fallback, double min, double max) {
        String text = properties.getProperty(key);
        if (text == null) {
            return fallback;
        }
        try {
            double value = Double.parseDouble(text.trim());
            return Double.isFinite(value) && value >= min && value <= max ? value : fallback;
        } catch (NumberFormatException wrong) {
            return fallback;
        }
    }
}
