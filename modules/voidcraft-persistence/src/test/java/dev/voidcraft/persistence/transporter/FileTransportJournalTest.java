package dev.voidcraft.persistence.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.transporter.TransportAnchor;
import dev.voidcraft.model.transporter.TransportJournalCodec;
import dev.voidcraft.model.transporter.TransportJournalEntry;
import dev.voidcraft.model.transporter.TransportOperationId;
import dev.voidcraft.model.transporter.TransportOperationKind;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The transport journal on disk (ADR-0153): durability, recovery on open, epochs and unreadable segments. */
class FileTransportJournalTest {

    @TempDir
    Path directory;

    private static TransportJournalEntry.Intent intent(TransportOperationId operation) {
        ShipKey ship = new ShipKey(4);
        return new TransportJournalEntry.Intent(operation, TransportOperationKind.VOLUNTARY, new ComponentKey(9),
                List.of(new TransportJournalEntry.PlannedMove(UUID.randomUUID(),
                        new TransportAnchor.Ship(ship, new ModelPoint(1.5, 10, 2.5)),
                        new TransportAnchor.Ship(ship, new ModelPoint(1.5, 10, 5.5)))), 7);
    }

    private static void awaitDurable(FileTransportJournal journal, TransportOperationId operation)
            throws InterruptedException {
        for (int waited = 0; waited < 500 && !journal.durable(operation); waited++) {
            Thread.sleep(10);
        }
    }

    @Test
    @DisplayName("an intent becomes durable off the caller's thread; each open takes the next epoch")
    void durableAndEpochs() throws Exception {
        long first;
        try (FileTransportJournal journal = FileTransportJournal.open(directory, 0)) {
            first = journal.serverEpoch();
            TransportOperationId operation = new TransportOperationId(UUID.randomUUID(), first);
            assertFalse(journal.durable(operation));
            journal.append(intent(operation));
            awaitDurable(journal, operation);
            assertTrue(journal.durable(operation));
            journal.append(new TransportJournalEntry.Settled(operation, TransportJournalEntry.Outcome.COMPLETED, 9));
        }
        try (FileTransportJournal journal = FileTransportJournal.open(directory, 0)) {
            assertEquals(first + 1, journal.serverEpoch());
            assertTrue(journal.recoveryLines().isEmpty(),
                    "a settled journal needs nothing: " + journal.recoveryLines());
        }
    }

    @Test
    @DisplayName("an unsettled intent is settled on open as UNCERTAIN, or COMMITTED after a commit record; once only")
    void recovery() throws Exception {
        TransportOperationId lone;
        TransportOperationId moved;
        try (FileTransportJournal journal = FileTransportJournal.open(directory, 0)) {
            lone = new TransportOperationId(UUID.randomUUID(), journal.serverEpoch());
            moved = new TransportOperationId(UUID.randomUUID(), journal.serverEpoch());
            TransportJournalEntry.Intent second = intent(moved);
            journal.append(intent(lone));
            journal.append(second);
            journal.append(new TransportJournalEntry.Committed(moved, second.moves().get(0).actor(), 32));
            awaitDurable(journal, moved);
        }
        try (FileTransportJournal journal = FileTransportJournal.open(directory, 100)) {
            assertEquals(2, journal.recoveryLines().size(), String.join("\n", journal.recoveryLines()));
            assertTrue(journal.recoveryLines().get(0).contains("RECOVERED_UNCERTAIN"));
            assertTrue(journal.recoveryLines().get(1).contains("RECOVERED_COMMITTED"));
        }
        List<TransportJournalEntry> all = new ArrayList<>();
        for (Path segment : segments()) {
            all.addAll(TransportJournalCodec.decode(Files.readAllBytes(segment)));
        }
        assertEquals(2, all.size(), "only the settlements remain; the settled segments were deleted");
        try (FileTransportJournal journal = FileTransportJournal.open(directory, 200)) {
            assertTrue(journal.recoveryLines().isEmpty(), "settled once, never again");
        }
    }

    @Test
    @DisplayName("an unreadable segment is set aside as .unreadable and left alone")
    void unreadable() throws Exception {
        Files.write(directory.resolve("1-0.log"), new byte[] {9, 9, 9, 9, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12});
        try (FileTransportJournal journal = FileTransportJournal.open(directory, 0)) {
            assertEquals(1, journal.recoveryLines().size());
        }
        assertTrue(Files.exists(directory.resolve("1-0.log.unreadable")));
    }

    private List<Path> segments() throws IOException {
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(path -> path.getFileName().toString().endsWith(".log")).sorted().toList();
        }
    }
}
