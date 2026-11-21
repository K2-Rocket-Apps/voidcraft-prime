package dev.voidcraft.bootstrap.planet;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;

/**
 * Issue #41, ADR-0170 D8: the server operator's switches for planet transitions, from
 * {@code config/voidcraft-planets.properties}. {@code enabled} (default true) admits production requests;
 * {@code autobind} (default true) binds Earth to the Overworld on the first tick its body frame is known, exactly as
 * {@code /voidcraftdev planet bind-earth} does, once (ADR-0163 D1: a binding is frozen when made). The system property
 * {@code -Dvoidcraft.planets=off} switches requests off whatever the file says. A file that cannot be read keeps the
 * defaults and says why. Recovery of an unresolved transfer always runs, whatever these say.
 */
public record PlanetConfig(boolean enabled, boolean autobind, String origin) {
    public static final String FILE = "voidcraft-planets.properties";

    public static PlanetConfig defaults() {
        return new PlanetConfig(!off(), true, "defaults");
    }

    public static PlanetConfig load(Path configDirectory) {
        Path file = configDirectory.resolve(FILE);
        if (!Files.exists(file)) {
            return new PlanetConfig(!off(), true, "defaults (no " + FILE + ")");
        }
        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            properties.load(in);
        } catch (IOException | IllegalArgumentException unreadable) {
            return new PlanetConfig(!off(), true,
                    "defaults (" + FILE + " unreadable: " + unreadable.getMessage() + ")");
        }
        boolean enabled = flag(properties, "enabled", true) && !off();
        boolean autobind = flag(properties, "autobind", true);
        return new PlanetConfig(enabled, autobind, file.toString() + (off() ? " and -Dvoidcraft.planets=off" : ""));
    }

    private static boolean flag(Properties properties, String name, boolean fallback) {
        String value = properties.getProperty(name);
        if (value == null) { return fallback; }
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "true", "on", "yes" -> true;
            case "false", "off", "no" -> false;
            default -> fallback;
        };
    }

    private static boolean off() {
        String value = System.getProperty("voidcraft.planets", "");
        return value.equalsIgnoreCase("off") || value.equalsIgnoreCase("false");
    }
}
