package dev.voidcraft.adapter.fabric.planet;

import dev.voidcraft.domain.planet.terrain.HeightField;
import dev.voidcraft.domain.planet.terrain.PlanetTerrain;
import dev.voidcraft.model.planet.PlanetProfile;
import dev.voidcraft.persistence.planet.TerrainSetReader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Where a server finds each body's terrain set (ADR-0176 D3): {@code <world>/voidcraft/terrain/<body>/}, then
 * {@code config/voidcraft/terrain/<body>/}. Each profile's terrain is opened once, on first use, and kept for the
 * server's life; the outcome is logged once, so an operator can see which set (or none) a world uses.
 */
public final class PlanetTerrainSources {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft-planet");
    private static final Map<String, PlanetTerrain> TERRAIN = new ConcurrentHashMap<>();
    private static final Map<String, String> DESCRIPTION = new ConcurrentHashMap<>();
    private static volatile List<Path> roots = List.of();

    private PlanetTerrainSources() {
    }

    /** Called as the server starts, before any planet chunk generates. */
    public static void configure(Path worldDirectory, Path configDirectory) {
        List<Path> next = new ArrayList<>();
        if (worldDirectory != null) {
            next.add(worldDirectory.resolve("voidcraft").resolve("terrain"));
        }
        if (configDirectory != null) {
            next.add(configDirectory.resolve("voidcraft").resolve("terrain"));
        }
        roots = List.copyOf(next);
        TERRAIN.clear();
        DESCRIPTION.clear();
    }

    static PlanetTerrain terrain(PlanetProfile profile) {
        return TERRAIN.computeIfAbsent(profile.id(), id -> {
            TerrainSetReader.Result result = TerrainSetReader.open(id, roots);
            DESCRIPTION.put(id, result.detail());
            LOGGER.info("planet {}: {}", id, result.detail());
            return new PlanetTerrain(profile, result.field().orElse(HeightField.FLAT));
        });
    }

    static String describe(PlanetProfile profile) {
        return DESCRIPTION.getOrDefault(profile.id(), "not loaded");
    }
}
