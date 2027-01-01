package dev.voidcraft.bootstrap.engine.own;

import dev.voidcraft.bootstrap.engine.ShipLoadDistances;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.Set;

/** Read once for the server. The operator's shared JSON file has a separate, closed schema. */
record EngineSettings(ShipLoadDistances distances) {

    private static final String LOAD = "shipLoadDistance";
    private static final String UNLOAD = "shipUnloadDistance";

    static EngineSettings load(Path config) {
        var file = config.resolve("voidcraft-engine.properties");
        var values = new Properties() {
            private static final long serialVersionUID = 1L;

            @Override
            public synchronized Object put(Object key, Object value) {
                if (!Set.of(LOAD, UNLOAD).contains(key) || containsKey(key)) {
                    throw new IllegalArgumentException("unknown or repeated setting " + key);
                }
                return super.put(key, value);
            }
        };
        try {
            if (!Files.notExists(file)) {
                try (var reader = Files.newBufferedReader(file)) {
                    values.load(reader);
                }
            }
            double load = Double.parseDouble(values.getProperty(LOAD, "320"));
            double unload = Double.parseDouble(values.getProperty(UNLOAD, "400"));
            if (!(load > 0 && load <= unload && Double.isFinite(unload))) {
                throw new IllegalArgumentException("expected finite distances with 0 < " + LOAD + " <= " + UNLOAD);
            }
            return new EngineSettings(new ShipLoadDistances(load, unload));
        } catch (IOException | IllegalArgumentException invalid) {
            String problem = "Invalid settings in " + file + " (" + invalid.getMessage() + ")";
            throw new IllegalArgumentException(problem, invalid);
        }
    }
}
