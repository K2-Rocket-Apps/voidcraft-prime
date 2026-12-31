package dev.voidcraft.bootstrap.survey;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;
import java.util.Properties;

/**
 * {@code config/voidcraft-sensors.properties} (plan 8.14, ADR-0184 D8): the operator's switches for scanning in
 * space.
 *
 * <ul>
 *   <li>{@code sensors.cross_system} (default true): whether a far planet or stellar scanner reads another system
 *       along a lane.</li>
 *   <li>{@code sensors.anomaly_detection} (default true): whether a space sensor may find a hidden anomaly.</li>
 *   <li>{@code sensors.survey_from_afar} (default true): whether a far scanner may survey a planet from afar.</li>
 * </ul>
 * {@code -Dvoidcraft.sensors.space=off} turns the whole family off. A file that will not read, or a value that is
 * neither {@code true} nor {@code false}, leaves the family off and says why at boot: a switch the operator meant
 * to turn off is never read as on.
 *
 * @param spaceSensing whether the survey pass runs at all
 * @param crossSystem whether scanners read across a lane
 * @param anomalyDetection whether the space sensor finds anomalies
 * @param surveyFromAfar whether far scanners survey planets
 * @param origin where these values came from, for the boot line and {@code inspect survey}
 */
public record SensorsConfig(boolean spaceSensing, boolean crossSystem, boolean anomalyDetection,
        boolean surveyFromAfar, String origin) {

    /** The file's name under the config directory. */
    public static final String FILE = "voidcraft-sensors.properties";

    public SensorsConfig {
        Objects.requireNonNull(origin, "origin");
    }

    /**
     * @param configDirectory the server's config directory
     * @return the file's values, the defaults, or everything off with the reason
     */
    public static SensorsConfig load(Path configDirectory) {
        if (switchedOff()) {
            return new SensorsConfig(false, false, false, false, "-Dvoidcraft.sensors.space=off");
        }
        Path file = configDirectory.resolve(FILE);
        if (!Files.exists(file)) {
            return new SensorsConfig(true, true, true, true, "defaults");
        }
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IOException | IllegalArgumentException unreadable) {
            return off(FILE + " is unreadable (" + unreadable.getMessage() + ")");
        }
        try {
            return new SensorsConfig(true, flag(properties, "sensors.cross_system"),
                    flag(properties, "sensors.anomaly_detection"), flag(properties, "sensors.survey_from_afar"),
                    FILE);
        } catch (IllegalArgumentException wrong) {
            return off(FILE + ": " + wrong.getMessage());
        }
    }

    private static SensorsConfig off(String why) {
        return new SensorsConfig(false, false, false, false, why + "; scanning in space is off until it is fixed");
    }

    private static boolean flag(Properties properties, String key) {
        String text = properties.getProperty(key);
        if (text == null) {
            return true;
        }
        String value = text.trim().toLowerCase(Locale.ROOT);
        if (value.equals("true")) {
            return true;
        }
        if (value.equals("false")) {
            return false;
        }
        throw new IllegalArgumentException(key + "=" + text.trim() + " is neither true nor false");
    }

    private static boolean switchedOff() {
        String flag = System.getProperty("voidcraft.sensors.space", "on").trim().toLowerCase(Locale.ROOT);
        return flag.equals("off") || flag.equals("false");
    }
}
