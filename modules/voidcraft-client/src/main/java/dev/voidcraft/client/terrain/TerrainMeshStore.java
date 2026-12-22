package dev.voidcraft.client.terrain;

import dev.voidcraft.client.terrain.TerrainLodPlan.Tile;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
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
    private static final long TOUCH_INTERVAL_MS = 60_000;
    private final Path directory;
    private int writes;

    public TerrainMeshStore(Path directory) {
        this.directory = directory;
    }

    public TerrainLodMesh read(Tile tile, long revision) {
        return read(tile, revision, true);
    }

    public TerrainLodMesh read(Tile tile, long revision, boolean inView) {
        Path path = path(tile);
        try {
            var attributes = Files.readAttributes(path, BasicFileAttributes.class);
            if (!attributes.isRegularFile() || attributes.size() > MAX_RECORD) {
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
                if (in.read() != -1) {
                    return null;
                }
                long now = System.currentTimeMillis();
                if (inView && now - attributes.lastModifiedTime().toMillis() >= TOUCH_INTERVAL_MS) {
                    touch(path, now);
                }
                return mesh;
            }
        } catch (IOException | IllegalArgumentException unavailable) {
            return null;
        }
    }

    public long write(Tile tile, long revision, TerrainLodMesh mesh) {
        return write(tile, revision, mesh, () -> { });
    }

    public long write(Tile tile, long revision, TerrainLodMesh mesh, Runnable checkpoint) {
        Path temp = null;
        try {
            Files.createDirectories(directory);
            if (writes % 64 == 0) {
                prune(checkpoint);
            }
            writes++;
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
            if (size > MAX_RECORD) {
                return 0;
            }
            checkpoint.run();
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

    private static void touch(Path path, long now) {
        try {
            Files.setLastModifiedTime(path, FileTime.fromMillis(now));
        } catch (IOException unavailable) {
            // Read-only caches remain usable.
        }
    }

    private void prune(Runnable checkpoint) throws IOException {
        var records = new ArrayList<Record>();
        long bytes = 0;
        try (var paths = Files.newDirectoryStream(directory)) {
            for (Path path : paths) {
                checkpoint.run();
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
            checkpoint.run();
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
