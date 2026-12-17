package dev.voidcraft.adapter.fabric.client.terrain;

import dev.voidcraft.adapter.fabric.terrain.IntegratedTerrainSnapshot;
import dev.voidcraft.client.terrain.TerrainLodMesh.Sample;
import dev.voidcraft.client.terrain.TerrainLodMesh.Surface;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.levelgen.Heightmap;

/** Base worldgen data only. No Level, chunk, region I/O or ticket is retained by the sampling worker. */
record LocalTerrainSource(IntegratedTerrainSnapshot inputs) implements Surface {
    @Override
    public Sample sample(int x, int z) {
        var generator = inputs.generator();
        int y = generator.getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, inputs.height(), inputs.randomState());
        var holder = generator.getBiomeSource().getNoiseBiome(
                QuartPos.fromBlock(x), QuartPos.fromBlock(y), QuartPos.fromBlock(z), inputs.randomState().sampler());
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
