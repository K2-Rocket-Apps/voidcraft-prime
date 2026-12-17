package dev.voidcraft.persistence.collision;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.collision.ContactSliceJournal.Entry;
import dev.voidcraft.domain.collision.ContactSliceJournal.Key;
import dev.voidcraft.domain.collision.ContactSliceJournal.Share;
import dev.voidcraft.domain.collision.ContactSliceJournal.Stage;
import dev.voidcraft.model.ship.ShipKey;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Issue #668 (C1): the slice journal's files, read back exactly; damage never repaired, Windows tolerated. */
class FileContactSliceJournalTest {

    @TempDir
    Path directory;

    private static Entry twoShip() {
        return new Entry(new Key(3, 17, 4), new Share(new ShipKey(7), 70, Stage.COMMITTED, 64, 6, 1),
                Optional.of(new Share(new ShipKey(9), 30, Stage.COMMITTING, 0, 0, 0)), 0, -1, -1);
    }

    private static Entry terrain() {
        return new Entry(new Key(3, 18, 0), Share.reserved(new ShipKey(7), 500), Optional.empty(), 0, 12, 900);
    }

    @Test
    void aTerrainCommitAndAnInterruptedWriteBothPreventReplay() throws Exception {
        var id = new dev.voidcraft.model.collision.EpisodeId(
                new dev.voidcraft.model.space.DimensionKey("minecraft", "overworld"),
                new ShipKey(7), Optional.empty(), 3, 18, 12, new dev.voidcraft.model.space.BlockCell(0, 0, 0));
        var ref = new dev.voidcraft.domain.collision.ContactEpisodeBook.SliceRef(id, 1);
        String input = "voidcraft-collision-slice 3\nslice 3 18 1\nworld 100 COMMITTED 60\n"
                + "settled -1 -1\na 7 500 COMMITTED 500 2 1\nend\n";
        var entry = FileContactSliceJournal.decode(input);
        var journal = FileContactSliceJournal.open(directory);
        journal.write(entry);
        var receipt = journal.load().entries().get(0).receipt(ref);
        assertEquals(500, receipt.consumedA());
        assertEquals(60, receipt.consumedB());
        assertEquals(40, receipt.refused());
        var uncertain = FileContactSliceJournal.decode(input.replace("COMMITTED 60", "COMMITTING 0"));
        assertEquals(100, uncertain.receipt(ref).refused());
        assertEquals(0, uncertain.receipt(ref).consumedB());
        var legacy = input.replace("slice 3\n", "slice 2\n").replace("100 COMMITTED 60", "0");
        assertEquals(500, FileContactSliceJournal.decode(legacy).receipt(ref).consumedA());
        assertThrows(IOException.class, () -> FileContactSliceJournal.decode(input.replace("60", "101")));
    }

    @Test
    void entriesRoundTripByteForByte() throws Exception {
        FileContactSliceJournal journal = FileContactSliceJournal.open(directory);
        journal.write(twoShip());
        journal.write(terrain());
        var loaded = FileContactSliceJournal.open(directory).load();
        assertEquals(2, loaded.entries().size());
        assertTrue(loaded.entries().contains(twoShip()));
        assertTrue(loaded.entries().contains(terrain()));
        assertTrue(loaded.unreadableEpisodes().isEmpty());
        assertEquals(FileContactSliceJournal.encode(twoShip()),
                FileContactSliceJournal.encode(FileContactSliceJournal.decode(FileContactSliceJournal.encode(
                        twoShip()))));
        assertTrue(journal.bytesWritten() > 0 && journal.bytesWritten() < 2 * FileContactSliceJournal.MAX_BYTES);
    }

    @Test
    void removeDeletesTheFileAndLeavesNoTemporary() throws Exception {
        FileContactSliceJournal journal = FileContactSliceJournal.open(directory);
        journal.write(twoShip());
        journal.remove(twoShip().key());
        try (var files = Files.list(directory)) {
            assertEquals(0, files.count());
        }
    }

    @Test
    void aCorruptFileIsSetAsideAndItsEpisodeReportedWithoutBlockingTheOthers() throws Exception {
        FileContactSliceJournal journal = FileContactSliceJournal.open(directory);
        journal.write(terrain());
        Path corrupt = directory.resolve("slice-3-17-4.journal");
        Files.writeString(corrupt, "voidcraft-collision-slice 1\nslice 3 17\n", StandardCharsets.UTF_8);
        Path newer = directory.resolve("slice-3-19-0.journal");
        Files.writeString(newer, FileContactSliceJournal.encode(terrain()).replace("slice 1\n", "slice 2\n"),
                StandardCharsets.UTF_8);
        var loaded = journal.load();
        assertEquals(1, loaded.entries().size());
        assertEquals(2, loaded.unreadableEpisodes().size());
        assertArrayEquals(new long[] {3, 17}, loaded.unreadableEpisodes().get(0));
        assertFalse(Files.exists(corrupt));
        assertTrue(Files.exists(directory.resolve("slice-3-17-4.journal.unreadable")));
        assertTrue(Files.exists(directory.resolve("slice-3-19-0.journal.unreadable")));
    }

    @Test
    void aFileHoldingAnotherSliceThanItsNameIsNotBelieved() throws Exception {
        FileContactSliceJournal journal = FileContactSliceJournal.open(directory);
        Files.writeString(directory.resolve("slice-3-99-1.journal"), FileContactSliceJournal.encode(terrain()),
                StandardCharsets.UTF_8);
        var loaded = journal.load();
        assertTrue(loaded.entries().isEmpty());
        assertEquals(1, loaded.unreadableEpisodes().size());
    }

    @Test
    void trailingOrTruncatedTextIsRefused() {
        String text = FileContactSliceJournal.encode(twoShip());
        assertThrows(IOException.class, () -> FileContactSliceJournal.decode(text + "extra\n"));
        assertThrows(IOException.class, () -> FileContactSliceJournal.decode(text.substring(0, text.length() / 2)));
        assertThrows(IOException.class, () -> FileContactSliceJournal.decode(text.replace("COMMITTING", "MAYBE")));
    }

    @Test
    void windowsRefusingToOpenTheDirectoryStillWritesDurably() throws Exception {
        // Windows: FileChannel.open(directory, READ) throws AccessDeniedException; NTFS renames are already durable.
        FileContactSliceJournal journal = FileContactSliceJournal.open(directory, dir -> {
            throw new AccessDeniedException(dir.toString());
        });
        journal.write(twoShip());
        assertEquals(1, journal.load().entries().size());
    }

    @Test
    void linuxForcesTheDirectoryAfterEveryRename() throws Exception {
        int[] forced = {0};
        FileContactSliceJournal journal = FileContactSliceJournal.open(directory, dir -> {
            assertEquals(directory, dir);
            forced[0]++;
        });
        journal.write(twoShip());
        journal.write(terrain());
        assertEquals(2, forced[0]);
        FileContactSliceJournal.open(directory).write(twoShip());
    }
}
