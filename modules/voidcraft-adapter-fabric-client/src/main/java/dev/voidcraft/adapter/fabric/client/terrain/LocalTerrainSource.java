package dev.voidcraft.adapter.fabric.client.terrain;

import dev.voidcraft.client.terrain.TerrainLodMesh.Sample;
import dev.voidcraft.client.terrain.TerrainLodMesh.Surface;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.QuartPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;

/** Base worldgen data only. No Level, chunk, region I/O or ticket is retained by the sampling worker. */
record LocalTerrainSource(NoiseBasedChunkGenerator generator, LevelHeightAccessor height, RandomState random) implements Surface {
    static LocalTerrainSource capture(IntegratedServer server) {
        ServerLevel level = server.overworld();
        if (!(level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator generator)) {
            return null;
        }
        return new LocalTerrainSource(generator, LevelHeightAccessor.create(level.getMinBuildHeight(), level.getHeight()),
                level.getChunkSource().randomState());
    }

    @Override
    public Sample sample(int x, int z) {
        int y = generator.getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, height, random);
        var holder = generator.getBiomeSource().getNoiseBiome(
                QuartPos.fromBlock(x), QuartPos.fromBlock(y), QuartPos.fromBlock(z), random.sampler());
        Biome biome = holder.value();
        int colour;
        if (y <= generator.getSeaLevel()) {
            colour = biome.getWaterColor();
        } else if (holder.is(Biomes.DESERT) || holder.is(Biomes.BEACH)) {
            colour = 0xcfbb88;
        } else if (holder.is(Biomes.SNOWY_PLAINS) || holder.is(Biomes.SNOWY_SLOPES)
                || holder.is(Biomes.FROZEN_PEAKS) || holder.is(Biomes.JAGGED_PEAKS)) {
            colour = 0xdce5e8;
        } else if (holder.is(Biomes.STONY_PEAKS) || holder.is(Biomes.STONY_SHORE)) {
            colour = 0x8c8981;
        } else {
            colour = biome.getGrassColor(x, z);
        }
        return new Sample(y - 0.18f, colour);
    }
}
