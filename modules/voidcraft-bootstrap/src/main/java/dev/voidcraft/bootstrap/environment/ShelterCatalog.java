package dev.voidcraft.bootstrap.environment;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.bootstrap.match.MatchArena;
import dev.voidcraft.model.environment.Shelter;
import dev.voidcraft.model.environment.ShelterKind;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The sheltered zones of a world: the jar's {@code data/voidcraft/environment/shelters.json} with
 * the operator's {@code <world>/voidcraft/environment-shelters.json} laid over it, an entry of the
 * same id replacing the jar's and {@code "enabled": false} removing it. Schema 1, no unknown keys;
 * a file that will not parse is skipped whole, and a bad entry is refused by name. The match
 * arena's screen is derived from the configured arena, so it follows the arena wherever it is put.
 */
public final class ShelterCatalog {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/environment");

    /** The jar's shelters. */
    public static final String JAR_SHELTERS = "/data/voidcraft/environment/shelters.json";
    /** The operator's overlay, under the world's {@code voidcraft} directory. */
    public static final String OPERATOR_SHELTERS = "environment-shelters.json";
    /** The id an operator overlay uses to remove the arena's screen. */
    public static final String ARENA_ID = "voidcraft:match_arena";

    private static final int MAX_SHELTERS = 64;
    private static final long MAX_FILE_BYTES = 64 * 1024;
    private static final Set<String> KEYS = Set.of(
            "id", "label", "kind", "centre", "inner_radius_m", "outer_radius_m", "cap_solar", "enabled");

    private ShelterCatalog() {
    }

    /**
     * Loads the jar's shelters and the operator's overlay. The arena screen is added separately by
     * {@link #arena}.
     *
     * @param voidcraftDirectory the world's {@code voidcraft} directory
     * @return the shelters, jar then overlay
     */
    public static List<Shelter> load(Path voidcraftDirectory) {
        return List.copyOf(loadAll(voidcraftDirectory, new LinkedHashMap<>()).values());
    }

    /**
     * The jar, the arena's screen and then the overlay, so an overlay entry may replace or remove
     * the arena's screen too.
     *
     * @param voidcraftDirectory the world's {@code voidcraft} directory
     * @param arena the configured match arena
     * @return the shelters
     */
    static List<Shelter> load(Path voidcraftDirectory, MatchArena arena) {
        Map<String, Shelter> seeded = new LinkedHashMap<>();
        arena(arena).ifPresent(shelter -> seeded.put(shelter.id(), shelter));
        return List.copyOf(loadAll(voidcraftDirectory, seeded).values());
    }

    /**
     * The screen over a match arena in space: full across the whole play volume, fading over 2 km.
     *
     * @param arena the arena
     * @return empty when the arena is not in {@code voidcraft:space}
     */
    public static Optional<Shelter> arena(MatchArena arena) {
        if (!MatchArena.SPACE.equals(arena.dimension())) {
            return Optional.empty();
        }
        double half = Math.sqrt((double) arena.halfX() * arena.halfX() + (double) arena.halfY() * arena.halfY()
                + (double) arena.halfZ() * arena.halfZ());
        double inner = half + 256.0;
        return Optional.of(new Shelter(ARENA_ID, "Fleet Battle range screen", ShelterKind.FIELD,
                arena.centre().x(), arena.centre().y(), arena.centre().z(), inner, inner + 2_000.0, 1.0));
    }

    private static Map<String, Shelter> loadAll(Path voidcraftDirectory, Map<String, Shelter> into) {
        try (InputStream in = ShelterCatalog.class.getResourceAsStream(JAR_SHELTERS)) {
            if (in == null) {
                LOGGER.error("Voidcraft shelters: the jar has no {}", JAR_SHELTERS);
            } else {
                read(new String(in.readAllBytes(), StandardCharsets.UTF_8), "jar", into);
            }
        } catch (IOException | RuntimeException unreadable) {
            LOGGER.error("Voidcraft shelters: the jar's file could not be read", unreadable);
        }
        Path overlay = voidcraftDirectory.resolve(OPERATOR_SHELTERS);
        if (Files.isRegularFile(overlay)) {
            try {
                if (Files.size(overlay) > MAX_FILE_BYTES) {
                    throw new IllegalArgumentException("over " + MAX_FILE_BYTES + " bytes");
                }
                Map<String, Shelter> merged = new LinkedHashMap<>(into);
                read(Files.readString(overlay, StandardCharsets.UTF_8), OPERATOR_SHELTERS, merged);
                into = merged;
            } catch (IOException | RuntimeException unreadable) {
                LOGGER.error("Voidcraft shelters: {} was refused; the built-in shelters stand",
                        OPERATOR_SHELTERS, unreadable);
            }
        }
        LOGGER.info("Voidcraft shelters: {}", into.keySet());
        return into;
    }

    private static void read(String json, String origin, Map<String, Shelter> into) {
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        if (!root.has("schema") || root.get("schema").getAsInt() != 1) {
            throw new IllegalArgumentException(origin + " is not schema 1");
        }
        for (String key : root.keySet()) {
            if (!key.equals("schema") && !key.equals("shelters")) {
                throw new IllegalArgumentException(origin + " has an unknown key " + key);
            }
        }
        JsonArray list = root.has("shelters") ? root.getAsJsonArray("shelters") : new JsonArray();
        for (JsonElement element : list) {
            String id = "?";
            try {
                JsonObject entry = element.getAsJsonObject();
                id = entry.get("id").getAsString();
                for (String key : entry.keySet()) {
                    if (!KEYS.contains(key)) {
                        throw new IllegalArgumentException("unknown key " + key);
                    }
                }
                if (entry.has("enabled") && !entry.get("enabled").getAsBoolean()) {
                    into.remove(id);
                    continue;
                }
                JsonArray centre = entry.getAsJsonArray("centre");
                if (centre.size() != 3) {
                    throw new IllegalArgumentException("centre is [x, y, z]");
                }
                Shelter shelter = new Shelter(id, entry.get("label").getAsString(),
                        ShelterKind.valueOf(entry.get("kind").getAsString().toUpperCase(Locale.ROOT)),
                        centre.get(0).getAsDouble(), centre.get(1).getAsDouble(), centre.get(2).getAsDouble(),
                        entry.get("inner_radius_m").getAsDouble(), entry.get("outer_radius_m").getAsDouble(),
                        entry.get("cap_solar").getAsDouble());
                if (!into.containsKey(id) && into.size() >= MAX_SHELTERS) {
                    throw new IllegalArgumentException("past the cap of " + MAX_SHELTERS);
                }
                into.put(id, shelter);
            } catch (RuntimeException refused) {
                LOGGER.warn("Voidcraft shelters: {} refused {}: {}", origin, id, refused.getMessage());
            }
        }
    }
}
