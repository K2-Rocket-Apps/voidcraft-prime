package dev.voidcraft.bootstrap.farhull;

import dev.voidcraft.contract.farhull.FarHullWire;
import dev.voidcraft.domain.farhull.FarHullShapes;
import dev.voidcraft.model.farhull.FarHullLevel;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipKey;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Issue #999: a far hull's last shape on disk, so a dormant hull (one the engine has not loaded, whose sections cannot
 * be read without loading them) can still be seen from far away. One file a hull,
 * {@code <world>/voidcraft/far-hulls/hull-<engine id>.bin}, written whole to a temporary file and moved over the old
 * one; read with every count bounded. A file of another version, a truncated file or one over its size is ignored,
 * never repaired. The engine id names the file because it is what survives a restart before Voidcraft's own record of
 * a dormant ship exists; the key and epoch inside fence it.
 */
public final class FarHullFileStore {

    private static final int MAGIC = 0x56464831; // "VFH1"
    /**
     * 2 since a cell's colour is a sample of its blocks (2026-12-28): a version 1 shape let any lit block win its cell
     * at every level and drew a hull with many windows as all window, so it is ignored and the hull is scanned anew.
     */
    private static final int VERSION = 2;
    private static final int MAX_FILE_BYTES = 3 * FarHullWire.MAX_LEVEL_BYTES + 64;

    /** How a written file is put in place; {@link Files#move} outside tests, which inject what Windows throws. */
    @FunctionalInterface
    interface Mover {
        void move(Path from, Path to, java.nio.file.CopyOption... options) throws IOException;
    }

    private final Path directory;
    private final Mover mover;

    /** @param directory {@code <world>/voidcraft/far-hulls} */
    public FarHullFileStore(Path directory) {
        this(directory, Files::move);
    }

    FarHullFileStore(Path directory, Mover mover) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.mover = Objects.requireNonNull(mover, "mover");
    }

    /** @return the file of one hull */
    public Path fileOf(long engineId) {
        return directory.resolve("hull-" + Long.toUnsignedString(engineId) + ".bin");
    }

    /**
     * Writes one shape; any thread.
     *
     * @throws IOException when it could not be written
     */
    public void write(long engineId, FarHullShapes.Shape shape) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(MAGIC);
            out.writeByte(VERSION);
            out.writeLong(shape.ship().value());
            out.writeLong(shape.epoch().value());
            out.writeInt(shape.revision());
            out.writeBoolean(shape.stealthed());
            out.writeByte(shape.levels().size());
            for (FarHullLevel level : shape.levels()) {
                byte[] body = FarHullWire.encodeLevel(level);
                out.writeByte(level.level());
                out.writeInt(body.length);
                out.write(body);
            }
        }
        Files.createDirectories(directory);
        Path target = fileOf(engineId);
        Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
        Files.write(temporary, bytes.toByteArray());
        try {
            mover.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AccessDeniedException | java.nio.file.AtomicMoveNotSupportedException windows) {
            // Windows refuses an atomic replace while another process (an indexer, a scanner) holds the target open;
            // a plain replace leaves either the old file or the new one, both of which read back whole or not at all.
            mover.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * Reads one hull's shape; any thread.
     *
     * @return the shape, or empty when there is none or it is not readable
     */
    public Optional<FarHullShapes.Shape> read(long engineId) {
        Path file = fileOf(engineId);
        try {
            if (!Files.isRegularFile(file) || Files.size(file) > MAX_FILE_BYTES) {
                return Optional.empty();
            }
            byte[] data = Files.readAllBytes(file);
            try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
                if (in.readInt() != MAGIC || in.readUnsignedByte() != VERSION) {
                    return Optional.empty();
                }
                ShipKey key = new ShipKey(in.readLong());
                ShipEpoch epoch = new ShipEpoch(in.readLong());
                int revision = in.readInt();
                boolean stealthed = in.readBoolean();
                int count = in.readUnsignedByte();
                if (count < 1 || count > 3) {
                    return Optional.empty();
                }
                List<FarHullLevel> levels = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    int number = in.readUnsignedByte();
                    int length = in.readInt();
                    if (length < 1 || length > FarHullWire.MAX_LEVEL_BYTES || length > in.available()) {
                        return Optional.empty();
                    }
                    levels.add(FarHullWire.decodeLevel(number, in.readNBytes(length)));
                }
                if (in.available() != 0) {
                    return Optional.empty();
                }
                return Optional.of(new FarHullShapes.Shape(key, epoch, revision, levels, stealthed));
            }
        } catch (IOException | RuntimeException unreadable) {
            return Optional.empty();
        }
    }

    /** Deletes a hull's file: she no longer exists. */
    public void delete(long engineId) {
        try {
            Files.deleteIfExists(fileOf(engineId));
        } catch (IOException ignored) {
            // A file left behind is fenced by the engine id, which the engine never gives another ship.
        }
    }
}
