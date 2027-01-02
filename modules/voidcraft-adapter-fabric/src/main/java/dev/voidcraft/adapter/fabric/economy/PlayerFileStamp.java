package dev.voidcraft.adapter.fabric.economy;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.OptionalLong;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;

/**
 * Reads the economy stamp a player's save file carries on disk, after forcing the file (and, where the platform
 * allows, its directory) to stable storage, so a trade is committed only against data that survives a power cut.
 */
public final class PlayerFileStamp {

    /** Forces a path to disk; swapped in tests. */
    @FunctionalInterface
    public interface Forcer {
        /** @param path a file or directory */
        void force(Path path) throws IOException;
    }

    /** The real forcer: a file through a write channel (Windows refuses to flush a read-only handle). */
    public static final Forcer FILE = path -> {
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.WRITE)) {
            channel.force(true);
        }
    };

    /** The real directory forcer: Linux allows it, Windows refuses to open a directory and is tolerated. */
    public static final Forcer DIRECTORY = path -> {
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
            channel.force(true);
        }
    };

    private PlayerFileStamp() {
    }

    /**
     * @param file the player's {@code <uuid>.dat}
     * @return the stamp the file carries (0 when it carries none), or empty when it could not be made durable or read
     */
    public static OptionalLong readDurable(Path file) {
        return readDurable(file, FILE, DIRECTORY);
    }

    /** As {@link #readDurable(Path)}, with the forcers given. */
    public static OptionalLong readDurable(Path file, Forcer fileForcer, Forcer directoryForcer) {
        try {
            fileForcer.force(file);
        } catch (IOException | RuntimeException failed) {
            return OptionalLong.empty();
        }
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            try {
                directoryForcer.force(parent);
            } catch (IOException | RuntimeException windows) {
                // Windows cannot open a directory to force it; the file itself is forced, as every store does.
            }
        }
        try {
            CompoundTag tag = NbtIo.readCompressed(file.toFile());
            return OptionalLong.of(stampOf(tag));
        } catch (IOException | RuntimeException unreadable) {
            return OptionalLong.empty();
        }
    }

    /** @return the stamp a player tag carries, 0 when none */
    public static long stampOf(CompoundTag playerTag) {
        if (!playerTag.contains(AttachmentTarget.NBT_ATTACHMENT_KEY, Tag.TAG_COMPOUND)) {
            return 0;
        }
        CompoundTag attachments = playerTag.getCompound(AttachmentTarget.NBT_ATTACHMENT_KEY);
        return attachments.getLong(EconomyStamp.ID.toString());
    }
}
