package dev.voidcraft.bootstrap.farhull;

import dev.voidcraft.domain.farhull.FarHullInterest;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * Issue #999: the operator's far-hull settings, from {@code config/voidcraft-far-hulls.properties}. A missing file is
 * the defaults; a bad value is the default for that key and is reported; every value is clamped to a ceiling in code.
 *
 * @param enabled whether far hulls are sent at all
 * @param maxRangeMetres the longest any hull is seen from, at most {@link FarHullInterest#CEILING_METRES}
 * @param sizeFactor visual range per metre of bounding radius
 * @param minRangeMetres the least visual range
 * @param maxPerPlayer the most hulls one player is sent
 * @param playerBytesPerTick shape bytes one player may be sent a tick
 * @param totalBytesPerTick shape bytes all players may be sent a tick
 * @param problems what was wrong with the file, for the boot log
 */
public record FarHullConfig(boolean enabled, double maxRangeMetres, double sizeFactor, double minRangeMetres,
        int maxPerPlayer, int playerBytesPerTick, int totalBytesPerTick, List<String> problems) {

    /** The file's name under the server's config directory. */
    public static final String FILE = "voidcraft-far-hulls.properties";

    public FarHullConfig {
        maxRangeMetres = clamp(maxRangeMetres, 500, FarHullInterest.CEILING_METRES);
        sizeFactor = clamp(sizeFactor, 10, 2_000);
        minRangeMetres = clamp(minRangeMetres, 0, maxRangeMetres);
        maxPerPlayer = (int) clamp(maxPerPlayer, 1, 256);
        playerBytesPerTick = (int) clamp(playerBytesPerTick, 1_024, 65_536);
        totalBytesPerTick = (int) clamp(totalBytesPerTick, playerBytesPerTick, 1_048_576);
        problems = List.copyOf(problems);
    }

    /** @return the defaults */
    public static FarHullConfig defaults() {
        return new FarHullConfig(true, 48_000, 200, 1_000, 64, 8_192, 65_536, List.of());
    }

    /**
     * @param configDirectory the server's config directory
     * @return the settings in its file, or the defaults
     */
    public static FarHullConfig load(Path configDirectory) {
        Path file = configDirectory.resolve(FILE);
        if (!Files.isRegularFile(file)) {
            return defaults();
        }
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IOException | IllegalArgumentException unreadable) {
            return new FarHullConfig(true, 48_000, 200, 1_000, 64, 8_192, 65_536,
                    List.of(FILE + " is unreadable (" + unreadable.getMessage() + "); the defaults apply"));
        }
        return parse(properties);
    }

    static FarHullConfig parse(Properties properties) {
        FarHullConfig base = defaults();
        List<String> problems = new ArrayList<>();
        String enabled = properties.getProperty("enabled", "true").trim();
        if (!enabled.equalsIgnoreCase("true") && !enabled.equalsIgnoreCase("false")) {
            problems.add("enabled=" + enabled + " is not true or false; far hulls stay on");
        }
        return new FarHullConfig(!enabled.equalsIgnoreCase("false"),
                number(properties, "maxRangeMetres", base.maxRangeMetres(), problems),
                number(properties, "sizeFactor", base.sizeFactor(), problems),
                number(properties, "minRangeMetres", base.minRangeMetres(), problems),
                (int) number(properties, "maxPerPlayer", base.maxPerPlayer(), problems),
                (int) number(properties, "playerBytesPerTick", base.playerBytesPerTick(), problems),
                (int) number(properties, "totalBytesPerTick", base.totalBytesPerTick(), problems), problems);
    }

    private static double number(Properties properties, String key, double fallback, List<String> problems) {
        String raw = properties.getProperty(key);
        if (raw == null) {
            return fallback;
        }
        try {
            double value = Double.parseDouble(raw.trim());
            if (Double.isFinite(value)) {
                return value;
            }
        } catch (NumberFormatException ignored) {
            // reported below
        }
        problems.add(key + "=" + raw + " is not a number; " + fallback + " applies");
        return fallback;
    }

    private static double clamp(double value, double minimum, double maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    /**
     * @param shipLoadDistance the engine's own send distance
     * @return the interest settings these give
     */
    public FarHullInterest.Config interest(double shipLoadDistance) {
        return new FarHullInterest.Config(sizeFactor, minRangeMetres, maxRangeMetres,
                Math.max(0, shipLoadDistance * 0.5), maxPerPlayer);
    }
}
