package dev.voidcraft.bootstrap.transporter;

import dev.voidcraft.model.transporter.TransporterRules;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads {@code config/voidcraft-transporter.properties} (ADR-0152 Amendment 9): the server's transporter rules. A
 * missing file is the defaults; a file with an unknown key or a bad value is refused whole, logged by name, and the
 * defaults kept, so a typo never turns boarding on.
 */
public final class TransporterRulesFile {

    /** The file's name, in the config directory. */
    public static final String FILE = "voidcraft-transporter.properties";

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/transporter");

    private TransporterRulesFile() {
    }

    /**
     * @param configDirectory the server's config directory
     * @return the rules it holds, or the defaults
     */
    public static TransporterRules load(Path configDirectory) {
        Path file = configDirectory.resolve(FILE);
        if (!Files.exists(file)) {
            return TransporterRules.DEFAULTS;
        }
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IOException failure) {
            LOGGER.error("{} could not be read; the default transporter rules apply: {}", file, failure.toString());
            return TransporterRules.DEFAULTS;
        }
        Map<String, String> values = new LinkedHashMap<>();
        for (String key : properties.stringPropertyNames()) {
            values.put(key, properties.getProperty(key));
        }
        try {
            TransporterRules rules = TransporterRules.parse(values);
            LOGGER.info("Transporter rules: boarding {}, during a match {}, involuntary {}", rules.boarding(),
                    rules.matchBoarding(), rules.involuntary() ? "on" : "off");
            return rules;
        } catch (IllegalArgumentException refused) {
            LOGGER.error("{} was refused, and the default transporter rules apply: {}", file, refused.getMessage());
            return TransporterRules.DEFAULTS;
        }
    }
}
