package dev.voidcraft.trial;

import com.mojang.datafixers.DataFixer;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.storage.ChunkScanAccess;
import net.minecraft.world.level.chunk.storage.EntityStorage;
import net.minecraft.world.level.entity.ChunkEntities;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import sun.reflect.ReflectionFactory;

/** Constructor experiment for the packaged server only. Unused vanilla methods are not safe to call. */
public final class ShipChunkCache extends ServerChunkCache {
    private ShipLevel owner;
    private Map<Long, LevelChunk> columns;
    private MemoryData data;

    private ShipChunkCache() {
        super(null, null, null, null, null, null, 0, 0, false, null, null, null);
        throw new AssertionError();
    }

    private static final ClassValue<Constructor<?>> BLANK = new ClassValue<>() {
        @Override protected Constructor<?> computeValue(Class<?> type) {
            try {
                return ReflectionFactory.getReflectionFactory()
                        .newConstructorForSerialization(type, Object.class.getDeclaredConstructor());
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
    };

    static <T> T empty(Class<T> type) {
        try {
            return type.cast(BLANK.get(type).newInstance());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    static Field unique(Class<?> source, Class<?> type) {
        Field result = null;
        for (Field field : source.getDeclaredFields()) {
            if (field.getType() == type) {
                if (result != null) throw new IllegalStateException("Multiple fields " + type);
                result = field;
            }
        }
        if (result == null) throw new IllegalStateException("Missing " + type);
        result.setAccessible(true);
        return result;
    }

    public static ShipChunkCache create(ServerLevel level, DataFixer fixer) {
        var result = empty(ShipChunkCache.class);
        result.owner = (ShipLevel) level;
        result.columns = new HashMap<>();
        result.data = new MemoryData(fixer);
        try {
            unique(ServerChunkCache.class, ChunkMap.class).set(result, empty(ShipChunkMap.class));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        return result;
    }

    @Override public Level getLevel() { return owner; }
    @Override public DimensionDataStorage getDataStorage() { return data; }
    @Override public ChunkScanAccess chunkScanner() {
        return (pos, visitor) -> CompletableFuture.completedFuture(null);
    }
    private ServerChunkCache host() { return owner.getServer().overworld().getChunkSource(); }
    @Override public ChunkGeneratorStructureState getGeneratorState() { return host().getGeneratorState(); }
    @Override public RandomState randomState() { return host().randomState(); }
    @Override public ChunkGenerator getGenerator() { return host().getGenerator(); }
    @Override public int getLoadedChunksCount() { return columns.size(); }
    @Override public LevelChunk getChunkNow(int x, int z) { return columns.get(ChunkPos.asLong(x, z)); }
    @Override public boolean hasChunk(int x, int z) { return getChunkNow(x, z) != null; }
    @Override public LevelChunk getChunk(int x, int z, ChunkStatus status, boolean load) {
        if (!load) return getChunkNow(x, z);
        return columns.computeIfAbsent(ChunkPos.asLong(x, z), k -> new LevelChunk(owner, new ChunkPos(k)));
    }
    @Override public void close() { columns.clear(); }

    private static final class ShipChunkMap extends ChunkMap {
        private ShipChunkMap() {
            super(null, null, null, null, null, null, null, null, null, null, null, 0, false);
            throw new AssertionError();
        }
        @Override public List<ServerPlayer> getPlayers(ChunkPos pos, boolean borderOnly) { return List.of(); }
        @Override public void close() { }
    }

    public static final class EmptyEntities extends EntityStorage {
        private EmptyEntities() {
            super(null, null, null, false, null);
            throw new AssertionError();
        }
        @Override public CompletableFuture<ChunkEntities<Entity>> loadEntities(ChunkPos pos) {
            return CompletableFuture.completedFuture(new ChunkEntities<>(pos, List.of()));
        }
        @Override public void storeEntities(ChunkEntities<Entity> entities) {
            if (!entities.isEmpty()) throw new AssertionError("Entity in private level");
        }
        @Override public void flush(boolean flush) { }
        @Override public void close() { }
    }
    public static EntityStorage entities() { return empty(EmptyEntities.class); }

    private static final class MemoryData extends DimensionDataStorage {
        private final Map<String, SavedData> values = new HashMap<>();
        MemoryData(DataFixer fixer) { super(null, fixer); }
        @SuppressWarnings("unchecked")
        @Override public <T extends SavedData> T get(Function<CompoundTag, T> read, String key) {
            return (T) values.get(key);
        }
        @Override public void set(String key, SavedData data) { values.put(key, data); }
        @Override public void save() { }
        @Override public CompoundTag readTagFromDisk(String key, int version) {
            throw new AssertionError("Disk lookup for " + key);
        }
    }
}
