package dev.voidcraft.bootstrap.warp;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.domain.warp.WarpHazards;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The warp hazards the server knows (Issue #43, ADR-0171 D7): the jar's {@code data/voidcraft/warp/hazards.json} with
 * the operator's {@code <world>/voidcraft/warp-hazards.json} laid over it, an entry of the same id replacing the jar's
 * and {@code "enabled": false} removing it. Strict: schema 1 only, no unknown keys, every value in range; a bad entry
 * is refused by id and logged, and the rest stand. At most {@link #MAX_HAZARDS} in all.
 */
public final class WarpHazardCatalog {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/warp");
    /** The jar's file. */
    public static final String JAR_HAZARDS = "/data/voidcraft/warp/hazards.json";
    /** The operator's overlay, under the world's {@code voidcraft} directory. */
    public static final String OPERATOR_HAZARDS = "warp-hazards.json";
    /** The most hazards the server keeps. */
    public static final int MAX_HAZARDS = 256;
    private static final Set<String> KEYS = Set.of("id", "lane", "kind", "magnitude", "at", "enabled");

    private WarpHazardCatalog() {
    }

    /**
     * @param voidcraftDirectory the world's {@code voidcraft} directory
     * @return the hazards, jar then overlay
     */
    public static List<WarpHazards.Spec> load(Path voidcraftDirectory) {
        Map<String, WarpHazards.Spec> hazards = new LinkedHashMap<>();
        try (InputStream in = WarpHazardCatalog.class.getResourceAsStream(JAR_HAZARDS)) {
            if (in == null) {
                LOGGER.warn("WARP-HAZARDS the jar has no {}; no lane has hazards", JAR_HAZARDS);
            } else {
                read(new String(in.readAllBytes(), StandardCharsets.UTF_8), "jar", hazards);
            }
        } catch (IOException | RuntimeException unreadable) {
            LOGGER.error("WARP-HAZARDS the jar's hazards could not be read", unreadable);
        }
        Path overlay = voidcraftDirectory.resolve(OPERATOR_HAZARDS);
        if (Files.isRegularFile(overlay)) {
            try {
                read(Files.readString(overlay, StandardCharsets.UTF_8), OPERATOR_HAZARDS, hazards);
            } catch (IOException | RuntimeException unreadable) {
                LOGGER.error("WARP-HAZARDS {} could not be read; the jar's hazards stand", OPERATOR_HAZARDS,
                        unreadable);
            }
        }
        LOGGER.info("WARP-HAZARDS {} hazard(s) on {} lane(s)", hazards.size(),
                hazards.values().stream().map(WarpHazards.Spec::lane).distinct().count());
        return List.copyOf(hazards.values());
    }

    /**
     * Reads one file over what is already held.
     *
     * @param json the file
     * @param origin its name, for the log
     * @param into the hazards so far, by id
     */
    static void read(String json, String origin, Map<String, WarpHazards.Spec> into) {
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        if (!root.has("schema") || root.get("schema").getAsInt() != 1) {
            throw new IllegalArgumentException(origin + " is not schema 1");
        }
        for (String key : root.keySet()) {
            if (!key.equals("schema") && !key.equals("hazards")) {
                throw new IllegalArgumentException(origin + " has an unknown key " + key);
            }
        }
        JsonArray list = root.has("hazards") ? root.getAsJsonArray("hazards") : new JsonArray();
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
                WarpHazards.Kind kind = WarpHazards.Kind.valueOf(entry.get("kind").getAsString()
                        .toUpperCase(Locale.ROOT));
                int magnitude = entry.has("magnitude") ? entry.get("magnitude").getAsInt() : 0;
                OptionalInt at = entry.has("at") ? OptionalInt.of(entry.get("at").getAsInt()) : OptionalInt.empty();
                WarpHazards.Spec spec = new WarpHazards.Spec(id, entry.get("lane").getAsString(), kind, magnitude,
                        at);
                if (!into.containsKey(id) && into.size() >= MAX_HAZARDS) {
                    throw new IllegalArgumentException("past the cap of " + MAX_HAZARDS);
                }
                into.put(id, spec);
            } catch (RuntimeException refused) {
                LOGGER.warn("WARP-HAZARDS {} refused {}: {}", origin, id, refused.getMessage());
            }
        }
    }
}
