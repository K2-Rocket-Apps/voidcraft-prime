package dev.voidcraft.bootstrap.environment;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.environment.EnvironmentWorlds;
import dev.voidcraft.model.environment.SolarFlare;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The jar's {@code data/voidcraft/environment/worlds.json} with the operator's
 * {@code <world>/voidcraft/environment-worlds.json} laid over it. An entry for the same body or star
 * replaces the jar's, {@code "enabled": false} removes it, and a file that will not parse is refused
 * whole, leaving the jar's.
 */
public final class EnvironmentWorldsCatalog {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/environment");

    /** The jar's file. */
    public static final String JAR_WORLDS = "/data/voidcraft/environment/worlds.json";
    /** The operator's overlay, under the world's {@code voidcraft} directory. */
    public static final String OPERATOR_WORLDS = "environment-worlds.json";

    private static final long MAX_FILE_BYTES = 64 * 1024;
    private static final int MAX_ENTRIES = 256;

    private EnvironmentWorldsCatalog() {
    }

    /**
     * Loads the jar and the overlay.
     *
     * @param voidcraftDirectory the world's {@code voidcraft} directory
     * @return the sources
     */
    public static EnvironmentWorlds load(Path voidcraftDirectory) {
        Draft draft = new Draft();
        try (InputStream in = EnvironmentWorldsCatalog.class.getResourceAsStream(JAR_WORLDS)) {
            if (in == null) {
                throw new IllegalStateException("the jar has no " + JAR_WORLDS);
            }
            draft = read(new String(in.readAllBytes(), StandardCharsets.UTF_8), draft);
        } catch (IOException | RuntimeException unreadable) {
            LOGGER.error("Voidcraft environment worlds: the jar's file could not be read", unreadable);
        }
        Path overlay = voidcraftDirectory.resolve(OPERATOR_WORLDS);
        if (Files.isRegularFile(overlay)) {
            try {
                if (Files.size(overlay) > MAX_FILE_BYTES) {
                    throw new IllegalArgumentException("over " + MAX_FILE_BYTES + " bytes");
                }
                draft = read(Files.readString(overlay, StandardCharsets.UTF_8), draft);
            } catch (IOException | RuntimeException unreadable) {
                LOGGER.error("Voidcraft environment worlds: {} was refused; the jar's stands", OPERATOR_WORLDS,
                        unreadable);
            }
        }
        return new EnvironmentWorlds(draft.planets, draft.flares, draft.reentry, draft.cooling);
    }

    private static final class Draft {
        private final Map<CelestialKey, EnvironmentWorlds.Planet> planets = new LinkedHashMap<>();
        private final Map<CelestialKey, SolarFlare> flares = new LinkedHashMap<>();
        private EnvironmentWorlds.Reentry reentry = EnvironmentWorlds.EMPTY.reentry();
        private EnvironmentWorlds.Cooling cooling = EnvironmentWorlds.EMPTY.cooling();

        private Draft copy() {
            Draft copy = new Draft();
            copy.planets.putAll(planets);
            copy.flares.putAll(flares);
            copy.reentry = reentry;
            copy.cooling = cooling;
            return copy;
        }
    }

    /** Reads one file over a copy of what is held, so a failure changes nothing. */
    private static Draft read(String json, Draft held) {
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        only(root, Set.of("schema", "worlds", "flares", "reentry", "cooling"));
        if (!root.has("schema") || root.get("schema").getAsInt() != 1) {
            throw new IllegalArgumentException("not schema 1");
        }
        Draft draft = held.copy();
        if (root.has("worlds")) {
            for (JsonElement element : root.getAsJsonArray("worlds")) {
                planet(element.getAsJsonObject(), draft);
            }
        }
        if (root.has("flares")) {
            for (JsonElement element : root.getAsJsonArray("flares")) {
                flare(element.getAsJsonObject(), draft);
            }
        }
        if (root.has("reentry")) {
            JsonObject entry = root.getAsJsonObject("reentry");
            only(entry, Set.of("threshold_m_per_s", "solar_at_double"));
            draft.reentry = new EnvironmentWorlds.Reentry(
                    entry.get("threshold_m_per_s").getAsDouble(), entry.get("solar_at_double").getAsDouble());
        }
        if (root.has("cooling")) {
            JsonObject entry = root.getAsJsonObject("cooling");
            only(entry, Set.of("degrees_per_unit", "max_celsius"));
            draft.cooling = new EnvironmentWorlds.Cooling(
                    entry.get("degrees_per_unit").getAsDouble(), entry.get("max_celsius").getAsDouble());
        }
        if (draft.planets.size() + draft.flares.size() > MAX_ENTRIES) {
            throw new IllegalArgumentException("past " + MAX_ENTRIES + " entries");
        }
        return draft;
    }

    private static void planet(JsonObject entry, Draft draft) {
        only(entry, Set.of("body", "occluder_radius_m", "atmosphere_permille", "ambient_celsius", "belt", "enabled"));
        CelestialKey body = key(entry.get("body").getAsString());
        if (disabled(entry)) {
            draft.planets.remove(body);
            return;
        }
        Optional<EnvironmentWorlds.Belt> belt = Optional.empty();
        if (entry.has("belt")) {
            JsonObject shell = entry.getAsJsonObject("belt");
            only(shell, Set.of("inner_m", "outer_m", "nanogray_per_second"));
            belt = Optional.of(new EnvironmentWorlds.Belt(shell.get("inner_m").getAsLong(),
                    shell.get("outer_m").getAsLong(), shell.get("nanogray_per_second").getAsInt()));
        }
        draft.planets.put(body, new EnvironmentWorlds.Planet(
                body,
                entry.has("occluder_radius_m") ? entry.get("occluder_radius_m").getAsLong() : 0L,
                entry.has("atmosphere_permille") ? entry.get("atmosphere_permille").getAsInt() : 0,
                entry.has("ambient_celsius") ? entry.get("ambient_celsius").getAsDouble() : 20.0,
                belt));
    }

    private static void flare(JsonObject entry, Draft draft) {
        only(entry, Set.of("star", "period_ticks", "phase_ticks", "warning_ticks", "duration_ticks",
                "luminosity_permille", "radiation_permille", "enabled"));
        CelestialKey star = key(entry.get("star").getAsString());
        if (disabled(entry)) {
            draft.flares.remove(star);
            return;
        }
        draft.flares.put(star, new SolarFlare(star,
                entry.get("period_ticks").getAsLong(), entry.get("phase_ticks").getAsLong(),
                entry.get("warning_ticks").getAsLong(), entry.get("duration_ticks").getAsLong(),
                entry.get("luminosity_permille").getAsInt(), entry.get("radiation_permille").getAsInt()));
    }

    private static boolean disabled(JsonObject entry) {
        return entry.has("enabled") && !entry.get("enabled").getAsBoolean();
    }

    private static CelestialKey key(String text) {
        int colon = text.indexOf(':');
        if (colon <= 0) {
            throw new IllegalArgumentException("a key is namespace:path, not " + text);
        }
        return new CelestialKey(text.substring(0, colon), text.substring(colon + 1));
    }

    private static void only(JsonObject object, Set<String> keys) {
        for (String name : object.keySet()) {
            if (!keys.contains(name)) {
                throw new IllegalArgumentException("unknown key " + name);
            }
        }
    }
}
