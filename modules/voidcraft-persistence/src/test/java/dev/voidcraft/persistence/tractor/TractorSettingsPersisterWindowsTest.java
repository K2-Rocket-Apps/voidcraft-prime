package dev.voidcraft.persistence.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The owner's OS rule: a save stages, forces, moves, then forces the directory where the platform allows it. Linux
 * forces it; Windows refuses to open a directory as a channel ({@link AccessDeniedException}) and its rename is already
 * durable, so the save still lands. A refused replace keeps the ship dirty for the next save.
 */
class TractorSettingsPersisterWindowsTest {

    @Test
    void onLinuxTheDirectoryIsForcedAfterTheMove(@TempDir Path directory) {
        List<Path> forced = new ArrayList<>();
        TractorSettingsPersister persister = new TractorSettingsPersister(directory, new TractorSettingsFileCodec(),
                dir -> {
                    assertTrue(Files.exists(dir.resolve("ship-7.dat")), "forced after the move");
                    forced.add(dir);
                }, TractorSettingsPersister.PLATFORM_REPLACE);
        TractorSettingsPersisterTest.Book book = new TractorSettingsPersisterTest.Book();
        book.put(TractorSettingsPersisterTest.SHIP, TractorSettingsPersisterTest.sample());
        persister.saveDirty(book);
        assertEquals(List.of(directory.toAbsolutePath().normalize()), forced);
    }

    @Test
    void onWindowsARefusedDirectoryForceStillSaves(@TempDir Path directory) throws Exception {
        TractorSettingsPersister persister = new TractorSettingsPersister(directory, new TractorSettingsFileCodec(),
                dir -> {
                    throw new AccessDeniedException(dir.toString());
                }, TractorSettingsPersister.PLATFORM_REPLACE);
        TractorSettingsPersisterTest.Book book = new TractorSettingsPersisterTest.Book();
        book.put(TractorSettingsPersisterTest.SHIP, TractorSettingsPersisterTest.sample());
        persister.saveDirty(book);
        book.put(TractorSettingsPersisterTest.SHIP, TractorSettingsPersisterTest.sample());
        assertEquals(1, persister.saveDirty(book).written());
        try (Stream<Path> files = Files.list(directory)) {
            assertEquals(1, files.count(), "no staging file is left");
        }
        TractorSettingsPersisterTest.Book loaded = new TractorSettingsPersisterTest.Book();
        assertEquals(1, persister.loadAll(loaded, (name, why) -> { }));
    }

    @Test
    void onWindowsAReplaceRefusedWhileAReaderHoldsTheFileKeepsTheShipDirty(@TempDir Path directory) {
        boolean[] refuse = {true};
        TractorSettingsPersister persister = new TractorSettingsPersister(directory, new TractorSettingsFileCodec(),
                dir -> { }, (from, to) -> {
                    if (refuse[0]) {
                        throw new AccessDeniedException(to.toString());
                    }
                    TractorSettingsPersister.PLATFORM_REPLACE.replace(from, to);
                });
        TractorSettingsPersisterTest.Book book = new TractorSettingsPersisterTest.Book();
        book.put(TractorSettingsPersisterTest.SHIP, TractorSettingsPersisterTest.sample());
        TractorSettingsPersister.SaveResult refused = persister.saveDirty(book);
        assertEquals(0, refused.written());
        assertEquals(1, refused.failures().size());
        assertEquals(Set.of(TractorSettingsPersisterTest.SHIP), book.dirtySettings(), "tried again next save");
        refuse[0] = false;
        assertEquals(1, persister.saveDirty(book).written());
        assertTrue(book.dirtySettings().isEmpty());
        assertTrue(Files.exists(directory.resolve("ship-7.dat")));
    }
}
