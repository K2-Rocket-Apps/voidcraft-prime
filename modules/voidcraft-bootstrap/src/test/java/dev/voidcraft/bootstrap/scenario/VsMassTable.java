package dev.voidcraft.bootstrap.scenario;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.model.block.BlockTypeId;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystemAlreadyExistsException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * The block masses Valkyrien Skies weighs a hull by, read from the same {@code data/valkyrienskies/vs_mass} files
 * the engine reads: its own jar's and Voidcraft's. A block no file lists weighs {@value #UNLISTED_KILOGRAMS} kg, as in
 * the engine.
 *
 * <p>Why it exists: a guided round steers at its target's centre of mass, so where the harness puts that centre is
 * where every in-process torpedo lands. On 2026-12-31 the live ambush logged Raider B's at (-4.25, 9.51, -0.97) from
 * her hull origin. This table puts it at (-4.253, 9.507, -0.971). The uniform 500 kg the harness weighs by default put
 * it at (-4.96, 10.88, -1.00), and {@link ScenarioHarness#ENGINE_MASSES} (stone 2,500 kg, all else 1,000 kg) at
 * (-4.93, 9.02, -0.99). Both miss her 458 blocks of reinforced deepslate armour, which the engine weighs at 4,000 kg.
 */
final class VsMassTable {

    /** What the engine weighs a block no {@code vs_mass} file lists. */
    static final double UNLISTED_KILOGRAMS = 1_000.0;

    private static final String DIRECTORY = "data/valkyrienskies/vs_mass";

    private static Map<String, Double> table;

    private VsMassTable() {
    }

    /** @return every listed block's mass in kilograms, by namespaced id */
    static synchronized Map<String, Double> table() {
        if (table == null) {
            table = Collections.unmodifiableMap(load());
        }
        return table;
    }

    /**
     * @param type a block type
     * @return its mass as the engine weighs it, kilograms
     */
    static double kilograms(BlockTypeId type) {
        return table().getOrDefault(type.namespace() + ":" + type.path(), UNLISTED_KILOGRAMS);
    }

    private static Map<String, Double> load() {
        Map<String, Double> masses = new HashMap<>();
        try {
            Enumeration<URL> roots = VsMassTable.class.getClassLoader().getResources(DIRECTORY);
            List<URL> ordered = new ArrayList<>(Collections.list(roots));
            // The engine's own files first, then the mods' (Voidcraft's), whose entries win, as a datapack would.
            ordered.sort((a, b) -> Boolean.compare(!a.toString().contains("valkyrienskies"),
                    !b.toString().contains("valkyrienskies")));
            for (URL root : ordered) {
                read(root, masses);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (masses.size() < 1_000) {
            throw new IllegalStateException("only " + masses.size() + " vs_mass entries on the test classpath: the"
                    + " Valkyrien Skies jar's data was not found");
        }
        return masses;
    }

    private static void read(URL root, Map<String, Double> masses) throws IOException {
        URI uri;
        try {
            uri = root.toURI();
        } catch (URISyntaxException e) {
            throw new IOException(e);
        }
        if ("jar".equals(uri.getScheme())) {
            FileSystem jar;
            boolean opened = false;
            try {
                jar = FileSystems.newFileSystem(uri, Map.of());
                opened = true;
            } catch (FileSystemAlreadyExistsException e) {
                jar = FileSystems.getFileSystem(uri);
            }
            try {
                walk(jar.getPath(DIRECTORY), masses);
            } finally {
                if (opened) {
                    jar.close();
                }
            }
        } else {
            walk(Path.of(uri), masses);
        }
    }

    private static void walk(Path directory, Map<String, Double> masses) throws IOException {
        List<Path> files;
        try (Stream<Path> stream = Files.walk(directory)) {
            files = stream.filter(path -> path.toString().endsWith(".json")).sorted().toList();
        }
        for (Path file : files) {
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                JsonElement parsed = JsonParser.parseReader(reader);
                if (!parsed.isJsonArray()) {
                    continue;
                }
                for (JsonElement element : parsed.getAsJsonArray()) {
                    if (!element.isJsonObject()) {
                        continue;
                    }
                    JsonObject entry = element.getAsJsonObject();
                    if (entry.has("block") && entry.has("mass")) {
                        masses.put(entry.get("block").getAsString(), entry.get("mass").getAsDouble());
                    }
                }
            }
        }
    }
}
