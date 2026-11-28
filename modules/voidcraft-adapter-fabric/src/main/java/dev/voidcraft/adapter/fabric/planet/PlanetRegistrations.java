package dev.voidcraft.adapter.fabric.planet;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.storage.LevelResource;

/**
 * Registers ADR-0176's planet chunk generator ({@code voidcraft:planet}) and points it at the server's terrain sets
 * before any world loads. The Luna and Mars dimensions themselves are data
 * ({@code data/voidcraft/dimension/luna.json} and {@code mars.json}).
 */
public final class PlanetRegistrations {

    public static final ResourceLocation GENERATOR = new ResourceLocation("voidcraft", "planet");

    private PlanetRegistrations() {
    }

    /** Registers the generator codec and the terrain-source hook, once. */
    public static void registerAll() {
        Registry.register(BuiltInRegistries.CHUNK_GENERATOR, GENERATOR, PlanetChunkGenerator.CODEC);
        ServerLifecycleEvents.SERVER_STARTING.register(server -> PlanetTerrainSources.configure(
                server.getWorldPath(LevelResource.ROOT), FabricLoader.getInstance().getConfigDir()));
    }
}
