package dev.voidcraft.bootstrap.planet;

import dev.voidcraft.adapter.fabric.planet.PlanetSurfaces;
import dev.voidcraft.domain.planet.terrain.HeightField;
import dev.voidcraft.domain.planet.terrain.PlanetTerrain;
import dev.voidcraft.model.planet.PlanetProfile;
import dev.voidcraft.model.planet.SurfaceSource;
import dev.voidcraft.persistence.planet.TerrainSetReader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Where a server finds each body's terrain set (ADR-0176 D3): {@code <world>/voidcraft/terrain/<body>/}, then
 * {@code config/voidcraft/terrain/<body>/}. The composition root opens each profile's terrain once, on first use,
 * keeps it for the server's life, logs which set (or none) it uses, and hands the chunk generator a
 * {@link SurfaceSource} through {@link PlanetSurfaces}.
 */
public final class PlanetTerrainSources {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft-planet");
    private static final Map<String, SurfaceSource> TERRAIN = new ConcurrentHashMap<>();
    private static volatile List<Path> roots = List.of();

    private PlanetTerrainSources() {
    }

    /** Installs the source for the generator and, at each server start, points it at that server's terrain sets. */
    public static void registerAll() {
        PlanetSurfaces.install(PlanetTerrainSources::terrain);
        ServerLifecycleEvents.SERVER_STARTING.register(server -> configure(
                server.getWorldPath(LevelResource.ROOT), FabricLoader.getInstance().getConfigDir()));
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
    }

    static SurfaceSource terrain(PlanetProfile profile) {
        return TERRAIN.computeIfAbsent(profile.id(), id -> {
            TerrainSetReader.Result result = TerrainSetReader.open(id, roots);
            LOGGER.info("planet {}: {}", id, result.detail());
            return new PlanetTerrain(profile, result.field().orElse(HeightField.FLAT), result.detail());
        });
    }
}
