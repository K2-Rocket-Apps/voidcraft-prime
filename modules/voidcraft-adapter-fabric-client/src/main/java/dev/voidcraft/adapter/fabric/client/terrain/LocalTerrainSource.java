package dev.voidcraft.adapter.fabric.client.terrain;

import dev.voidcraft.adapter.fabric.terrain.IntegratedTerrainSnapshot;
import dev.voidcraft.adapter.fabric.terrain.TerrainChunkSurface;
import dev.voidcraft.client.terrain.TerrainLodMesh;
import dev.voidcraft.client.terrain.TerrainLodPlan.Tile;
import dev.voidcraft.client.terrain.TerrainMeshStore;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import dev.voidcraft.client.terrain.TerrainLodMesh.Material;
import dev.voidcraft.client.terrain.TerrainLodMesh.Sample;
import dev.voidcraft.client.terrain.TerrainLodMesh.Surface;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.CRC32;
import java.util.concurrent.locks.LockSupport;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.levelgen.Heightmap;

/** A worker-owned terrain source with no Level, live chunk or chunk ticket. */
final class LocalTerrainSource implements Surface, TerrainSource {
    private static final int MAX_COLUMNS = 16_384;
    private static final long WINDOW_NS = 50_000_000;
    private final IntegratedTerrainSnapshot inputs;
    private volatile long allowedNs;
    private final ResourceManager resources;
    private final TerrainMeshStore store;
    private final SavedTerrain saved;
    private final AtomicLong hits = new AtomicLong();
    private final AtomicLong builds = new AtomicLong();
    private final AtomicLong written = new AtomicLong();
    private final AtomicLong nativeColumns = new AtomicLong();
    private final AtomicLong editedColumns = new AtomicLong();
    private int maximumCoverage;
    private final long started = System.nanoTime();
    private Long identity;
    private boolean diskAllowed = true;
    private boolean readsLive;
    private final Map<Long, Sample> columns = new LinkedHashMap<>(256, 0.75f, true);
    private long windowEnds = System.nanoTime();
    private long cpuAtWindow;
    private boolean speculative;

    LocalTerrainSource(IntegratedTerrainSnapshot inputs, int dutyPercent, ResourceManager resources) {
        this.inputs = inputs;
        this.resources = resources;
        setDuty(dutyPercent);
        saved = new SavedTerrain(inputs);
        store = new TerrainMeshStore(inputs.world().resolve("voidcraft").resolve("terrain-lod").resolve("overworld"));
    }

    @Override
    public void setDuty(int percent) {
        allowedNs = WINDOW_NS * percent / 100;
    }

    @Override
    public void interest(int x, int z, int radius) {
        inputs.live().interest(x, z, radius);
    }

    @Override
    public void clearInterest() {
        inputs.live().clearInterest();
    }

    @Override
    public boolean prefetchAllowed() {
        return inputs.live().prefetchAllowed();
    }

    @Override
    public IntegratedTerrainSnapshot.Changes changesAfter(long sequence) {
        return inputs.live().changesAfter(sequence);
    }

    @Override
    public long sequence() {
        return inputs.live().sequence();
    }

    @Override
    public Map<Tile, Long> changedSavedRegions(Map<Tile, Long> previous) {
        speculative = false;
        return saved.changed(previous, this::checkpoint);
    }

    @Override
    public MeshResult mesh(Tile tile, boolean ahead) {
        speculative = ahead;
        long began = System.nanoTime();
        checkpoint();
        if (identity == null) {
            identity = fingerprint();
        }
        var atStart = inputs.live().sequence();
        boolean liveInTile = inputs.live().hasSurfaceAround(tile.x(), tile.z(), tile.blocks());
        long savedRevision = saved.revision(tile);
        long revision = 31 * identity + savedRevision;
        if (diskAllowed && !liveInTile) {
            TerrainLodMesh disk = store.read(tile, revision, !speculative);
            if (disk != null) {
                hits.incrementAndGet();
                return new MeshResult(disk, savedRevision, System.nanoTime() - began);
            }
        }
        readsLive = false;
        saved.begin();
        TerrainLodMesh mesh = TerrainLodMesh.build(tile, this);
        checkpoint();
        builds.incrementAndGet();
        if (diskAllowed && !readsLive && !liveInTile && saved.complete() && !Thread.currentThread().isInterrupted()
                && inputs.live().sequence() == atStart
                && saved.revision(tile) == savedRevision) {
            written.addAndGet(store.write(tile, revision, mesh, this::checkpoint));
        }
        return new MeshResult(mesh, savedRevision, System.nanoTime() - began);
    }

    @Override
    public void visible(float radius) {
        maximumCoverage = Math.max(maximumCoverage, (int) radius);
    }

    @Override
    public String statistics() {
        return "hits=" + hits.get() + " builds=" + builds.get() + " compressedBytes=" + written.get()
                + " savedChunkReads=" + saved.reads() + " nativeColumns=" + nativeColumns.get()
                + " editedColumns=" + editedColumns.get() + " maxRadius=" + maximumCoverage
                + " seconds=" + (System.nanoTime() - started) / 1_000_000_000.0;
    }

    private long fingerprint() {
        var crc = new CRC32();
        crc.update(inputs.fingerprint().getBytes(StandardCharsets.UTF_8));
        for (String file : new String[] {"textures/colormap/grass.png", "textures/colormap/foliage.png"}) {
            checkpoint();
            var resource = resources.getResource(new ResourceLocation(file));
            if (resource.isPresent()) {
                try (var stream = resource.get().open()) {
                    byte[] bytes = stream.readNBytes(4 * 1024 * 1024 + 1);
                    diskAllowed &= bytes.length <= 4 * 1024 * 1024;
                    crc.update(bytes);
                } catch (IOException unavailable) {
                    diskAllowed = false;
                }
            }
        }
        Path packs = inputs.world().resolve("datapacks");
        if (Files.isDirectory(packs)) {
            try (var parents = Files.walk(packs)) {
                var entries = parents.limit(4097).sorted().toList();
                if (entries.size() > 4096) {
                    diskAllowed = false;
                    return crc.getValue();
                }
                long remaining = 32L * 1024 * 1024;
                for (Path path : entries) {
                    checkpoint();
                    if (Files.isSymbolicLink(path)) {
                        diskAllowed = false;
                        break;
                    }
                    if (!Files.isRegularFile(path)) {
                        continue;
                    }
                    long size = Files.size(path);
                    if (size > remaining) {
                        diskAllowed = false;
                        break;
                    }
                    remaining -= size;
                    crc.update(packs.relativize(path).toString().getBytes(StandardCharsets.UTF_8));
                    try (var stream = Files.newInputStream(path)) {
                        crc.update(stream.readNBytes((int) size));
                    }
                }
            } catch (IOException | java.io.UncheckedIOException unavailable) {
                diskAllowed = false;
            }
        }
        return crc.getValue();
    }

    @Override
    public Sample sample(int x, int z) {
        checkpoint();
        var chunk = new ChunkPos(x >> 4, z >> 4);
        TerrainChunkSurface world = inputs.live().at(chunk);
        boolean edited = world != null;
        if (edited) {
            readsLive = true;
        } else {
            world = saved.at(chunk);
        }
        TerrainChunkSurface.Column actual = world == null ? null : world.at(x, z);
        if (actual != null) {
            nativeColumns.incrementAndGet();
            if (edited) {
                editedColumns.incrementAndGet();
            }
            return nativeColumn(x, z, actual);
        }
        long key = ((long) x << 32) | (z & 0xffffffffL);
        Sample cached = columns.get(key);
        if (cached != null) {
            return cached;
        }
        Sample sampled = readColumn(x, z);
        if (columns.size() >= MAX_COLUMNS) {
            var oldest = columns.keySet().iterator();
            oldest.next();
            oldest.remove();
        }
        columns.put(key, sampled);
        return sampled;
    }

    private void checkpoint() {
        long limit = speculative ? allowedNs / 2 : allowedNs;
        while (true) {
            if (Thread.currentThread().isInterrupted()) {
                throw new CancellationException();
            }
            long now = System.nanoTime();
            long cpu = WorkerClock.nanos();
            if (cpu < 0) {
                cpu = now;
            }
            if (now - windowEnds >= 0) {
                windowEnds = now + WINDOW_NS;
                cpuAtWindow = cpu;
            }
            if (cpu - cpuAtWindow < limit) {
                return;
            }
            LockSupport.parkNanos(windowEnds - now);
        }
    }

    private static final class WorkerClock {
        private static final ThreadMXBean CPU = ManagementFactory.getThreadMXBean();

        private static long nanos() {
            return CPU.isCurrentThreadCpuTimeSupported() ? CPU.getCurrentThreadCpuTime() : -1;
        }
    }

    @Override
    public int seaLevel() {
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

    private Sample nativeColumn(int x, int z, TerrainChunkSurface.Column column) {
        var generator = inputs.generator();
        var biome = generator.getBiomeSource().getNoiseBiome(QuartPos.fromBlock(x),
                QuartPos.fromBlock(column.top()), QuartPos.fromBlock(z), inputs.randomState().sampler()).value();
        String block = column.blockId();
        Material material = nativeMaterial(block);
        int tint = switch (material) {
            case WATER -> biome.getWaterColor();
            case OAK_FOREST, SPRUCE_FOREST -> biome.getFoliageColor();
            case GRASS -> biome.getGrassColor(x, z);
            default -> 0xffffff;
        };
        if (material == Material.TERRACOTTA && !block.contains("terracotta")) {
            tint = 0xb69878;
        }
        return new Sample(column.top() - 0.12f, tint, material);
    }

    private static Material nativeMaterial(String block) {
        if (block.equals("minecraft:water") || block.equals("minecraft:bubble_column")
                || block.endsWith(":kelp") || block.endsWith(":kelp_plant") || block.endsWith(":seagrass")) {
            return Material.WATER;
        }
        if (block.contains("spruce_leaves") || block.contains("pine_leaves")) {
            return Material.SPRUCE_FOREST;
        }
        if (block.endsWith("_leaves") || block.endsWith(":vine")) {
            return Material.OAK_FOREST;
        }
        if (block.contains("snow") || block.endsWith("_ice") || block.endsWith(":ice")) {
            return Material.SNOW;
        }
        if (block.contains("sand") && !block.contains("sandstone")) {
            return Material.SAND;
        }
        if (block.endsWith("terracotta") || block.endsWith("_planks") || block.endsWith(":dirt")
                || block.endsWith("_log") || block.endsWith(":mud")) {
            return Material.TERRACOTTA;
        }
        if (block.endsWith(":grass_block") || block.endsWith(":moss_block") || block.endsWith(":podzol")
                || block.endsWith(":short_grass") || block.endsWith(":fern") || block.endsWith(":tall_grass")
                || block.endsWith(":grass") || block.endsWith(":air")) {
            return Material.GRASS;
        }
        return Material.STONE;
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
