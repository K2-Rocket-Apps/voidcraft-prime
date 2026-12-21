package dev.voidcraft.adapter.fabric.client.terrain;

import dev.voidcraft.adapter.fabric.terrain.IntegratedTerrainSnapshot;
import dev.voidcraft.client.terrain.TerrainLodMesh.Material;
import dev.voidcraft.client.terrain.TerrainLodMesh.Sample;
import dev.voidcraft.client.terrain.TerrainLodMesh.Surface;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.locks.LockSupport;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.levelgen.Heightmap;

/** Base worldgen data only. No Level, chunk, region I/O or ticket is retained by the sampling worker. */
final class LocalTerrainSource implements Surface {
    private static final int MAX_COLUMNS = 16_384;
    private static final long WINDOW_NS = 50_000_000;
    private final IntegratedTerrainSnapshot inputs;
    private final long allowedNs;
    private final Map<Long, Sample> columns = new LinkedHashMap<>();
    private long windowEnds = System.nanoTime();
    private long sampledNs;

    LocalTerrainSource(IntegratedTerrainSnapshot inputs, int dutyPercent) {
        this.inputs = inputs;
        allowedNs = WINDOW_NS * dutyPercent / 100;
    }

    @Override
    public Sample sample(int x, int z) {
        long key = ((long) x << 32) | (z & 0xffffffffL);
        Sample cached = columns.get(key);
        if (cached != null) {
            return cached;
        }
        long now = System.nanoTime();
        while (windowEnds - now > 0 && sampledNs >= allowedNs) {
            if (Thread.currentThread().isInterrupted()) {
                throw new CancellationException();
            }
            LockSupport.parkNanos(windowEnds - now);
            now = System.nanoTime();
        }
        if (windowEnds - now <= 0) {
            windowEnds = now + WINDOW_NS;
            sampledNs = 0;
        }
        Sample sampled = readColumn(x, z);
        sampledNs += System.nanoTime() - now;
        if (columns.size() >= MAX_COLUMNS) {
            var oldest = columns.keySet().iterator();
            oldest.next();
            oldest.remove();
        }
        columns.put(key, sampled);
        return sampled;
    }

    int seaLevel() {
        return inputs.generator().getSeaLevel();
    }

    private Sample readColumn(int x, int z) {
        var generator = inputs.generator();
        int y = generator.getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, inputs.height(), inputs.randomState());
        var holder = generator.getBiomeSource().getNoiseBiome(
                QuartPos.fromBlock(x), QuartPos.fromBlock(y), QuartPos.fromBlock(z), inputs.randomState().sampler());
        Biome biome = holder.value();
        Material material = material(holder, y, generator.getSeaLevel());
        int tint = material == Material.WATER ? biome.getWaterColor() : biome.getGrassColor(x, z);
        return new Sample(y - 0.18f, tint, material);
    }

    private static Material material(Holder<Biome> biome, int height, int seaLevel) {
        if (height <= seaLevel) {
            return Material.WATER;
        }
        if (biome.is(Biomes.BEACH) || biome.is(Biomes.DESERT) || biome.is(Biomes.SNOWY_BEACH)) {
            return Material.SAND;
        }
        if (biome.is(Biomes.SNOWY_PLAINS) || biome.is(Biomes.SNOWY_SLOPES)
                || biome.is(Biomes.FROZEN_PEAKS) || biome.is(Biomes.JAGGED_PEAKS)
                || biome.is(Biomes.ICE_SPIKES) || biome.is(Biomes.GROVE)) {
            return Material.SNOW;
        }
        if (biome.is(Biomes.STONY_PEAKS) || biome.is(Biomes.STONY_SHORE)) {
            return Material.STONE;
        }
        if (biome.is(Biomes.BADLANDS) || biome.is(Biomes.ERODED_BADLANDS) || biome.is(Biomes.WOODED_BADLANDS)) {
            return Material.TERRACOTTA;
        }
        if (biome.is(Biomes.TAIGA) || biome.is(Biomes.OLD_GROWTH_PINE_TAIGA)
                || biome.is(Biomes.OLD_GROWTH_SPRUCE_TAIGA) || biome.is(Biomes.SNOWY_TAIGA)) {
            return Material.SPRUCE_FOREST;
        }
        if (biome.is(Biomes.FOREST) || biome.is(Biomes.FLOWER_FOREST) || biome.is(Biomes.BIRCH_FOREST)
                || biome.is(Biomes.OLD_GROWTH_BIRCH_FOREST) || biome.is(Biomes.DARK_FOREST)
                || biome.is(Biomes.JUNGLE) || biome.is(Biomes.SPARSE_JUNGLE) || biome.is(Biomes.BAMBOO_JUNGLE)) {
            return Material.OAK_FOREST;
        }
        return Material.GRASS;
    }
}
