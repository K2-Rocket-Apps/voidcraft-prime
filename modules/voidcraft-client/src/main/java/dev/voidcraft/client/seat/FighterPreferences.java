package dev.voidcraft.client.seat;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Client preferences only; no stick, authority, seat identity or camera state is saved. */
public record FighterPreferences(double sensitivity, boolean stabilization, boolean velocityDamping,
        int bindingsVersion) {
    public static final FighterPreferences DEFAULT = new FighterPreferences(1.0, true, true);

    public FighterPreferences(double sensitivity, boolean stabilization, boolean velocityDamping) {
        this(sensitivity, stabilization, velocityDamping, FighterBindings.VERSION);
    }

    public FighterPreferences {
        sensitivity = FighterMouse.sensitivity(sensitivity);
        bindingsVersion = Math.max(1, bindingsVersion);
    }

    /** Reads a small local settings file, falling back to defaults for missing or invalid values. */
    public static FighterPreferences load(Path path) {
        Properties values = new Properties();
        try (Reader reader = Files.newBufferedReader(path)) {
            values.load(reader);
            double sensitivity = Double.parseDouble(values.getProperty("sensitivity", "1.0"));
            return new FighterPreferences(sensitivity, enabled(values, "stabilization"),
                    enabled(values, "velocityDamping"), Integer.parseInt(values.getProperty("bindingsVersion", "1")));
        } catch (IOException | IllegalArgumentException invalid) {
            return DEFAULT;
        }
    }

    /** Persists preferences in the client's config directory. */
    public void save(Path path) throws IOException {
        Properties values = new Properties();
        values.setProperty("sensitivity", Double.toString(sensitivity));
        values.setProperty("stabilization", Boolean.toString(stabilization));
        values.setProperty("velocityDamping", Boolean.toString(velocityDamping));
        values.setProperty("bindingsVersion", Integer.toString(bindingsVersion));
        Path parent = path.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        try (Writer writer = Files.newBufferedWriter(path)) {
            values.store(writer, "Voidcraft fighter flight preferences");
        }
    }

    private static boolean enabled(Properties values, String key) {
        return !"false".equalsIgnoreCase(values.getProperty(key));
    }
}
