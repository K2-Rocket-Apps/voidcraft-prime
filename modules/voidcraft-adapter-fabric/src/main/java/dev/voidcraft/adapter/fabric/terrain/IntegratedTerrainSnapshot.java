package dev.voidcraft.adapter.fabric.terrain;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.storage.LevelResource;

/** The integrated terrain source. Publication contains no live Level or mutable chunk. */
public record IntegratedTerrainSnapshot(NoiseBasedChunkGenerator generator, LevelHeightAccessor height,
        RandomState randomState, Path world, String fingerprint, LiveSurfaces live) {
    private static volatile Publication local;

    public static void register() {
        ServerLifecycleEvents.SERVER_STARTED.register(IntegratedTerrainSnapshot::publish);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            Publication current = local;
            if (current != null && current.identity() == server) {
                local = null;
            }
        });
        ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
            var snapshot = forServer(level.getServer());
            if (snapshot != null && level.dimension() == Level.OVERWORLD) {
                snapshot.live.onUnload(chunk, level.getServer().getTickCount());
            }
        });
        ServerTickEvents.END_WORLD_TICK.register(level -> {
            var snapshot = forServer(level.getServer());
            if (snapshot != null && level.dimension() == Level.OVERWORLD) {
                snapshot.live.capture(level);
            }
        });
        ServerTickEvents.START_SERVER_TICK.register(server -> {
            var snapshot = forServer(server);
            if (snapshot != null) {
                snapshot.live.tickStarted = System.nanoTime();
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var snapshot = forServer(server);
            if (snapshot != null && snapshot.live.tickStarted != 0) {
                snapshot.live.recordTick(System.nanoTime() - snapshot.live.tickStarted);
            }
        });
    }

    public static void blockChanged(LevelChunk chunk, BlockPos pos) {
        RemoteTerrainService.blockChanged(chunk, pos); // Issue #1002: pages a server sent are stale
        if (chunk.getLevel() instanceof ServerLevel level && level.dimension() == Level.OVERWORLD) {
            var snapshot = forServer(level.getServer());
            if (snapshot != null
                    && pos.getY() >= chunk.getHeight(Heightmap.Types.WORLD_SURFACE, pos.getX(), pos.getZ())) {
                snapshot.live.mark(chunk.getPos());
            }
        }
    }

    private static void publish(MinecraftServer server) {
        if (server.isDedicatedServer()) {
            return;
        }
        ServerLevel level = server.overworld();
        var cache = level.getChunkSource();
        if (cache.getGenerator() instanceof NoiseBasedChunkGenerator generator) {
            var ops = RegistryOps.create(NbtOps.INSTANCE, level.registryAccess());
            String settings = NoiseGeneratorSettings.DIRECT_CODEC
                    .encodeStart(ops, generator.generatorSettings().value())
                    .result().map(Object::toString).orElse("");
            String biomeSource = net.minecraft.world.level.biome.BiomeSource.CODEC
                    .encodeStart(ops, generator.getBiomeSource()).result().map(Object::toString).orElse("");
            var selected = server.getPackRepository().getSelectedPacks().stream().map(pack -> pack.getId()).toList();
            String fingerprint = level.dimension().location() + ":" + level.getSeed() + ":"
                    + SharedConstants.getCurrentVersion().getDataVersion().getVersion()
                    + ":" + settings + ":" + biomeSource + ":" + selected;
            var snapshot = new IntegratedTerrainSnapshot(generator,
                    LevelHeightAccessor.create(level.getMinBuildHeight(), level.getHeight()), cache.randomState(),
                    server.getWorldPath(LevelResource.ROOT), fingerprint, new LiveSurfaces());
            local = new Publication(server, snapshot);
        }
    }

    public static IntegratedTerrainSnapshot forServer(Object identity) {
        Publication current = local;
        return current != null && current.identity() == identity ? current.snapshot() : null;
    }

    private record Publication(Object identity, IntegratedTerrainSnapshot snapshot) { }

    public static final class LiveSurfaces {
        private static final int MAX_CHUNKS = 512;
        private static final int MAX_DIRTY = 4096;
        private static final int MAX_CHANGES = 1024;
        private static final long TICK_HEADROOM_NS = 40_000_000;
        private static final long SURFACE_WINDOW_NS = 1_000_000;
        private static final int MAX_DIRTY_CHECKS = 64;
        private final LinkedHashSet<ChunkPos> dirty = new LinkedHashSet<>();
        private final LinkedHashMap<ChunkPos, TerrainChunkSurface> snapshots = new LinkedHashMap<>();
        private final ArrayDeque<ChunkPos> history = new ArrayDeque<>();
        private long sequence;
        private int budgetTick = -1;
        private int captured;
        private volatile Interest interest;
        private long tickStarted;
        private int healthyTicks;
        private volatile boolean prefetchAllowed = true;

        private void recordTick(long elapsed) {
            if (elapsed >= TICK_HEADROOM_NS) {
                healthyTicks = 0;
                prefetchAllowed = false;
            } else if (!prefetchAllowed && ++healthyTicks >= 20) {
                prefetchAllowed = true;
            }
        }

        public boolean prefetchAllowed() {
            return prefetchAllowed;
        }

        public void interest(int x, int z, int radius) {
            interest = new Interest(x, z, radius);
        }

        public void clearInterest() {
            interest = null;
        }

        public synchronized TerrainChunkSurface at(ChunkPos pos) {
            return snapshots.get(pos);
        }

        public synchronized long sequence() {
            return sequence;
        }

        public synchronized boolean hasSurfaceAround(int x, int z, int width) {
            int minX = (x - 128) >> 4;
            int minZ = (z - 128) >> 4;
            int maxX = (x + width + 128) >> 4;
            int maxZ = (z + width + 128) >> 4;
            for (ChunkPos chunk : snapshots.keySet()) {
                if (chunk.x >= minX && chunk.x <= maxX && chunk.z >= minZ && chunk.z <= maxZ) {
                    return true;
                }
            }
            return false;
        }

        public synchronized Changes changesAfter(long last) {
            if (last == sequence) {
                return new Changes(sequence, List.of(), false);
            }
            if (sequence - last > history.size()) {
                return new Changes(sequence, List.of(), true);
            }
            var result = new ArrayList<ChunkPos>();
            long first = sequence - history.size();
            for (ChunkPos pos : history) {
                if (++first > last) {
                    result.add(pos);
                }
            }
            return new Changes(sequence, List.copyOf(result), false);
        }

        private void mark(ChunkPos pos) {
            if (dirty.add(pos) && dirty.size() > MAX_DIRTY) {
                ChunkPos oldest = dirty.iterator().next();
                dirty.remove(oldest);
                publish(oldest, null);
            }
        }

        private void onUnload(LevelChunk chunk, int tick) {
            ChunkPos pos = chunk.getPos();
            if (dirty.remove(pos)) {
                Interest current = interest;
                boolean needed = (current != null && current.contains(pos)) || at(pos) != null;
                if (needed) {
                    publish(pos, takeBudget(tick) ? TerrainChunkSurface.capture(chunk) : null);
                }
            }
        }

        private void capture(ServerLevel level) {
            Interest current = interest;
            if (current == null || dirty.isEmpty()) {
                return;
            }
            int tick = level.getServer().getTickCount();
            int checks = Math.min(dirty.size(), MAX_DIRTY_CHECKS);
            long deadline = System.nanoTime() + SURFACE_WINDOW_NS;
            while (checks-- > 0 && !dirty.isEmpty() && System.nanoTime() - deadline < 0) {
                var iterator = dirty.iterator();
                ChunkPos pos = iterator.next();
                iterator.remove();
                if (!current.contains(pos)) {
                    dirty.add(pos);
                    continue;
                }
                if (!takeBudget(tick)) {
                    dirty.add(pos);
                    return;
                }
                LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x, pos.z);
                publish(pos, chunk == null ? null : TerrainChunkSurface.capture(chunk));
            }
        }

        private boolean takeBudget(int tick) {
            if (budgetTick != tick) {
                budgetTick = tick;
                captured = 0;
            }
            if (captured == 2) {
                return false;
            }
            captured++;
            return true;
        }

        private synchronized void publish(ChunkPos pos, TerrainChunkSurface snapshot) {
            if (snapshot == null) {
                snapshots.remove(pos);
            } else {
                snapshots.put(pos, snapshot);
                if (snapshots.size() > MAX_CHUNKS) {
                    ChunkPos first = snapshots.keySet().iterator().next();
                    snapshots.remove(first);
                    notice(first);
                }
            }
            notice(pos);
        }

        private void notice(ChunkPos pos) {
            if (history.size() == MAX_CHANGES) {
                history.removeFirst();
            }
            history.addLast(pos);
            sequence++;
        }

        private record Interest(int x, int z, int radius) {
            boolean contains(ChunkPos pos) {
                return Math.abs(pos.x - x) <= radius && Math.abs(pos.z - z) <= radius;
            }
        }
    }

    public record Changes(long sequence, List<ChunkPos> chunks, boolean overflow) { }
}
