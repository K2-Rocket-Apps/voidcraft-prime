package dev.voidcraft.adapter.fabric.client.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.client.audio.SoundSet;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SoundSetHolderTest {

    @Test
    @DisplayName("the chosen sound set survives being written and read back")
    void theChoiceRoundTrips(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("nested").resolve("voidcraft-sound-set.txt");
        for (SoundSet set : SoundSet.values()) {
            SoundSetHolder.write(file, set);
            assertEquals(set, SoundSetHolder.read(file));
        }
    }

    @Test
    @DisplayName("a missing, empty or unreadable choice is the recorded set, never a failure")
    void anUnreadableChoiceIsTheRecordedSet(@TempDir Path dir) throws IOException {
        assertEquals(SoundSet.RECORDED, SoundSetHolder.read(dir.resolve("absent.txt")));
        Path garbage = dir.resolve("garbage.txt");
        Files.writeString(garbage, "loud please");
        assertEquals(SoundSet.RECORDED, SoundSetHolder.read(garbage));
        Files.writeString(garbage, "");
        assertEquals(SoundSet.RECORDED, SoundSetHolder.read(garbage));
        assertEquals(SoundSet.RECORDED, SoundSetHolder.read(dir));
        Files.writeString(garbage, "  Classic  \n");
        assertEquals(SoundSet.CLASSIC, SoundSetHolder.read(garbage), "case and stray whitespace are forgiven");
    }
}
