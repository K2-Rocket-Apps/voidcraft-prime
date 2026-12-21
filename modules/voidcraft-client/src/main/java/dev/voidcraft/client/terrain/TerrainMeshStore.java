package dev.voidcraft.client.terrain;

import dev.voidcraft.client.terrain.TerrainLodPlan.Tile;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Disposable, versioned compressed meshes owned by one world and dimension. Worker-thread only. */
public final class TerrainMeshStore {
    private static final int MAGIC = 0x56434c44;
    private static final int VERSION = 3;
    private static final long MAX_RECORD = 64 * 1024;
    private static final long MAX_BYTES = 64 * 1024 * 1024;
    private static final int MAX_FILES = 8192;
    private final Path directory;
    private int writes;

    public TerrainMeshStore(Path directory) {
        this.directory = directory;
    }

    public TerrainLodMesh read(Tile tile, long revision) {
        Path path = path(tile);
        try {
            if (Files.size(path) > MAX_RECORD) {
                return null;
            }
            try (var file = Files.newInputStream(path);
                    var zip = new GZIPInputStream(file);
                    var in = new DataInputStream(zip)) {
                if (in.readInt() != MAGIC || in.readInt() != VERSION || in.readLong() != revision
                        || in.readInt() != tile.x() || in.readInt() != tile.z() || in.readInt() != tile.blocks()
                        || in.readBoolean() != tile.coverage()) {
                    return null;
                }
                TerrainLodMesh mesh = TerrainLodMesh.read(in, tile.blocks());
                return in.read() == -1 ? mesh : null;
            }
        } catch (IOException | IllegalArgumentException unavailable) {
            return null;
        }
    }

    public long write(Tile tile, long revision, TerrainLodMesh mesh) {
        Path temp = null;
        try {
            Files.createDirectories(directory);
            if (writes++ % 64 == 0) {
                prune();
            }
            temp = Files.createTempFile(directory, "mesh-", ".tmp");
            try (var file = Files.newOutputStream(temp);
                    var zip = new GZIPOutputStream(file);
                    var out = new DataOutputStream(zip)) {
                out.writeInt(MAGIC);
                out.writeInt(VERSION);
                out.writeLong(revision);
                out.writeInt(tile.x());
                out.writeInt(tile.z());
                out.writeInt(tile.blocks());
                out.writeBoolean(tile.coverage());
                mesh.write(out);
            }
            long size = Files.size(temp);
            Files.move(temp, path(tile), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return size;
        } catch (IOException | IllegalArgumentException unavailable) {
            return 0;
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException unavailable) {
                    // A failed cleanup remains a disposable temp file for the next prune.
                }
            }
        }
    }

    private void prune() throws IOException {
        var records = new ArrayList<Record>();
        long bytes = 0;
        try (var paths = Files.newDirectoryStream(directory)) {
            for (Path path : paths) {
                String name = path.getFileName().toString();
                if (name.startsWith("mesh-") && name.endsWith(".tmp")) {
                    Files.deleteIfExists(path);
                } else if (name.endsWith(".tile")) {
                    long size = Files.size(path);
                    bytes += size;
                    records.add(new Record(path, size, Files.getLastModifiedTime(path).toMillis()));
                }
            }
        }
        if (records.size() < MAX_FILES - 64 && bytes < MAX_BYTES - 64 * MAX_RECORD) {
            return;
        }
        records.sort(Comparator.comparingLong(Record::written));
        int remaining = records.size();
        for (Record record : records) {
            if (remaining < MAX_FILES - 64 && bytes < MAX_BYTES - 64 * MAX_RECORD) {
                break;
            }
            Files.deleteIfExists(record.path());
            bytes -= record.bytes();
            remaining--;
        }
    }

    private Path path(Tile tile) {
        String layer = tile.coverage() ? "_coverage" : "";
        return directory.resolve(tile.x() + "_" + tile.z() + "_" + tile.blocks() + layer + ".tile");
    }

    private record Record(Path path, long bytes, long written) { }
}
