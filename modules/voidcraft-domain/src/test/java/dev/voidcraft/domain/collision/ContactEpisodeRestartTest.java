package dev.voidcraft.domain.collision;

import static dev.voidcraft.domain.collision.EpisodeFixtures.OPEN;
import static dev.voidcraft.domain.collision.EpisodeFixtures.impact;
import static dev.voidcraft.domain.collision.EpisodeFixtures.lifted;
import static dev.voidcraft.domain.collision.EpisodeFixtures.ontoGround;
import static dev.voidcraft.domain.collision.EpisodeFixtures.report;
import static dev.voidcraft.domain.collision.EpisodeFixtures.resting;
import static dev.voidcraft.domain.collision.EpisodeFixtures.ship;
import static dev.voidcraft.domain.collision.EpisodeFixtures.shipOnShip;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.collision.ContactEpisodeBook.Ack;
import dev.voidcraft.domain.collision.ContactEpisodeBook.CommitProbe;
import dev.voidcraft.domain.collision.ContactEpisodeBook.Receipt;
import dev.voidcraft.domain.collision.ContactEpisodeBook.Reserved;
import dev.voidcraft.domain.collision.ContactEpisodeBook.ShardWrite;
import dev.voidcraft.model.collision.ContactEpisodeCodec;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.collision.EpisodeState;
import dev.voidcraft.model.collision.WorkLedger.ReleaseReason;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Issue #647, A4: save and restart at every point of an episode's life. "Disk" is the codec's bytes; a restart is a new
 * book with the next generation reading them back through a {@link CommitProbe}, which stands for what the damage side
 * durably recorded.
 */
class ContactEpisodeRestartTest {

    private static final ShipHandle A = ship(7);
    private static final ShipHandle B = ship(9);
    private static final dev.voidcraft.model.collision.CollisionConfig GATED =
            dev.voidcraft.model.collision.CollisionConfig.GATES_OFF;

    /** What a store would hold: each shard's bytes, written and deleted as the book says. */
    private static final class Disk {
        final Map<ShipKey, byte[]> shards = new HashMap<>();

        void flush(ContactEpisodeBook book) {
            for (ShardWrite write : book.drainDirty()) {
                if (write.episodes().isEmpty()) {
                    shards.remove(write.ship());
                } else {
                    shards.put(write.ship(), ContactEpisodeCodec.encode(write.ship(), write.episodes()));
                }
                book.written(write);
            }
        }

        List<EpisodeRecord> read() throws Exception {
            List<EpisodeRecord> all = new ArrayList<>();
            for (Map.Entry<ShipKey, byte[]> shard : shards.entrySet()) {
                all.addAll(ContactEpisodeCodec.decode(shard.getKey(), shard.getValue()));
            }
            all.sort((x, y) -> Long.compare(x.id().ordinal(), y.id().ordinal()));
            return all;
        }

        ContactEpisodeBook restart(long generation, CommitProbe probe, long tick) throws Exception {
            ContactEpisodeBook book = new ContactEpisodeBook(generation, Set.of());
            book.rehydrate(read(), probe, tick);
            return book;
        }
    }

    private static ContactEpisodeBook landed(Disk disk) {
        ContactEpisodeBook book = new ContactEpisodeBook(1, Set.of());
        book.observe(report(impact(ontoGround(A, 1, 2.0))), 100, OPEN, ship -> true);
        return book;
    }

    @Test
    void savedBeforeP8TheReservationReturnsToPendingAndNothingIsMinted() throws Exception {
        Disk disk = new Disk();
        ContactEpisodeBook book = landed(disk);
        EpisodeRecord episode = book.snapshot().open().get(0);
        assertInstanceOf(Reserved.class, book.reserve(episode.id(), 1_500, 0, 101));
        disk.flush(book);
        // Power lost before P8 ran: the damage side recorded nothing.
        ContactEpisodeBook after = disk.restart(2, CommitProbe.NOTHING_COMMITS, 5);
        EpisodeRecord back = after.snapshot().open().get(0);
        assertEquals(episode.id(), back.id());
        assertEquals(2_000, back.ledger().generated());
        assertEquals(2_000, back.ledger().pending());
        assertEquals(0, back.ledger().consumed());
        assertEquals(EpisodeRecord.SliceState.ROLLED_BACK, back.slices().get(0).state());
        // Physics callbacks restart at a new boot; the same pair still resting is the same episode, and its new
        // "impact" at callback 1 of generation 2 mints nothing.
        after.observe(report(impact(ontoGround(A, 1, 2.0))), 6, OPEN, ship -> true);
        assertEquals(1, after.snapshot().open().size());
        assertEquals(2_000, after.snapshot().open().get(0).ledger().generated());
        assertEquals(1, after.snapshot().open().get(0).pulses());
    }

    @Test
    void powerLostAroundACommitCreditsItExactlyOnce() throws Exception {
        for (boolean ledgerSavedAfterAck : new boolean[] {false, true}) {
            Disk disk = new Disk();
            ContactEpisodeBook book = landed(disk);
            EpisodeRecord episode = book.snapshot().open().get(0);
            Reserved slice = assertInstanceOf(Reserved.class, book.reserve(episode.id(), 1_200, 0, 101));
            Receipt receipt = new Receipt(slice.slice(), Receipt.Outcome.COMMITTED, 1_000, 0, 0, 10, 0, 1);
            if (!ledgerSavedAfterAck) {
                disk.flush(book);
            }
            // P8 committed the damage durably and the ledger acknowledged it ...
            assertEquals(Ack.Outcome.APPLIED, book.acknowledge(receipt, 102).outcome());
            if (ledgerSavedAfterAck) {
                disk.flush(book);
            }
            // ... then the power went. The damage side's cause log knows the slice committed.
            CommitProbe probe = ref -> ref.equals(slice.slice()) ? Optional.of(receipt) : Optional.empty();
            ContactEpisodeBook after = disk.restart(2, probe, 3);
            EpisodeRecord back = after.snapshot().open().get(0);
            assertEquals(1_000, back.ledger().consumed(), "saved after ack " + ledgerSavedAfterAck);
            assertEquals(1_000, back.ledger().pending());
            assertEquals(200 + 800, back.ledger().pending() + back.ledger().reserved());
            // The same receipt delivered again after the restart changes nothing.
            assertEquals(Ack.Outcome.DUPLICATE, after.acknowledge(receipt, 4).outcome());
            assertEquals(1_000, after.snapshot().open().get(0).ledger().consumed());
        }
    }

    @Test
    void savedAfterAPartialCommitResumesWithTheRemainder() throws Exception {
        Disk disk = new Disk();
        ContactEpisodeBook book = landed(disk);
        EpisodeRecord episode = book.snapshot().open().get(0);
        Reserved first = assertInstanceOf(Reserved.class, book.reserve(episode.id(), 500, 0, 101));
        book.acknowledge(new Receipt(first.slice(), Receipt.Outcome.COMMITTED, 500, 0, 0, 5, 0, 1), 101);
        disk.flush(book);
        ContactEpisodeBook after = disk.restart(2, CommitProbe.NOTHING_COMMITS, 1);
        EpisodeRecord back = after.snapshot().open().get(0);
        assertEquals(EpisodeState.PARTIALLY_PENDING, back.state());
        assertEquals(1_500, back.ledger().pending());
        assertEquals(500, back.ledger().consumed());
        Reserved next = assertInstanceOf(Reserved.class, after.reserve(back.id(), 1_500, 0, 2));
        assertEquals(2, next.slice().slice(), "slice numbers continue; no earlier slice is reused");
        after.acknowledge(new Receipt(next.slice(), Receipt.Outcome.COMMITTED, 1_500, 0, 0, 15, 0, 1), 3);
        assertEquals(2_000, after.snapshot().open().get(0).ledger().consumed());
        assertEquals(EpisodeState.COMMITTED, after.snapshot().open().get(0).state());
    }

    @Test
    void savedWhileNonresidentKeepsItsWorkAndResumes() throws Exception {
        Disk disk = new Disk();
        ContactEpisodeBook book = landed(disk);
        book.observe(report(), 101, OPEN, ship -> false);
        disk.flush(book);
        ContactEpisodeBook after = disk.restart(2, CommitProbe.NOTHING_COMMITS, 1);
        EpisodeRecord back = after.snapshot().open().get(0);
        assertEquals(EpisodeState.DEFERRED, back.state());
        assertEquals(2_000, back.ledger().pending());
        after.observe(report(), 2, OPEN, ship -> true);
        assertEquals(EpisodeState.VALIDATED, after.snapshot().open().get(0).state());
        assertEquals(2_000, after.snapshot().open().get(0).ledger().pending());
    }

    @Test
    void afterCloseNothingIsLeftOnDisk() throws Exception {
        Disk disk = new Disk();
        ContactEpisodeBook book = landed(disk);
        disk.flush(book);
        assertEquals(1, disk.shards.size());
        EpisodeRecord episode = book.snapshot().open().get(0);
        Reserved slice = assertInstanceOf(Reserved.class, book.reserve(episode.id(), 2_000, 0, 101));
        book.acknowledge(new Receipt(slice.slice(), Receipt.Outcome.COMMITTED, 2_000, 0, 0, 20, 0, 1), 102);
        book.observe(lifted(A, 3, 5, 1.0), 103, OPEN, ship -> true);
        assertEquals(EpisodeState.CLOSED, book.snapshot().recent().get(0).state());
        disk.flush(book);
        assertTrue(disk.shards.isEmpty());
        assertEquals(0, disk.restart(2, CommitProbe.NOTHING_COMMITS, 1).snapshot().open().size());
    }

    @Test
    void cancelledWithAReservationOutstandingSettlesAtBoot() throws Exception {
        Disk disk = new Disk();
        ContactEpisodeBook book = new ContactEpisodeBook(1, Set.of());
        book.observe(report(impact(shipOnShip(A, B, 1, 2.0, 80, new BlockCell(0, 0, 0)))), 1, OPEN, ship -> true);
        EpisodeRecord episode = book.snapshot().open().get(0);
        assertInstanceOf(Reserved.class, book.reserve(episode.id(), 300, 300, 2));
        book.retire(B.ship(), 3);
        disk.flush(book);
        ContactEpisodeBook after = disk.restart(2, CommitProbe.NOTHING_COMMITS, 1);
        assertEquals(0, after.snapshot().open().size());
        EpisodeRecord ended = after.snapshot().recent().get(0);
        assertEquals(EpisodeState.CANCELLED, ended.state());
        assertEquals(ended.ledger().generated(), ended.ledger().released(ReleaseReason.CANCELLED));
        disk.flush(after);
        assertTrue(disk.shards.isEmpty(), "a match reset or despawn leaves no collision file");
    }

    @Test
    void theCodecRoundTripsEveryPhaseBitForBitAndRefusesDamage() throws Exception {
        ContactEpisodeBook book = new ContactEpisodeBook(4, Set.of());
        book.observe(report(impact(ontoGround(A, 1, 2.0)), impact(shipOnShip(A, B, 1, 2.0, 80,
                new BlockCell(0, 0, 0)))), 1, OPEN, ship -> true);
        EpisodeRecord terrain = book.snapshot().open().get(0);
        Reserved slice = assertInstanceOf(Reserved.class, book.reserve(terrain.id(), 700, 0, 2));
        book.acknowledge(new Receipt(slice.slice(), Receipt.Outcome.COMMITTED, 600, 0, 0, 6, 0, 3), 3);
        book.observe(resting(A, 3, 40), 4, OPEN, ship -> true);
        List<EpisodeRecord> records = book.snapshot().open();
        byte[] bytes = ContactEpisodeCodec.encode(A.ship(), records);
        assertEquals(records, ContactEpisodeCodec.decode(A.ship(), bytes));
        assertArrayEquals(bytes, ContactEpisodeCodec.encode(A.ship(),
                ContactEpisodeCodec.decode(A.ship(), bytes)));
        // Every single-bit flip and every truncation is refused, never believed.
        for (int i = 0; i < bytes.length; i++) {
            for (int bit = 0; bit < 8; bit++) {
                byte[] flipped = bytes.clone();
                flipped[i] ^= (byte) (1 << bit);
                int index = i;
                Exception refused = assertThrows(Exception.class,
                        () -> ContactEpisodeCodec.decode(A.ship(), flipped), "byte " + index);
                assertTrue(refused instanceof ContactEpisodeCodec.CorruptEpisodeFileException
                        || refused instanceof ContactEpisodeCodec.NewerEpisodeSchemaException);
            }
        }
        for (int length = 0; length < bytes.length; length++) {
            byte[] truncated = java.util.Arrays.copyOf(bytes, length);
            assertThrows(ContactEpisodeCodec.CorruptEpisodeFileException.class,
                    () -> ContactEpisodeCodec.decode(A.ship(), truncated));
        }
        assertThrows(ContactEpisodeCodec.CorruptEpisodeFileException.class,
                () -> ContactEpisodeCodec.decode(B.ship(), bytes), "a shard named for another ship");
        byte[] newer = bytes.clone();
        newer[5] = (byte) (ContactEpisodeCodec.VERSION + 1);
        assertThrows(ContactEpisodeCodec.NewerEpisodeSchemaException.class,
                () -> ContactEpisodeCodec.decode(A.ship(), newer));
        assertThrows(ContactEpisodeCodec.CorruptEpisodeFileException.class,
                () -> ContactEpisodeCodec.decode(A.ship(), new byte[ContactEpisodeCodec.MAX_BYTES + 1]));
        // What one shard costs: the bound the persistence caps are written against.
        assertTrue(bytes.length < 4_096, "two episodes took " + bytes.length + " bytes");
    }

    @Test
    void shipEpochsRestartAtEveryBootAndTheRehydratedEpisodeStillSeparates() throws Exception {
        // Review finding B1: an epoch reached in one boot (5) is above what the next boot reaches (1).
        Disk disk = new Disk();
        ContactEpisodeBook book = new ContactEpisodeBook(1, Set.of());
        book.observe(report(impact(ontoGround(ship(7, 5), 1, 2.0))), 100, GATED, ship -> true);
        disk.flush(book);
        ContactEpisodeBook after = disk.restart(2, CommitProbe.NOTHING_COMMITS, 1);
        after.observe(resting(ship(7, 1), 1, 5), 2, GATED, ship -> true);
        assertEquals(0, after.snapshot().counts().getOrDefault(ContactEpisodeBook.EventKind.STALE_EPOCH, 0L));
        assertEquals(1, after.snapshot().open().get(0).a().epoch().value(), "this boot's epoch is bound");
        after.observe(lifted(ship(7, 1), 6, 8, 1.0), 3, GATED, ship -> true);
        assertEquals(EpisodeState.CLOSED, after.snapshot().recent().get(0).state(), "it separates");
        after.observe(report(impact(ontoGround(ship(7, 1), 9, 3.0))), 4, GATED, ship -> true);
        assertEquals(4_500, after.snapshot().open().get(0).ledger().generated(), "and a new crash is a new episode");
        // Within one boot an older epoch is still stale.
        after.observe(report(EpisodeFixtures.touching(ship(7, 0 + 1), Optional.empty(), 11)), 5, GATED, s -> true);
        after.observe(report(EpisodeFixtures.touching(ship(7, 3), Optional.empty(), 12)), 6, GATED, s -> true);
        after.observe(report(EpisodeFixtures.touching(ship(7, 2), Optional.empty(), 13)), 7, GATED, s -> true);
        assertEquals(1, after.snapshot().counts().get(ContactEpisodeBook.EventKind.STALE_EPOCH));
    }

    @Test
    void everyDurableChangeReachesTheShard() throws Exception {
        // Review finding S1: a change that moves no state must still be written.
        Disk disk = new Disk();
        ContactEpisodeBook book = landed(disk);
        EpisodeRecord episode = book.snapshot().open().get(0);
        Reserved first = assertInstanceOf(Reserved.class, book.reserve(episode.id(), 100, 0, 101));
        disk.flush(book);
        // A second slice while PLANNED, settled while the first is still outstanding: no state changes.
        Reserved second = assertInstanceOf(Reserved.class, book.reserve(episode.id(), 200, 0, 102));
        book.acknowledge(new Receipt(second.slice(), Receipt.Outcome.COMMITTED, 200, 0, 0, 2, 0, 1), 102);
        assertEquals(EpisodeState.PLANNED, book.snapshot().open().get(0).state());
        disk.flush(book);
        EpisodeRecord saved = disk.read().get(0);
        assertEquals(3, saved.nextSlice(), "slice 2 reached the disk, so its cause is never reused");
        assertEquals(200, saved.ledger().consumed());
        book.acknowledge(new Receipt(first.slice(), Receipt.Outcome.ROLLED_BACK, 0, 0, 0, 0, 0, 0), 103);
        disk.flush(book);
        // An expiry moves no state either.
        book.observe(report(), 104 + ContactEpisodeBook.PENDING_HORIZON_TICKS, OPEN, ship -> true);
        disk.flush(book);
        assertEquals(1_800, disk.read().get(0).ledger().released(ReleaseReason.EXPIRED));
        ContactEpisodeBook after = disk.restart(2, CommitProbe.NOTHING_COMMITS, 1);
        assertEquals(0, after.snapshot().open().get(0).ledger().pending(), "released work stays released");
    }

    @Test
    void separationWithWorkOutstandingIsSaved() throws Exception {
        Disk disk = new Disk();
        ContactEpisodeBook book = landed(disk);
        disk.flush(book);
        book.observe(lifted(A, 3, 5, 1.0), 101, OPEN, ship -> true);
        disk.flush(book);
        assertTrue(disk.read().get(0).separated());
    }

    @Test
    void aSliceTheLedgerNeverSavedIsCreditedOnceFromTheDamageSide() throws Exception {
        // Review finding S2: reserved and committed between two shard writes.
        Disk disk = new Disk();
        ContactEpisodeBook book = landed(disk);
        disk.flush(book);
        EpisodeRecord episode = book.snapshot().open().get(0);
        Reserved slice = assertInstanceOf(Reserved.class, book.reserve(episode.id(), 900, 0, 101));
        Receipt receipt = new Receipt(slice.slice(), Receipt.Outcome.COMMITTED, 900, 0, 0, 9, 0, 1);
        book.acknowledge(receipt, 101);
        // Crash before the next write; the damage side's cause log has the commit.
        CommitProbe probe = new CommitProbe() {
            @Override
            public Optional<Receipt> settled(ContactEpisodeBook.SliceRef ref) {
                return Optional.empty();
            }

            @Override
            public List<Receipt> unseen(dev.voidcraft.model.collision.EpisodeId id, long fromSlice) {
                return fromSlice <= 1 ? List.of(receipt, receipt) : List.of();
            }
        };
        ContactEpisodeBook after = disk.restart(2, probe, 1);
        EpisodeRecord back = after.snapshot().open().get(0);
        assertEquals(900, back.ledger().consumed(), "credited exactly once");
        assertEquals(1_100, back.ledger().pending());
        assertEquals(EpisodeState.PARTIALLY_PENDING, back.state());
        Reserved next = assertInstanceOf(Reserved.class, after.reserve(back.id(), 100, 0, 2));
        assertEquals(2, next.slice().slice(), "the damage side's sequence is never reused");
    }

    @Test
    void aReceiptThatDoesNotFitIsRolledBackByName() throws Exception {
        // Review finding S6.
        Disk disk = new Disk();
        ContactEpisodeBook book = landed(disk);
        EpisodeRecord episode = book.snapshot().open().get(0);
        Reserved slice = assertInstanceOf(Reserved.class, book.reserve(episode.id(), 100, 0, 101));
        disk.flush(book);
        Receipt oversized = new Receipt(slice.slice(), Receipt.Outcome.COMMITTED, 500, 0, 0, 0, 0, 0);
        ContactEpisodeBook after = disk.restart(2, ref -> Optional.of(oversized), 1);
        EpisodeRecord back = after.snapshot().open().get(0);
        assertEquals(0, back.ledger().reserved());
        assertEquals(2_000, back.ledger().pending());
        assertEquals(1, after.snapshot().counts().get(ContactEpisodeBook.EventKind.RECONCILE_REJECTED));
    }

    @Test
    void anEpisodeOfAFencedShipIsKeptInItsShard() throws Exception {
        // Review finding S3: A's shard holds an episode with a fenced B; it must be written back, not dropped.
        Disk disk = new Disk();
        ContactEpisodeBook book = new ContactEpisodeBook(1, Set.of());
        book.observe(report(impact(shipOnShip(A, B, 1, 2.0, 80, new BlockCell(0, 0, 0))),
                impact(ontoGround(A, 1, 2.0))), 1, OPEN, ship -> true);
        disk.flush(book);
        List<EpisodeRecord> before = disk.read();
        ContactEpisodeBook after = new ContactEpisodeBook(2, Set.of(B.ship()));
        after.rehydrate(disk.read(), CommitProbe.NOTHING_COMMITS, 1);
        assertEquals(1, after.snapshot().open().size());
        after.retire(A.ship(), 2);
        disk.flush(after);
        List<EpisodeRecord> kept = disk.read();
        assertEquals(1, kept.size());
        assertEquals(before.stream().filter(e -> !e.id().terrain()).findFirst().orElseThrow(), kept.get(0));
    }

    @Test
    void anAcknowledgmentForAnEndedEpisodesUnknownSliceIsRejected() throws Exception {
        ContactEpisodeBook book = landed(new Disk());
        EpisodeRecord episode = book.snapshot().open().get(0);
        book.retire(A.ship(), 101);
        assertEquals(Ack.Outcome.REJECTED, book.acknowledge(new Receipt(new ContactEpisodeBook.SliceRef(
                episode.id(), 1), Receipt.Outcome.ROLLED_BACK, 0, 0, 0, 0, 0, 0), 102).outcome());
    }
}
