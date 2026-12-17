package dev.voidcraft.adapter.fabric.client.terrain;

import dev.voidcraft.adapter.fabric.terrain.IntegratedTerrainSnapshot;
import dev.voidcraft.client.terrain.TerrainLodMesh.Sample;
import dev.voidcraft.client.terrain.TerrainLodMesh.Surface;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.locks.LockSupport;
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

    private Sample readColumn(int x, int z) {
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
