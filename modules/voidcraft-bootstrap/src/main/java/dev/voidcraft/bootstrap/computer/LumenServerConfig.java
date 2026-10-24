package dev.voidcraft.bootstrap.computer;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;
import java.util.Properties;

/**
 * Whether the server's operator allows the ship computer (ADR-0136 D14).
 *
 * <p>{@code -Dvoidcraft.lumen=off} (or {@code false}) switches it off for the run; otherwise
 * {@code config/voidcraft-lumen.properties} may say {@code enabled=false}. It is on by default: a computer core still
 * has to be fitted and powered before Lumen answers on any ship. Switching it off leaves every other system as it was.
 *
 * <p>The shipboard computer link (ADR-0137 D5) has its own switch, {@code link=false} in the same file or
 * {@code -Dvoidcraft.lumen.link=off}; it is on by default, and off whenever the computer is. The station policy lists
 * the computer role as remote-capable only while it is on, so with it off no session of any kind can reach a Computer
 * Station from anywhere but its console.
 */
public final class LumenServerConfig {

    /** The system property. */
    public static final String PROPERTY = "voidcraft.lumen";

    /** The file, relative to the server's config directory. */
    public static final String FILE = "voidcraft-lumen.properties";

    /** The link's system property. */
    public static final String LINK_PROPERTY = "voidcraft.lumen.link";

    private final boolean enabled;
    private final boolean link;
    private final String source;

    private LumenServerConfig(boolean enabled, boolean link, String source) {
        this.enabled = enabled;
        this.link = enabled && link;
        this.source = source;
    }

    /**
     * Reads both switches: each system property first, then the file, then the default.
     *
     * @param configDirectory the server's config directory
     * @param property the computer's system property value, or null
     * @param linkProperty the link's system property value, or null
     * @return the configuration
     */
    public static LumenServerConfig read(Path configDirectory, String property, String linkProperty) {
        Objects.requireNonNull(configDirectory, "configDirectory");
        Properties properties = new Properties();
        String fileSource = null;
        Path file = configDirectory.resolve(FILE);
        if (Files.isRegularFile(file)) {
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                properties.load(reader);
                fileSource = file.toString();
            } catch (IOException | IllegalArgumentException unreadable) {
                // An unreadable file switches nothing on that the operator did not ask for: it keeps the defaults.
                properties.clear();
                fileSource = "default (" + file + " unreadable)";
            }
        }
        boolean enabled = true;
        String source = fileSource == null ? "default" : fileSource;
        if (property != null && !property.isBlank()) {
            enabled = on(property);
            source = "-D" + PROPERTY + "=" + property;
        } else if (properties.getProperty("enabled") != null) {
            enabled = on(properties.getProperty("enabled"));
        }
        boolean link = true;
        if (linkProperty != null && !linkProperty.isBlank()) {
            link = on(linkProperty);
            source = source + ", -D" + LINK_PROPERTY + "=" + linkProperty;
        } else if (properties.getProperty("link") != null) {
            link = on(properties.getProperty("link"));
        }
        return new LumenServerConfig(enabled, link, source);
    }

    private static boolean on(String value) {
        String word = value.trim().toLowerCase(Locale.ROOT);
        return !(word.equals("off") || word.equals("false") || word.equals("0") || word.equals("no"));
    }

    /** @return whether Lumen may answer on this server */
    public boolean enabled() {
        return enabled;
    }

    /** @return whether a player aboard may hold a shipboard computer link (ADR-0137 D5) */
    public boolean link() {
        return link;
    }

    /** @return where the answer came from, for the startup log */
    public String source() {
        return source;
    }
}
