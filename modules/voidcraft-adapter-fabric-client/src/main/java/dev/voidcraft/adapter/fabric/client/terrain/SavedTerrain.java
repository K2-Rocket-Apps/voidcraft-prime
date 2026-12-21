package dev.voidcraft.adapter.fabric.client.terrain;

import dev.voidcraft.adapter.fabric.terrain.IntegratedTerrainSnapshot;
import dev.voidcraft.adapter.fabric.terrain.TerrainChunkSurface;
import dev.voidcraft.client.terrain.TerrainLodPlan.Tile;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.RegionFileVersion;

/** Reads only on-disk Anvil sectors, using vanilla's compression and bounded NBT decoder. */
final class SavedTerrain {
    private static final int HEADER_COLUMNS = 1024;
    private static final int SECTOR = 4096;
    private static final int MAX_NBT = 16 * 1024 * 1024;
    private static final int MAX_CHUNKS = 256;
    private static final int MAX_REGIONS = 64;
    private static final int STITCH_REACH = 128;
    private final IntegratedTerrainSnapshot inputs;
    private final Path regions;
    private boolean incomplete;
    private volatile long reads;
    private final Set<ChunkPos> unavailable = new HashSet<>();

    private final Map<ChunkPos, Loaded> chunks = new LinkedHashMap<>(64, 0.75f, true);
    private final Map<Long, Header> headers = new LinkedHashMap<>(16, 0.75f, true);

    SavedTerrain(IntegratedTerrainSnapshot inputs) {
        this.inputs = inputs;
        regions = inputs.world().resolve("region");
    }

    long revision(Tile tile) {
        return revision(tile, new java.util.HashMap<>());
    }

    private long revision(Tile tile, Map<Long, Long> observed) {
        int minX = (tile.x() - STITCH_REACH) >> 9;
        int minZ = (tile.z() - STITCH_REACH) >> 9;
        int maxX = (tile.x() + tile.blocks() + STITCH_REACH) >> 9;
        int maxZ = (tile.z() + tile.blocks() + STITCH_REACH) >> 9;
        long result = 1;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                long key = ChunkPos.asLong(x, z);
                Long current = observed.get(key);
                if (current == null) {
                    current = stamp(path(x, z));
                    observed.put(key, current);
                }
                Header previous = headers.get(key);
                if (previous != null && previous.stamp() != current) {
                    headers.remove(key);
                }
                result = 31 * result + current;
            }
        }
        return result;
    }

    Map<Tile, Long> changed(Map<Tile, Long> previous) {
        var regionsSeen = new java.util.HashMap<Long, Long>();
        var changed = new LinkedHashMap<Tile, Long>();
        for (var entry : previous.entrySet()) {
            if (Thread.currentThread().isInterrupted()) {
                throw new java.util.concurrent.CancellationException();
            }
            if (revision(entry.getKey(), regionsSeen) != entry.getValue()) {
                changed.put(entry.getKey(), entry.getValue());
            }
        }
        return changed;
    }

    void begin() {
        incomplete = false;
        unavailable.clear();
    }

    boolean complete() {
        return !incomplete;
    }

    long reads() {
        return reads;
    }

    TerrainChunkSurface at(ChunkPos pos) {
        int regionX = pos.x >> 5;
        int regionZ = pos.z >> 5;
        Header header = header(regionX, regionZ);
        if (header.offsets() == null) {
            incomplete |= header.stamp() != 0;
            return null;
        }
        int slot = (pos.x & 31) + 32 * (pos.z & 31);
        int offset = header.offsets()[slot];
        if (offset == 0 || unavailable.contains(pos)) {
            return null;
        }
        Loaded entry = chunks.get(pos);
        if (entry == null || entry.revision() != header.stamp()) {
            entry = load(pos, path(regionX, regionZ), header.stamp(), slot, offset);
        }
        return entry == null ? null : entry.surface();
    }

    private Loaded load(ChunkPos pos, Path file, long stamp, int slot, int offset) {
        reads++;
        try (var channel = FileChannel.open(file, StandardOpenOption.READ)) {
            long from = (long) (offset >>> 8) * SECTOR;
            int sectors = offset & 255;
            if (from < 2L * SECTOR || sectors == 0 || from + 5 > channel.size()) {
                return missing(pos);
            }
            var prefix = ByteBuffer.allocate(5);
            readFully(channel, prefix, from);
            int length = prefix.getInt() - 1;
            int compression = prefix.get() & 255;
            RegionFileVersion version = RegionFileVersion.fromId(compression);
            if (version == null || length <= 0 || length > sectors * SECTOR - 5
                    || from + 5L + length > channel.size()) {
                return missing(pos);
            }
            var data = ByteBuffer.allocate(length);
            readFully(channel, data, from + 5L);
            var pointer = ByteBuffer.allocate(Integer.BYTES);
            readFully(channel, pointer, (long) slot * Integer.BYTES);
            if (pointer.getInt() != offset || stamp(file) != stamp) {
                return missing(pos);
            }
            try (var zip = version.wrap(new ByteArrayInputStream(data.array()));
                    var in = new DataInputStream(zip)) {
                var tag = NbtIo.read(in, new NbtAccounter(MAX_NBT));
                int currentVersion = SharedConstants.getCurrentVersion().getDataVersion().getVersion();
                if (tag == null || tag.getInt("xPos") != pos.x || tag.getInt("zPos") != pos.z
                        || tag.getInt("DataVersion") != currentVersion || in.read() != -1) {
                    return missing(pos);
                }
                TerrainChunkSurface surface = TerrainChunkSurface.decode(
                        tag, inputs.height().getMinBuildHeight(), inputs.height().getHeight());
                if (surface == null) {
                    return missing(pos);
                }
                var entry = new Loaded(stamp, surface);
                chunks.put(pos, entry);
                trim(chunks, MAX_CHUNKS);
                return entry;
            }
        } catch (IOException | RuntimeException unavailable) {
            if (Thread.currentThread().isInterrupted()) {
                throw new java.util.concurrent.CancellationException();
            }
            return missing(pos);
        }
    }

    private static void readFully(FileChannel channel, ByteBuffer data, long position) throws IOException {
        while (data.hasRemaining()) {
            int count = channel.read(data, position);
            if (count <= 0) {
                throw new IOException("Truncated terrain region");
            }
            position += count;
        }
        data.flip();
    }

    private Loaded missing(ChunkPos pos) {
        incomplete = true;
        unavailable.add(pos);
        return null;
    }

    private Header header(int x, int z) {
        long key = ChunkPos.asLong(x, z);
        Header header = headers.get(key);
        long now = System.nanoTime();
        if (header != null && now - header.checked() < 200_000_000) {
            return header;
        }
        Path path = path(x, z);
        long stamp = stamp(path);
        if (header == null || header.stamp() != stamp) {
            header = new Header(stamp, now, stamp == 0 ? null : readHeader(path));
        } else {
            header = new Header(stamp, now, header.offsets());
        }
        headers.put(key, header);
        trim(headers, MAX_REGIONS);
        return header;
    }

    private static int[] readHeader(Path path) {
        var data = ByteBuffer.allocate(HEADER_COLUMNS * Integer.BYTES);
        try (var channel = FileChannel.open(path, StandardOpenOption.READ)) {
            while (data.hasRemaining()) {
                if (channel.read(data) < 0) {
                    return null;
                }
            }
            data.flip();
            int[] offsets = new int[HEADER_COLUMNS];
            data.asIntBuffer().get(offsets);
            return offsets;
        } catch (IOException unavailable) {
            return null;
        }
    }

    private static long stamp(Path path) {
        try {
            var attrs = Files.readAttributes(path, BasicFileAttributes.class);
            return 31 * attrs.lastModifiedTime().to(TimeUnit.NANOSECONDS) + attrs.size();
        } catch (IOException unavailable) {
            return 0;
        }
    }

    private Path path(int x, int z) {
        return regions.resolve("r." + x + "." + z + ".mca");
    }

    private static void trim(Map<?, ?> entries, int cap) {
        if (entries.size() > cap) {
            var oldest = entries.keySet().iterator();
            oldest.next();
            oldest.remove();
        }
    }

    private record Loaded(long revision, TerrainChunkSurface surface) { }
    private record Header(long stamp, long checked, int[] offsets) { }
}
