package dev.voidcraft.persistence.economy;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.economy.EconomyRecord;
import dev.voidcraft.domain.economy.EconomyRecord.Begin;
import dev.voidcraft.domain.economy.EconomyRecord.SaleLine;
import dev.voidcraft.model.economy.ItemBlob;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The economy journal: append-only, checksummed lines, a torn last line dropped, anything else refused. */
class FileEconomyJournalTest {

    @TempDir
    Path directory;

    private static final UUID A = new UUID(1, 1);
    private static final UUID B = new UUID(1, 2);

    private static List<EconomyRecord> everyKind() {
        UUID tx = new UUID(7, 7);
        return List.of(
                new Begin(tx, "token|with\ttabs\nand lines", A, 1,
                        new EconomyRecord.Sell(List.of(new SaleLine("minecraft:diamond", 3, 300, 250))), 11),
                new EconomyRecord.Commit(tx, 12),
                new Begin(new UUID(7, 8), "l", A, 2, new EconomyRecord.ListItem(4,
                        new ItemBlob("minecraft:diamond_sword", 1, "{Damage:3,display:{Name:'{\"text\":\"Fang\"}'}}"),
                        99_00, 86_400_000L), 13),
                new EconomyRecord.Abort(new UUID(7, 8), "not saved", 14),
                new Begin(new UUID(7, 9), "b", B, 1, new EconomyRecord.Buy(4, A, 99_00), 15),
                new Begin(new UUID(7, 10), "r", A, 3, new EconomyRecord.Reclaim(4), 16),
                new EconomyRecord.Expire(4, 17),
                new EconomyRecord.Adjust(new UUID(7, 11), "op-1", B, -5, "console", "a fix", 18));
    }

    @Test
    @DisplayName("every kind of record survives a restart exactly")
    void roundTrip() throws IOException {
        Path file = directory.resolve("economy").resolve("journal.log");
        try (FileEconomyJournal journal = FileEconomyJournal.open(file)) {
            assertTrue(journal.load().isEmpty());
            for (EconomyRecord record : everyKind()) {
                journal.append(record);
            }
        }
        try (FileEconomyJournal journal = FileEconomyJournal.open(file)) {
            assertEquals(everyKind(), journal.load());
        }
    }

    @Test
    @DisplayName("a line torn by a crash mid-write is dropped, and the next append still works")
    void tornTail() throws IOException {
        Path file = directory.resolve("journal.log");
        try (FileEconomyJournal journal = FileEconomyJournal.open(file)) {
            journal.load();
            journal.append(everyKind().get(0));
        }
        Files.write(file, "3f2a\tB\tpartial".getBytes(StandardCharsets.UTF_8), StandardOpenOption.APPEND);
        try (FileEconomyJournal journal = FileEconomyJournal.open(file)) {
            assertEquals(List.of(everyKind().get(0)), journal.load());
            journal.append(everyKind().get(1));
        }
        try (FileEconomyJournal journal = FileEconomyJournal.open(file)) {
            assertEquals(everyKind().subList(0, 2), journal.load());
        }
    }

    @Test
    @DisplayName("a damaged line before the end is refused, and the file is left exactly as found")
    void corruptMiddle() throws IOException {
        Path file = directory.resolve("journal.log");
        try (FileEconomyJournal journal = FileEconomyJournal.open(file)) {
            journal.load();
            journal.append(everyKind().get(0));
            journal.append(everyKind().get(1));
        }
        List<String> lines = new java.util.ArrayList<>(Files.readAllLines(file));
        String second = lines.get(1);
        lines.set(1, second.substring(0, second.length() - 1) + (second.endsWith("1") ? "2" : "1"));
        Files.write(file, lines);
        byte[] before = Files.readAllBytes(file);
        try (FileEconomyJournal journal = FileEconomyJournal.open(file)) {
            IOException refused = assertThrows(IOException.class, journal::load);
            assertTrue(refused.getMessage().contains("line"), refused.getMessage());
            assertThrows(IOException.class, () -> journal.append(everyKind().get(2)));
        }
        assertArrayEquals(before, Files.readAllBytes(file));
    }

    @Test
    @DisplayName("a journal from a newer version is refused, untouched")
    void newerVersion() throws IOException {
        Path file = directory.resolve("journal.log");
        Files.writeString(file, "voidcraft-economy 9\n");
        try (FileEconomyJournal journal = FileEconomyJournal.open(file)) {
            assertThrows(IOException.class, journal::load);
        }
        assertEquals("voidcraft-economy 9\n", Files.readString(file));
    }

    @Test
    @DisplayName("on Windows a directory cannot be opened to force it; the new journal is still created")
    void windowsDirectoryForce() throws IOException {
        Path file = directory.resolve("win").resolve("journal.log");
        FileEconomyJournal.Directories windows = new FileEconomyJournal.Directories(false) {
            @Override
            FileChannel open(Path folder) throws IOException {
                throw new AccessDeniedException(folder.toString());
            }
        };
        try (FileEconomyJournal journal = FileEconomyJournal.open(file, windows)) {
            assertTrue(journal.load().isEmpty());
            journal.append(everyKind().get(0));
        }
        FileEconomyJournal.Directories linux = new FileEconomyJournal.Directories(true) {
            @Override
            FileChannel open(Path folder) throws IOException {
                throw new AccessDeniedException(folder.toString());
            }
        };
        try (FileEconomyJournal journal = FileEconomyJournal.open(directory.resolve("lin").resolve("j.log"), linux)) {
            assertThrows(AccessDeniedException.class, journal::load,
                    "where a directory can be forced, failing to force it is a failure");
        }
        assertTrue(FileEconomyJournal.Directories.forceable("Linux"));
        assertTrue(!FileEconomyJournal.Directories.forceable("Windows 11"));
    }
}
