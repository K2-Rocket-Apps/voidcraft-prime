package dev.voidcraft.domain.collision;

import static dev.voidcraft.domain.collision.EpisodeFixtures.OPEN;
import static dev.voidcraft.domain.collision.EpisodeFixtures.impact;
import static dev.voidcraft.domain.collision.EpisodeFixtures.report;
import static dev.voidcraft.domain.collision.EpisodeFixtures.ship;
import static dev.voidcraft.domain.collision.EpisodeFixtures.shipOnShip;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.collision.ContactEpisodeBook.Receipt;
import dev.voidcraft.domain.collision.ContactEpisodeBook.Reserved;
import dev.voidcraft.domain.collision.ContactEpisodeBook.ShardWrite;
import dev.voidcraft.domain.collision.ContactEpisodeBook.SliceRef;
import dev.voidcraft.domain.collision.ContactSliceCoordinator.FaultPoint;
import dev.voidcraft.domain.collision.ContactSliceCoordinator.Preflight;
import dev.voidcraft.domain.collision.ContactSliceCoordinator.Result;
import dev.voidcraft.domain.collision.ContactSliceCoordinator.Side;
import dev.voidcraft.domain.collision.ContactSliceJournal.Entry;
import dev.voidcraft.domain.collision.ContactSliceJournal.Key;
import dev.voidcraft.model.collision.ContactEpisodeCodec;
import dev.voidcraft.model.collision.EpisodeId;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.collision.WorkLedger;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * Issue #668 (C1): the two-ship slice coordinator. The guarantee tested here, quoted from ADR-0169 D9 and
 * {@link ContactSliceCoordinator#GUARANTEE}:
 *
 * <blockquote>Every side of a collision slice is debited at most once, by the side's own committed damage, and a
 * slice no side committed returns its whole share to the episode; whatever fails and whenever the server stops, a
 * restart settles each journalled slice from what committed and never commits it again.</blockquote>
 *
 * <p>A "world" here is the durable state a crash keeps: each ship's committed damage (worst case: a commit reaches the
 * chunks the moment it runs), the book's shards as last flushed, and the journal's files. A crash throws out of the
 * protocol at a {@link FaultPoint}; the restart is a new book of the next generation rehydrated from the shards with
 * the journal's probe, and a new coordinator over the same journal.
 */
class ContactSliceCoordinatorTest {

    private static final ShipHandle A = ship(7);
    private static final ShipHandle B = ship(9);
    private static final long SLICE = 100;

    /** Thrown at a fault point: the server stopped there. */
    private static final class Crash extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Crash(FaultPoint point) {
            super(point.name());
        }
    }

    /** What survives a crash. */
    private static final class World {
        final Map<ShipKey, Long> damage = new TreeMap<>((x, y) -> Long.compare(x.value(), y.value()));
        final Map<Key, Entry> journal = new TreeMap<>();
        final Map<ShipKey, byte[]> shards = new HashMap<>();
        final List<ShipKey> commitOrder = new ArrayList<>();
        int journalWrites;
        boolean failRemoval;

        ContactSliceJournal journal() {
            return new ContactSliceJournal() {
                @Override
                public void write(Entry entry) {
                    journal.put(entry.key(), entry);
                    journalWrites++;
                }

                @Override
                public void remove(Key key) {
                    if (failRemoval) { throw new IllegalStateException("read only"); }
                    journal.remove(key);
                }
            };
        }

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

        ContactEpisodeBook restart(long generation, long tick) throws Exception {
            List<EpisodeRecord> all = new ArrayList<>();
            for (Map.Entry<ShipKey, byte[]> shard : shards.entrySet()) {
                all.addAll(ContactEpisodeCodec.decode(shard.getKey(), shard.getValue()));
            }
            ContactEpisodeBook book = new ContactEpisodeBook(generation, Set.of());
            book.rehydrate(all, ContactSliceJournal.probe(journal.values(), List.of()), tick);
            return book;
        }

        long damage(ShipKey ship) {
            return this.damage.getOrDefault(ship, 0L);
        }
    }

    /** One ship's staged damage: commit adds its joules to the world's durable damage. */
    private static Side side(World world, ShipKey ship, long joules, Preflight preflight, boolean commitFails) {
        return new Side() {
            boolean done;

            @Override
            public ShipKey ship() {
                return ship;
            }

            @Override
            public long joules() {
                return joules;
            }

            @Override
            public long eu() {
                return joules / 10;
            }

            @Override
            public int calibration() {
                return 1;
            }

            @Override
            public Preflight preflight() {
                return preflight;
            }

            @Override
            public Optional<String> commit() {
                assertFalse(done, "a side is committed at most once");
                if (commitFails) {
                    return Optional.of("BUDGET_DEFERRED");
                }
                done = true;
                world.damage.merge(ship, joules, Long::sum);
                world.commitOrder.add(ship);
                return Optional.empty();
            }

            @Override
            public void abandon() { }
        };
    }

    @Test
    void excessiveCheckpointCannotPoisonFollowingReservations() {
        var book = rammed();
        var opening = episode(book);
        var excessive = new dev.voidcraft.model.collision.CrushProgress(opening.ledger().generated() + 1,
                Optional.empty(), Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> book.checkpoint(opening.id(), excessive));
        var coordinator = new ContactSliceCoordinator(book, new World().journal(), ContactSliceCoordinator.Faults.NONE);
        assertInstanceOf(Reserved.class, coordinator.reserve(opening.id(), 70, 30, 2));
    }

    @Test
    void aMissingTerrainSideNeverTransfersItsReservedShareToHullDamage() {
        World world = new World();
        ContactEpisodeBook book = new ContactEpisodeBook(1, Set.of());
        book.observe(report(impact(EpisodeFixtures.ontoGround(A, 1, 80))), 1, OPEN, ship -> true);
        var id = book.snapshot().open().get(0).id();
        var coordinator = new ContactSliceCoordinator(book, world.journal(), ContactSliceCoordinator.Faults.NONE);
        var reserved = assertInstanceOf(Reserved.class, coordinator.reserve(id, 200, 90, 1));
        var hull = side(world, A.ship(), 200, Preflight.PASS, false);
        Result receipt = coordinator.settle(reserved.slice(), List.of(hull), 1);
        assertEquals(200, receipt.consumedA());
        assertEquals(0, receipt.consumedB());
        assertEquals(90, receipt.refused());
        assertEquals(90, world.journal.values().iterator().next().receipt(reserved.slice()).refused());
    }

    private static ContactEpisodeBook rammed() {
        ContactEpisodeBook book = new ContactEpisodeBook(1, Set.of());
        book.observe(report(impact(shipOnShip(A, B, 1, 4.0, 80, new BlockCell(0, 0, 0)))), 1, OPEN, ship -> true);
        return book;
    }

    private static EpisodeRecord episode(ContactEpisodeBook book) {
        return book.snapshot().open().stream().filter(record -> record.id().b().isPresent()).findFirst()
                .orElseThrow();
    }

    private static Optional<EpisodeRecord> episode(ContactEpisodeBook book, EpisodeId id) {
        return book.snapshot().open().stream().filter(record -> record.id().equals(id)).findFirst()
                .or(() -> book.snapshot().recent().stream().filter(record -> record.id().equals(id)).findFirst());
    }

    /**
     * Drains one episode slice by slice, both sides sharing each slice evenly, until no work is pending; a crash at
     * {@code crashAt} on slice {@code crashSlice} restarts the server once.
     *
     * @return the world and the last ledger
     */
    private static Object[] drain(FaultPoint crashAt, int crashSlice, boolean bFirst) throws Exception {
        World world = new World();
        ContactEpisodeBook book = rammed();
        world.flush(book);
        EpisodeId id = episode(book).id();
        long tick = 2;
        long generation = 1;
        int slice = 0;
        boolean crashed = false;
        ContactSliceCoordinator coordinator = new ContactSliceCoordinator(book, world.journal(),
                ContactSliceCoordinator.Faults.NONE);
        while (true) {
            EpisodeRecord record = episode(book, id).orElseThrow();
            if (record.ledger().pending() <= 0 || record.state().terminal()) {
                break;
            }
            // Each ship is owed half the ram (A the odd joule); a slice plans what each is still owed.
            long pending = record.ledger().pending();
            long owedA = record.ledger().generated() / 2 + record.ledger().generated() % 2 - world.damage(A.ship());
            long owedB = record.ledger().generated() / 2 - world.damage(B.ship());
            long toA = Math.min(Math.min(SLICE, owedA), pending);
            long toB = Math.min(Math.min(SLICE, owedB), pending - toA);
            final int current = slice;
            final boolean armed = !crashed && crashAt != null && current == crashSlice;
            coordinator.useFaults((point, ref) -> {
                if (armed && point == crashAt) {
                    throw new Crash(point);
                }
            });
            try {
                var reservation = coordinator.reserve(id, toA, toB, tick);
                Reserved reserved = assertInstanceOf(Reserved.class, reservation);
                List<Side> sides = new ArrayList<>(List.of(side(world, A.ship(), toA, Preflight.PASS, false),
                        side(world, B.ship(), toB, Preflight.PASS, false)));
                if (bFirst) {
                    java.util.Collections.reverse(sides);
                }
                Result result = coordinator.settle(reserved.slice(), sides, tick);
                assertEquals(Receipt.Outcome.COMMITTED, result.outcome());
                coordinator.prune(tick, 200);
                world.flush(book);
                coordinator.prune(tick, 200);
            } catch (Crash crash) {
                crashed = true;
                generation++;
                book = world.restart(generation, tick);
                coordinator = new ContactSliceCoordinator(book, world.journal(), ContactSliceCoordinator.Faults.NONE);
                world.flush(book);
            }
            slice++;
            tick++;
            assertTrue(slice < 1_000, "the episode drains");
        }
        return new Object[] {world, episode(book, id).orElseThrow().ledger()};
    }

    @Test
    void theGuaranteeIsTheAdrSentence() {
        assertEquals("Every side of a collision slice is debited at most once, by the side's own committed damage, "
                + "and a slice no side committed returns its whole share to the episode; whatever fails and whenever "
                + "the server stops, a restart settles each journalled slice from what committed and never commits it "
                + "again.", ContactSliceCoordinator.GUARANTEE);
    }

    @Test
    void everyFaultPointInEitherOrderConvergesToTheUninterruptedRun() throws Exception {
        Object[] clean = drain(null, 0, false);
        World cleanWorld = (World) clean[0];
        WorkLedger cleanLedger = (WorkLedger) clean[1];
        assertTrue(cleanLedger.generated() > 2 * SLICE, "the ram needs several slices: " + cleanLedger.generated());
        assertEquals(cleanLedger.generated(), cleanWorld.damage(A.ship()) + cleanWorld.damage(B.ship()));
        // Ship-key order, whatever order the sides were handed in.
        World reversed = (World) drain(null, 0, true)[0];
        for (int i = 0; i + 1 < reversed.commitOrder.size(); i += 2) {
            assertEquals(List.of(A.ship(), B.ship()), reversed.commitOrder.subList(i, i + 2),
                    "ship-key order in every slice, whatever order the sides were handed in");
        }
        for (FaultPoint point : FaultPoint.values()) {
            for (boolean bFirst : new boolean[] {false, true}) {
                for (int slice = 0; slice < 3; slice++) {
                    Object[] run = drain(point, slice, bFirst);
                    World world = (World) run[0];
                    WorkLedger ledger = (WorkLedger) run[1];
                    String label = point + " slice " + slice + (bFirst ? " B-first" : " A-first");
                    assertEquals(cleanWorld.damage, world.damage, label + ": final damage");
                    assertEquals(cleanLedger.consumed(), ledger.consumed(), label + ": consumed");
                    assertEquals(ledger.generated(), ledger.consumed() + ledger.releasedTotal() + ledger.pending()
                            + ledger.reserved(), label + ": conserved");
                    assertEquals(0, ledger.reserved(), label);
                }
            }
        }
    }

    @Test
    void aCrashBetweenCommitsReturnsTheUncommittedSideToPendingNotToTheOtherShip() throws Exception {
        World world = new World();
        ContactEpisodeBook book = rammed();
        EpisodeId id = episode(book).id();
        world.flush(book);
        long before = episode(book).ledger().pending();
        var coordinator = new ContactSliceCoordinator(book, world.journal(), (point, ref) -> {
            if (point == FaultPoint.BETWEEN_COMMITS) {
                throw new Crash(point);
            }
        });
        Reserved reserved = assertInstanceOf(Reserved.class, coordinator.reserve(id, 60, 40, 2));
        assertThrows(Crash.class, () -> coordinator.settle(reserved.slice(),
                List.of(side(world, A.ship(), 60, Preflight.PASS, false),
                        side(world, B.ship(), 40, Preflight.PASS, false)), 2));
        assertEquals(60, world.damage(A.ship()));
        assertEquals(0, world.damage(B.ship()));
        ContactEpisodeBook after = world.restart(2, 3);
        WorkLedger ledger = episode(after, id).orElseThrow().ledger();
        assertEquals(60, ledger.consumed());
        assertEquals(before - 60, ledger.pending(), "B's 40 J is pending again, A was not charged it");
        assertEquals(0, ledger.reserved());
        // The restart's probe settled it: a second settle of the same slice is refused and commits nothing.
        var again = new ContactSliceCoordinator(after, world.journal(), ContactSliceCoordinator.Faults.NONE);
        Result replay = again.settle(reserved.slice(), List.of(side(world, A.ship(), 60, Preflight.PASS, false)), 4);
        assertTrue(replay.replay());
        assertEquals(60, world.damage(A.ship()));
    }

    @Test
    void aCommittingSideWhoseRecordWasLostIsRefusedNeverReRun() throws Exception {
        World world = new World();
        ContactEpisodeBook book = rammed();
        EpisodeId id = episode(book).id();
        world.flush(book);
        var coordinator = new ContactSliceCoordinator(book, world.journal(), ContactSliceCoordinator.Faults.NONE);
        Reserved reserved = assertInstanceOf(Reserved.class, coordinator.reserve(id, 60, 40, 2));
        // The server stops inside A's commit, after the journal marked it COMMITTING and before it recorded it.
        Side dying = new Side() {
            @Override public ShipKey ship() { return A.ship(); }
            @Override public long joules() { return 60; }
            @Override public long eu() { return 6; }
            @Override public int calibration() { return 1; }
            @Override public Preflight preflight() { return Preflight.PASS; }
            @Override public Optional<String> commit() {
                world.damage.merge(A.ship(), 60L, Long::sum);
                throw new Crash(FaultPoint.BETWEEN_COMMITS);
            }
            @Override public void abandon() { }
        };
        assertThrows(Crash.class, () -> coordinator.settle(reserved.slice(),
                List.of(dying, side(world, B.ship(), 40, Preflight.PASS, false)), 2));
        ContactEpisodeBook after = world.restart(2, 3);
        WorkLedger ledger = episode(after, id).orElseThrow().ledger();
        assertEquals(0, ledger.consumed());
        assertEquals(60, ledger.released().getOrDefault(WorkLedger.ReleaseReason.REFUSED, 0L),
                "A's share is refused: it may have committed, so it is never planned again");
        assertEquals(episode(book).ledger().generated() - 60, ledger.pending());
    }

    @Test
    void aProtectedSideIsRefusedAndTheOtherCommitsOnlyItsOwnShare() {
        for (boolean protectA : new boolean[] {false, true}) {
            World world = new World();
            ContactEpisodeBook book = rammed();
            EpisodeId id = episode(book).id();
            long generated = episode(book).ledger().generated();
            var coordinator = new ContactSliceCoordinator(book, world.journal(), ContactSliceCoordinator.Faults.NONE);
            Reserved reserved = assertInstanceOf(Reserved.class, coordinator.reserve(id, 70, 30, 2));
            Result result = coordinator.settle(reserved.slice(), List.of(
                    side(world, A.ship(), 70, protectA ? Preflight.refuse("PROTECTED") : Preflight.PASS, false),
                    side(world, B.ship(), 30, protectA ? Preflight.PASS : Preflight.refuse("PROTECTED"), false)), 2);
            assertEquals(Receipt.Outcome.COMMITTED, result.outcome());
            assertEquals(protectA ? 0 : 70, world.damage(A.ship()));
            assertEquals(protectA ? 30 : 0, world.damage(B.ship()));
            WorkLedger ledger = episode(book, id).orElseThrow().ledger();
            assertEquals(protectA ? 30 : 70, ledger.consumed());
            assertEquals(protectA ? 70 : 30, ledger.released().get(WorkLedger.ReleaseReason.REFUSED));
            assertEquals(generated, ledger.consumed() + ledger.releasedTotal() + ledger.pending());
            assertTrue(result.detail().contains("PROTECTED"), result.detail());
        }
    }

    @Test
    void failedUnlinkIsRetriedAfterDurableShardWrite() {
        World world = new World();
        ContactEpisodeBook book = rammed();
        EpisodeId id = episode(book).id();
        var coordinator = new ContactSliceCoordinator(book, world.journal(), ContactSliceCoordinator.Faults.NONE);
        Reserved reserved = assertInstanceOf(Reserved.class, coordinator.reserve(id, 70, 30, 2));
        coordinator.settle(reserved.slice(), List.of(side(world, A.ship(), 70, Preflight.PASS, false)), 2);
        world.flush(book);
        world.failRemoval = true;
        coordinator.prune(3, 0);
        assertEquals(1, world.journal.size());
        world.failRemoval = false;
        coordinator.prune(4, 0);
        assertTrue(world.journal.isEmpty());
    }

    @Test
    void aNonresidentSideIsRefusedByName() {
        World world = new World();
        ContactEpisodeBook book = rammed();
        EpisodeId id = episode(book).id();
        var coordinator = new ContactSliceCoordinator(book, world.journal(), ContactSliceCoordinator.Faults.NONE);
        Reserved reserved = assertInstanceOf(Reserved.class, coordinator.reserve(id, 70, 30, 2));
        Result result = coordinator.settle(reserved.slice(),
                List.of(side(world, A.ship(), 70, Preflight.PASS, false)), 2);
        assertEquals(70, result.consumedA());
        assertEquals(30, result.refused());
        assertTrue(result.detail().contains("nonresident"), result.detail());
    }

    @Test
    void aTransientPreflightRollsTheWholeSliceBackAndCommitsNeither() {
        World world = new World();
        ContactEpisodeBook book = rammed();
        EpisodeId id = episode(book).id();
        long pending = episode(book).ledger().pending();
        var coordinator = new ContactSliceCoordinator(book, world.journal(), ContactSliceCoordinator.Faults.NONE);
        Reserved reserved = assertInstanceOf(Reserved.class, coordinator.reserve(id, 70, 30, 2));
        Result result = coordinator.settle(reserved.slice(), List.of(
                side(world, A.ship(), 70, Preflight.PASS, false),
                side(world, B.ship(), 30, Preflight.retry("TOPOLOGY_DEFERRED"), false)), 2);
        assertEquals(Receipt.Outcome.ROLLED_BACK, result.outcome());
        assertTrue(world.damage.isEmpty());
        assertEquals(pending, episode(book, id).orElseThrow().ledger().pending());
        assertTrue(world.journal.isEmpty(), "a slice nothing committed leaves no journal entry");
    }

    @Test
    void aSecondSideThatFailsAfterTheFirstCommittedIsRefusedNotRetried() {
        World world = new World();
        ContactEpisodeBook book = rammed();
        EpisodeId id = episode(book).id();
        var coordinator = new ContactSliceCoordinator(book, world.journal(), ContactSliceCoordinator.Faults.NONE);
        Reserved reserved = assertInstanceOf(Reserved.class, coordinator.reserve(id, 70, 30, 2));
        Result result = coordinator.settle(reserved.slice(), List.of(
                side(world, A.ship(), 70, Preflight.PASS, false),
                side(world, B.ship(), 30, Preflight.PASS, true)), 2);
        assertEquals(Receipt.Outcome.COMMITTED, result.outcome());
        assertEquals(70, result.consumedA());
        assertEquals(30, result.refused());
        assertEquals(30, episode(book, id).orElseThrow().ledger().released().get(WorkLedger.ReleaseReason.REFUSED));
    }

    @Test
    void aThousandRandomInterleavingsNeverDebitTwice() throws Exception {
        Random random = new Random(668);
        for (int run = 0; run < 1_000; run++) {
            World world = new World();
            ContactEpisodeBook book = rammed();
            EpisodeId id = episode(book).id();
            long generated = episode(book).ledger().generated();
            world.flush(book);
            long generation = 1;
            ContactSliceCoordinator coordinator = new ContactSliceCoordinator(book, world.journal(),
                    ContactSliceCoordinator.Faults.NONE);
            Map<SliceRef, long[]> settled = new LinkedHashMap<>();
            List<SliceRef> delivered = new ArrayList<>();
            long tick = 2;
            for (int step = 0; step < 12; step++, tick++) {
                EpisodeRecord record = episode(book, id).orElse(null);
                if (record == null || record.ledger().pending() <= 0 || record.state().terminal()) {
                    break;
                }
                long pending = record.ledger().pending();
                long toA = Math.min(1 + random.nextInt((int) SLICE), pending);
                long toB = Math.min(random.nextInt((int) SLICE), pending - toA);
                FaultPoint crash = random.nextInt(4) == 0
                        ? FaultPoint.values()[random.nextInt(FaultPoint.values().length)] : null;
                coordinator.useFaults((point, ref) -> {
                    if (point == crash) {
                        throw new Crash(point);
                    }
                });
                try {
                    var reservation = coordinator.reserve(id, toA, toB, tick);
                    if (!(reservation instanceof Reserved reserved)) {
                        continue;
                    }
                    delivered.add(reserved.slice());
                    List<Side> sides = new ArrayList<>();
                    // Dropped deliveries: a side may be missing; reordered: either order; duplicated: a side twice.
                    if (random.nextInt(8) != 0) {
                        sides.add(side(world, A.ship(), toA, Preflight.PASS, false));
                    }
                    if (random.nextInt(8) != 0) {
                        sides.add(side(world, B.ship(), toB, random.nextInt(10) == 0
                                ? Preflight.retry("BUDGET_DEFERRED") : Preflight.PASS, false));
                    }
                    if (random.nextBoolean()) {
                        java.util.Collections.reverse(sides);
                    }
                    Result result = coordinator.settle(reserved.slice(), sides, tick);
                    settled.put(reserved.slice(), new long[] {result.consumedA(), result.consumedB()});
                    if (random.nextInt(3) == 0 && !delivered.isEmpty()) {
                        // A duplicate delivery of an earlier slice: a no-op that commits nothing.
                        SliceRef again = delivered.get(random.nextInt(delivered.size()));
                        long beforeA = world.damage(A.ship());
                        long beforeB = world.damage(B.ship());
                        coordinator.settle(again, List.of(side(world, A.ship(), 1, Preflight.PASS, false),
                                side(world, B.ship(), 1, Preflight.PASS, false)), tick);
                        assertEquals(beforeA, world.damage(A.ship()), "run " + run);
                        assertEquals(beforeB, world.damage(B.ship()), "run " + run);
                    }
                    if (random.nextBoolean()) {
                        world.flush(book);
                        coordinator.prune(tick, 200);
                    }
                } catch (Crash stopped) {
                    generation++;
                    book = world.restart(generation, tick);
                    coordinator = new ContactSliceCoordinator(book, world.journal(),
                            ContactSliceCoordinator.Faults.NONE);
                    world.flush(book);
                }
            }
            world.flush(book);
            WorkLedger ledger = episode(book, id).orElseThrow().ledger();
            // Every joule the ships took is one the ledger counts as consumed, once; nothing was minted.
            assertEquals(world.damage(A.ship()) + world.damage(B.ship()), ledger.consumed(), "run " + run);
            assertEquals(generated, ledger.generated(), "run " + run);
            assertEquals(generated, ledger.consumed() + ledger.releasedTotal() + ledger.pending()
                    + ledger.reserved(), "run " + run);
        }
    }

    @Test
    void aJournalThatCannotBeWrittenReservesNothing() {
        ContactEpisodeBook book = rammed();
        EpisodeId id = episode(book).id();
        long pending = episode(book).ledger().pending();
        var coordinator = new ContactSliceCoordinator(book, new ContactSliceJournal() {
            @Override
            public void write(Entry entry) throws java.io.IOException {
                throw new java.io.IOException("disk full");
            }

            @Override
            public void remove(Key key) { }
        }, ContactSliceCoordinator.Faults.NONE);
        var reservation = coordinator.reserve(id, 70, 30, 2);
        assertInstanceOf(ContactEpisodeBook.ReserveRefused.class, reservation);
        assertEquals(pending, episode(book, id).orElseThrow().ledger().pending());
        assertTrue(coordinator.describe().contains("disk full"), coordinator.describe());
    }

    @Test
    void anUnreadableJournalRefusesItsReservedSlicesRatherThanReRunningThem() throws Exception {
        World world = new World();
        ContactEpisodeBook book = rammed();
        EpisodeId id = episode(book).id();
        var coordinator = new ContactSliceCoordinator(book, world.journal(), ContactSliceCoordinator.Faults.NONE);
        assertInstanceOf(Reserved.class, coordinator.reserve(id, 70, 30, 2));
        world.flush(book);
        List<EpisodeRecord> all = new ArrayList<>();
        for (Map.Entry<ShipKey, byte[]> shard : world.shards.entrySet()) {
            all.addAll(ContactEpisodeCodec.decode(shard.getKey(), shard.getValue()));
        }
        ContactEpisodeBook after = new ContactEpisodeBook(2, Set.of());
        after.rehydrate(all, ContactSliceJournal.probe(List.of(),
                List.<long[]>of(new long[] {id.generation(), id.ordinal()})), 3);
        WorkLedger ledger = episode(after, id).orElseThrow().ledger();
        assertEquals(100, ledger.released().get(WorkLedger.ReleaseReason.REFUSED));
        assertEquals(0, ledger.consumed());
    }

    @Test
    void faultPointsParseAsThePropertySpellsThem() {
        assertEquals(Optional.of(FaultPoint.BETWEEN_COMMITS), FaultPoint.parse("between-commits"));
        assertEquals(Optional.of(FaultPoint.AFTER_RESERVE), FaultPoint.parse("AFTER_RESERVE"));
        assertEquals(Optional.empty(), FaultPoint.parse("never"));
    }
}
