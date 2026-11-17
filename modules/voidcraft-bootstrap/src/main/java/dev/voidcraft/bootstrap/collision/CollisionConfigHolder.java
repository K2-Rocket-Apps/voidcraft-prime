package dev.voidcraft.bootstrap.collision;

import dev.voidcraft.model.collision.CollisionConfig;
import dev.voidcraft.model.collision.CollisionConfigFiles;
import dev.voidcraft.model.collision.CollisionConfigLoad;
import dev.voidcraft.model.collision.CollisionConfigParser;
import dev.voidcraft.model.collision.CollisionGate;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The server's collision configuration (Issue #660): the one object every collision issue reads. It reads
 * {@code config/voidcraft-collision.properties} once at boot and again only on an operator's
 * {@code /voidcraftdev collision config reload}. A missing, unreadable, oversized, corrupt or newer-version file
 * leaves collisions off and says so; it never throws and never falls back to "on".
 *
 * <p>Server-only: no value here is replicated to a client.
 */
public final class CollisionConfigHolder {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/collision");

    private final Path file;
    private final Supplier<String> property;
    private final Set<CollisionGate> implemented;
    private volatile CollisionConfigLoad current;

    /**
     * @param configDirectory the server's config directory
     * @param property reads the {@code voidcraft.collision} system property each time it is asked
     */
    public CollisionConfigHolder(Path configDirectory, Supplier<String> property) {
        this(configDirectory, property, CollisionGate.IMPLEMENTED);
    }

    /**
     * @param configDirectory the server's config directory
     * @param property reads the {@code voidcraft.collision} system property each time it is asked
     * @param implemented the gates whose behaviour exists, for tests
     */
    public CollisionConfigHolder(Path configDirectory, Supplier<String> property, Set<CollisionGate> implemented) {
        this.file = Objects.requireNonNull(configDirectory, "configDirectory").resolve(CollisionConfigFiles.FILE);
        this.property = Objects.requireNonNull(property, "property");
        this.implemented = Set.copyOf(implemented);
        this.current = read();
    }

    /** @return the configuration and where it came from, as of the last read */
    public CollisionConfigLoad current() {
        return current;
    }

    /** @return the effective configuration; never null, and off whenever the file could not be trusted */
    public CollisionConfig config() {
        return current.config();
    }

    /**
     * Reads the file again. A calibration change takes effect for conversions made afterwards only: a conversion
     * carries the version it used, so an episode's stored amounts are never rewritten.
     *
     * @return what the read produced
     */
    public CollisionConfigLoad reload() {
        CollisionConfigLoad load = read();
        current = load;
        return load;
    }

    /** Logs the boot line: a warning when the file was refused, otherwise information. */
    public void logBootLine() {
        CollisionConfigLoad load = current;
        if (load.outcome() == CollisionConfigLoad.Outcome.REFUSED) {
            LOGGER.warn("{}", load.bootLine());
        } else {
            LOGGER.info("{}", load.bootLine());
        }
    }

    private CollisionConfigLoad read() {
        String override = property.get();
        if (Files.notExists(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            return CollisionConfigFiles.load(override, null, file.toString(), implemented);
        }
        try {
            if (!Files.isRegularFile(file)) {
                return CollisionConfigFiles.refused(file + " is not a regular file; collisions are off");
            }
            long size = Files.size(file);
            if (size > CollisionConfigParser.MAX_FILE_BYTES) {
                return CollisionConfigFiles.refused(file + " is " + size + " bytes, over the "
                        + CollisionConfigParser.MAX_FILE_BYTES + " byte limit; collisions are off");
            }
            Properties properties = new Properties();
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                properties.load(reader);
            }
            Map<String, String> values = new LinkedHashMap<>();
            for (String key : properties.stringPropertyNames()) {
                values.put(key, properties.getProperty(key));
            }
            return CollisionConfigFiles.load(override, values, file.toString(), implemented);
        } catch (IOException | IllegalArgumentException unreadable) {
            return CollisionConfigFiles.refused(file + " could not be read, collisions are off: "
                    + unreadable);
        }
    }
}
