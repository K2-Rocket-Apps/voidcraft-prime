package dev.voidcraft.adapter.fabric.planet;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;

/**
 * Registers ADR-0176's planet chunk generator ({@code voidcraft:planet}); bootstrap's {@code PlanetTerrainSources}
 * supplies its columns. The Luna and Mars dimensions themselves are data
 * ({@code data/voidcraft/dimension/luna.json} and {@code mars.json}).
 */
public final class PlanetRegistrations {

    public static final ResourceLocation GENERATOR = new ResourceLocation("voidcraft", "planet");

    private PlanetRegistrations() {
    }

    /** Registers the generator codec, once. */
    public static void registerAll() {
        Registry.register(BuiltInRegistries.CHUNK_GENERATOR, GENERATOR, PlanetChunkGenerator.CODEC);
    }
}
