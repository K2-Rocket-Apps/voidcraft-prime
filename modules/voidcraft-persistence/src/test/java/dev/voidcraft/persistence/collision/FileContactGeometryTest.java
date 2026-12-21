package dev.voidcraft.persistence.collision;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileContactGeometryTest {
    @TempDir
    Path directory;

    @Test
    void onlyOneTerminalImageCanBePublishedPerEpisode() throws IOException {
        var store = FileContactGeometry.open(directory);
        byte[] data = new byte[]{4, 5, 6};
        store.write(3, 2, out -> out.write(data));
        var reboot = FileContactGeometry.open(directory);
        reboot.write(3, 2, out -> out.write(data));
        assertThrows(IOException.class, () -> reboot.write(3, 2, out -> out.write(8)));
        assertThrows(IOException.class, () -> reboot.read(4, 2, InputStream::readAllBytes));
        assertThrows(IOException.class, () -> reboot.read(3, 1, InputStream::readAllBytes));
        assertArrayEquals(data, reboot.read(3, 2, InputStream::readAllBytes));
        assertThrows(IllegalArgumentException.class, () -> reboot.write(0, 1, out -> out.write(data)));
    }

    @Test
    void anInterruptedWriterCannotPublishAnEmptyOrPartialHull() throws IOException {
        var store = FileContactGeometry.open(directory);
        assertThrows(IOException.class, () -> store.write(1, 4, out -> {
            out.write(2);
            throw new IOException("disconnect");
        }));
        assertThrows(IOException.class, () -> store.write(1, 4, out -> {}));
        assertThrows(IOException.class, () -> store.read(1, 4, InputStream::readAllBytes));
        try (var files = Files.list(directory)) {
            org.junit.jupiter.api.Assertions.assertEquals(0, files.count());
        }
        store.write(1, 4, out -> out.write(7));
        assertArrayEquals(new byte[]{7}, store.read(1, 4, InputStream::readAllBytes));
    }
}
