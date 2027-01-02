package dev.voidcraft.adapter.fabric.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A trade commits only against the stamp the player's file carries on disk, forced there first. */
class PlayerFileStampTest {

    @TempDir
    Path dir;

    private Path write(Long stamp) throws IOException {
        CompoundTag player = new CompoundTag();
        player.putInt("DataVersion", 3465);
        if (stamp != null) {
            CompoundTag attachments = new CompoundTag();
            attachments.putLong("voidcraft:economy_stamp", stamp);
            player.put(AttachmentTarget.NBT_ATTACHMENT_KEY, attachments);
        }
        Path file = dir.resolve("00000000-0000-0000-0000-000000000001.dat");
        NbtIo.writeCompressed(player, file.toFile());
        return file;
    }

    @Test
    @DisplayName("the file's own stamp is read back, on the real file and directory forcers")
    void readsTheStampOnDisk() throws IOException {
        assertEquals(OptionalLong.of(42), PlayerFileStamp.readDurable(write(42L)));
        assertEquals(OptionalLong.of(0), PlayerFileStamp.readDurable(write(null)), "no stamp is stamp 0");
    }

    @Test
    @DisplayName("Windows: a directory that cannot be opened to force is tolerated, the file is still forced")
    void windowsDirectoryForce() throws IOException {
        Path file = write(7L);
        List<Path> forced = new ArrayList<>();
        OptionalLong stamp = PlayerFileStamp.readDurable(file, path -> forced.add(path), path -> {
            throw new AccessDeniedException(path.toString());
        });
        assertEquals(OptionalLong.of(7), stamp);
        assertEquals(List.of(file), forced);
    }

    @Test
    @DisplayName("a file that cannot be forced, is missing or is not NBT settles nothing")
    void unreadableSettlesNothing() throws IOException {
        Path file = write(9L);
        assertEquals(OptionalLong.empty(), PlayerFileStamp.readDurable(file, path -> {
            throw new IOException("disk full");
        }, path -> { }));
        assertEquals(OptionalLong.empty(), PlayerFileStamp.readDurable(dir.resolve("missing.dat")));
        Files.writeString(file, "not nbt");
        assertEquals(OptionalLong.empty(), PlayerFileStamp.readDurable(file));
    }
}
