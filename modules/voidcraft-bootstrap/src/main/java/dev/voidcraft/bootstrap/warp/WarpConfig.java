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
 *   <li>{@code chase} (default true) and {@code chase_max_ships} (default 6, 2 to 6): ADR-0187's slipstream chase,
 *   and how many ships one shared bubble holds.</li>
 * </ul>
 * An unreadable file or value keeps the defaults and says so. ADR-0185: how fast each drive goes is the drive's own
 * table ({@code WarpDriveRatings}), and how fast a ship goes is her factor, so the {@code transwarp_speed} and
 * {@code riptide_speed} an earlier build read are ignored; a file that still names them loads, and says so.
 *
 * @param enabled whether warp may be armed
 * @param secondsPerLightYear a standard coil's transit seconds a light-year
 * @param arrivalStandoffMetres how far short of the star an arrival is placed
 * @param arrivalSpeed her speed at drop-out, m/s
 * @param halfTurnSeconds how long she takes to swing half round onto her lane while her field charges; less for a
 *     smaller turn, and never longer than the charge
 * @param turnBankDegrees the most she leans into that swing
 * @param origin where these values came from, for {@code /vcadmin warp status}
 * @param chase ADR-0187: whether a ship may chase another into her bubble ({@code chase}, and
 *     {@code -Dvoidcraft.warp.chase=off})
 * @param chaseMaxShips the most ships one shared bubble holds, its host and every ship already with it among them
 *     ({@code chase_max_ships}, 2 to 6)
 */
public record WarpConfig(boolean enabled, double secondsPerLightYear, double arrivalStandoffMetres,
        double arrivalSpeed, double halfTurnSeconds, double turnBankDegrees, String origin, boolean chase,
        int chaseMaxShips) {

    /** The file's name under the config directory. */
    public static final String FILE = "voidcraft-warp.properties";

    /** ADR-0187: the most ships one shared bubble holds by default, its host among them. */
    public static final int CHASE_MAX_SHIPS = 6;
    /** And the fewest an operator may narrow it to: the host and one chaser. */
    public static final int CHASE_MIN_SHIPS = 2;

    public WarpConfig {
        Objects.requireNonNull(origin, "origin");
        if (chaseMaxShips < CHASE_MIN_SHIPS || chaseMaxShips > CHASE_MAX_SHIPS) {
            throw new IllegalArgumentException("a shared bubble holds 2 to 6 ships, not " + chaseMaxShips);
        }
    }

    /**
     * The switches as they were before ADR-0187: the chase as {@code -Dvoidcraft.warp.chase} says, six ships a bubble.
     *
     * @param enabled whether warp is on
     * @param secondsPerLightYear seconds a light-year takes at 1.0x
     * @param arrivalStandoffMetres how far from a body an arrival stands off
     * @param arrivalSpeed the speed she comes out at, m/s
     * @param halfTurnSeconds how long a half turn onto her lane takes
     * @param turnBankDegrees how far she banks in it
     * @param origin where the values came from
     */
    public WarpConfig(boolean enabled, double secondsPerLightYear, double arrivalStandoffMetres, double arrivalSpeed,
            double halfTurnSeconds, double turnBankDegrees, String origin) {
        this(enabled, secondsPerLightYear, arrivalStandoffMetres, arrivalSpeed, halfTurnSeconds, turnBankDegrees,
                origin, !chaseSwitchedOff(), CHASE_MAX_SHIPS);
    }

    /** @return the defaults */
    public static WarpConfig defaults() {
        return new WarpConfig(!switchedOff(), 30.0, 120_000.0, 120.0, 15.0, 10.0, "defaults");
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
            return new WarpConfig(!switchedOff(), 30.0, 120_000.0, 120.0, 15.0, 10.0,
                    FILE + " is unreadable (" + unreadable.getMessage() + "); defaults kept");
        }
        boolean enabled = !"false".equalsIgnoreCase(properties.getProperty("enabled", "true").trim())
                && !switchedOff();
        double seconds = bounded(properties, "seconds_per_light_year", 30.0, 1.0, 600.0);
        double standoff = bounded(properties, "arrival_standoff_metres", 120_000.0, 20_000.0, 1_000_000.0);
        double speed = bounded(properties, "arrival_speed", 120.0, 0.0, 400.0);
        double halfTurn = bounded(properties, "half_turn_seconds", 15.0, 4.0, 60.0);
        double bank = bounded(properties, "turn_bank_degrees", 10.0, 0.0, 25.0);
        boolean oldSpeeds = properties.containsKey("transwarp_speed") || properties.containsKey("riptide_speed");
        // ADR-0187: the slipstream chase, and how many ships one shared bubble holds.
        boolean chase = !"false".equalsIgnoreCase(properties.getProperty("chase", "true").trim())
                && !chaseSwitchedOff();
        int ships = (int) bounded(properties, "chase_max_ships", CHASE_MAX_SHIPS, CHASE_MIN_SHIPS, CHASE_MAX_SHIPS);
        return new WarpConfig(enabled, seconds, standoff, speed, halfTurn, bank,
                FILE + (switchedOff() ? " (and -Dvoidcraft.warp=off)" : "")
                        + (chaseSwitchedOff() ? " (and -Dvoidcraft.warp.chase=off)" : "")
                        + (oldSpeeds ? "; transwarp_speed and riptide_speed are ignored (ADR-0185: each drive's"
                                + " speed is its own, and a ship's is her factor)" : ""), chase, ships);
    }

    private static boolean chaseSwitchedOff() {
        String flag = System.getProperty("voidcraft.warp.chase", "on").trim().toLowerCase(Locale.ROOT);
        return flag.equals("off") || flag.equals("false");
    }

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
