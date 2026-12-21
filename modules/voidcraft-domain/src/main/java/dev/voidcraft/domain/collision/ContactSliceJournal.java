package dev.voidcraft.domain.collision;

import dev.voidcraft.domain.collision.ContactEpisodeBook.Receipt;
import dev.voidcraft.domain.collision.ContactEpisodeBook.SliceRef;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.ship.ShipKey;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Issue #668 (C1): the durable record of every collision slice in flight, written before any ship is changed and kept
 * until the book's own ledger has saved the slice's settlement (ADR-0169 D9 point 3).
 *
 * <p>One {@link Entry} per slice: the shares reserved for each side ({@code intent}), each side's commit as it happens
 * ({@code committed}), and the book's acknowledgement ({@code settled}). After a crash the entries answer the book's
 * {@link ContactEpisodeBook.CommitProbe}: a committed side keeps exactly its consumption and is never re-run; a side
 * recorded as {@link Stage#COMMITTING} without its commit is refused (its commit may have run), as is a side refused
 * by name; a side never touched returns its share to pending, to be planned again. A slice whose journal could not
 * be read is answered {@code REFUSED} in full: less damage, never twice.
 */
public interface ContactSliceJournal {

    /** Nothing durable: tests and a world whose journal could not be opened. Answers no slice. */
    ContactSliceJournal NONE = new ContactSliceJournal() {
        @Override
        public void write(Entry entry) { }

        @Override
        public void remove(Key key) { }
    };

    /** A slice's identity across boots: the episode's generation and ordinal and the slice number. */
    record Key(long generation, long ordinal, long slice) implements Comparable<Key> {
        private static final Comparator<Key> ORDER = Comparator.comparingLong(Key::generation)
                .thenComparingLong(Key::ordinal).thenComparingLong(Key::slice);

        public Key {
            if (generation <= 0 || ordinal <= 0 || slice < 0) {
                throw new IllegalArgumentException("slice key out of range");
            }
        }

        public static Key of(SliceRef slice) {
            return new Key(slice.episode().generation(), slice.episode().ordinal(), slice.slice());
        }

        @Override
        public int compareTo(Key other) {
            return ORDER.compare(this, other);
        }

        /** @return {@code ce-<generation>-<ordinal>:<slice>} */
        public String text() {
            return "ce-" + generation + "-" + ordinal + ":" + slice;
        }
    }

    /** Where one side's commit stands. */
    enum Stage {
        /** Reserved; nothing of this side has been touched. */
        RESERVED,
        /** Its commit was about to run: after a crash nobody knows whether it did, so its share is refused. */
        COMMITTING,
        /** Committed; {@code consumed} is what it took. */
        COMMITTED,
        /** Refused by name (protected, nonresident, gone, or its commit failed after the other side's). */
        REFUSED;

        boolean touched() {
            return this != RESERVED;
        }

        boolean lost() {
            return this == COMMITTING || this == REFUSED;
        }
    }

    /** One side's share of a slice and, once it committed, what it consumed. */
    record Share(ShipKey ship, long reserved, Stage stage, long consumed, long eu, int calibration) {
        public Share {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(stage, "stage");
            if (reserved < 0 || consumed < 0 || consumed > reserved || eu < 0 || calibration < 0) {
                throw new IllegalArgumentException("share out of range");
            }
            if (stage != Stage.COMMITTED && (consumed != 0 || eu != 0)) {
                throw new IllegalArgumentException("an uncommitted share consumed nothing");
            }
        }

        public static Share reserved(ShipKey ship, long reserved) {
            return new Share(ship, reserved, Stage.RESERVED, 0, 0, 0);
        }

        public boolean committed() {
            return stage == Stage.COMMITTED;
        }

        public Share committing() {
            return new Share(ship, reserved, Stage.COMMITTING, 0, 0, 0);
        }

        public Share refused() {
            return new Share(ship, reserved, Stage.REFUSED, 0, 0, 0);
        }

        public Share committed(long consumed, long eu, int calibration) {
            return new Share(ship, reserved, Stage.COMMITTED, consumed, eu, calibration);
        }
    }

    /**
     * One slice.
     *
     * @param key the slice
     * @param a A's share
     * @param b B's share; empty when B is the world
     * @param worldShare joules reserved for the world side (B terrain), {@code 0} otherwise
     * @param ackVersion the book version that holds the settlement, {@code -1} until acknowledged
     * @param settledTick the tick it was acknowledged, {@code -1} until then
     */
    record Entry(Key key, Share a, Optional<Share> b, long worldShare, long ackVersion, long settledTick,
            Optional<EpisodeRecord> checkpoint, Stage worldStage, long worldConsumed) {
        public Entry(Key key, Share a, Optional<Share> b, long worldShare, long ackVersion, long settledTick) {
            this(key, a, b, worldShare, ackVersion, settledTick, Optional.empty(), Stage.RESERVED, 0);
        }

        public Entry {
            if (checkpoint.isPresent()) {
                var record = checkpoint.get();
                if (!key.equals(Key.of(new SliceRef(record.id(), record.nextSlice() - 1)))
                        || !a.ship().equals(record.id().a()) || !b.map(Share::ship).equals(record.id().b())
                        || record.progress().isEmpty() || !record.awaitingSettlement()) {
                    throw new IllegalArgumentException("journal checkpoint identity mismatch");
                }
            }
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(a, "a");
            Objects.requireNonNull(b, "b");
            Objects.requireNonNull(worldStage, "worldStage");
            if (worldConsumed < 0 || worldConsumed > worldShare
                    || worldStage != Stage.COMMITTED && worldConsumed != 0
                    || worldStage != Stage.RESERVED && (worldShare == 0 || !a.committed())) {
                throw new IllegalArgumentException("invalid world receipt");
            }
            if (worldShare < 0 || b.isPresent() && worldShare != 0) {
                throw new IllegalArgumentException("a world share belongs only to a terrain slice");
            }
            if (b.isPresent() && b.get().ship().value() <= a.ship().value()) {
                throw new IllegalArgumentException("slice sides must be ordered by ship key");
            }
        }

        public static Entry intent(SliceRef slice, long toA, long toB) {
            var id = slice.episode();
            return new Entry(Key.of(slice), Share.reserved(id.a(), toA),
                    id.b().map(ship -> Share.reserved(ship, toB)), id.b().isPresent() ? 0 : toB, -1, -1);
        }

        public Entry checkpoint(EpisodeRecord record) {
            return new Entry(key, a, b, worldShare, ackVersion, settledTick, Optional.of(record),
                    worldStage, worldConsumed);
        }

        public Entry world(Stage stage, long spent) {
            return new Entry(key, a, b, worldShare, ackVersion, settledTick, checkpoint, stage, spent);
        }

        public boolean settled() {
            return ackVersion >= 0;
        }

        public List<Share> sides() {
            return b.map(other -> List.of(a, other)).orElse(List.of(a));
        }

        public Entry with(Share share) {
            if (share.ship().equals(a.ship())) {
                return new Entry(key, share, b, worldShare, ackVersion, settledTick, checkpoint,
                        worldStage, worldConsumed);
            }
            if (b.isPresent() && b.get().ship().equals(share.ship())) {
                return new Entry(key, a, Optional.of(share), worldShare, ackVersion, settledTick, checkpoint,
                        worldStage, worldConsumed);
            }
            throw new IllegalArgumentException(share.ship() + " is not a side of " + key.text());
        }

        public Entry settledAt(long version, long tick) {
            return new Entry(key, a, b, worldShare, Math.max(0, version), tick, checkpoint,
                    worldStage, worldConsumed);
        }

        /**
         * The receipt this entry proves. What committed stays committed; a side refused by name, or whose commit may
         * have run unrecorded, is refused; a side never touched returns its share to the episode's pending work, so
         * the next slice plans it again. Nothing is committed twice.
         *
         * @param slice the slice
         * @return the receipt
         */
        public Receipt receipt(SliceRef slice) {
            long consumedA = a.consumed();
            long consumedB = b.map(Share::consumed).orElse(worldConsumed);
            long refused = (a.stage().lost() ? a.reserved() : 0)
                    + b.map(side -> side.stage().lost() ? side.reserved() : 0L).orElse(0L);
            // Terrain permits last only through this P8. After A may have committed, stale or ambiguous
            // excavation work must not roll into a later hull wave or be applied to replacement terrain.
            if (a.stage().touched()) {
                refused += worldShare - worldConsumed;
            }
            int calibration = Math.max(a.calibration(), b.map(Share::calibration).orElse(0));
            boolean committed = a.committed() || b.map(Share::committed).orElse(false);
            if (!committed && refused == 0) {
                return new Receipt(slice, Receipt.Outcome.ROLLED_BACK, 0, 0, 0, 0, 0, 0);
            }
            long whole = a.reserved() + b.map(Share::reserved).orElse(0L) + worldShare;
            if (!committed && refused == whole) {
                return new Receipt(slice, Receipt.Outcome.REFUSED, 0, 0, whole, 0, 0, 0);
            }
            // Committed, or partly refused with the rest untouched: the receipt names each part; the rest is pending.
            return new Receipt(slice, Receipt.Outcome.COMMITTED, consumedA, consumedB, refused, a.eu(),
                    b.map(Share::eu).orElse(0L), committed ? calibration : 0);
        }
    }

    /**
     * Writes (or replaces) one slice's entry, durably, before returning.
     *
     * @param entry the entry
     * @throws IOException when it did not reach storage
     */
    void write(Entry entry) throws IOException;

    /**
     * Remove the resume geometry of a retired episode before its shard can disappear. Keep all receipts
     * intact so a failure before shard replacement can still reconcile the old shard without replay.
     */
    default void beforeShard(ContactEpisodeBook.ShardWrite shard, Collection<Entry> entries) throws IOException {
        for (Entry entry : entries) {
            if (entry.checkpoint().isEmpty() || !entry.a().ship().equals(shard.ship())) { continue; }
            var id = entry.checkpoint().get().id();
            if (shard.episodes().stream().noneMatch(record -> record.id().equals(id))) {
                write(new Entry(entry.key(), entry.a(), entry.b(), entry.worldShare(), entry.ackVersion(),
                        entry.settledTick(), Optional.empty(), entry.worldStage(), entry.worldConsumed()));
            }
        }
    }

    /**
     * Forgets one settled slice once the book's saved ledger holds its settlement.
     *
     * @param key the slice
     * @throws IOException when the removal did not reach storage
     */
    void remove(Key key) throws IOException;

    /** Merge the newest reservation with the saved shards before reconciling the per-side receipts. */
    static List<EpisodeRecord> recover(List<EpisodeRecord> loaded, Collection<Entry> entries) {
        var byId = new java.util.LinkedHashMap<dev.voidcraft.model.collision.EpisodeId, EpisodeRecord>();
        for (var record : loaded) { byId.put(record.id(), record); }
        for (var entry : entries) {
            if (entry.checkpoint().isEmpty()) { continue; }
            var candidate = entry.checkpoint().get();
            var saved = candidate.progress().orElseThrow();
            if (entry.a().stage().lost() || entry.b().map(side -> side.stage().lost()).orElse(false)) {
                candidate = candidate.withProgress(new dev.voidcraft.model.collision.CrushProgress(saved.allowance(),
                        entry.a().stage().lost() ? Optional.empty() : saved.a(),
                        entry.b().map(side -> side.stage().lost()).orElse(false) ? Optional.empty() : saved.b()));
            }
            var current = byId.get(candidate.id());
            // Never replace a settled shard with its older intent.
            if (current == null || candidate.nextSlice() > current.nextSlice()
                    || candidate.nextSlice() == current.nextSlice() && current.awaitingSettlement()) {
                byId.put(candidate.id(), candidate);
            }
        }
        return List.copyOf(byId.values());
    }

    /**
     * The book's commit probe over entries read at boot (ADR-0169 D6, D9 point 3).
     *
     * @param entries the entries read
     * @param unreadable episodes ({@code generation, ordinal}) whose journal could not be read: their reserved slices
     *     are refused in full rather than rolled back and re-run
     * @return the probe
     */
    static ContactEpisodeBook.CommitProbe probe(Collection<Entry> entries, Collection<long[]> unreadable) {
        Map<Key, Entry> byKey = new TreeMap<>();
        entries.forEach(entry -> byKey.put(entry.key(), entry));
        List<long[]> lost = List.copyOf(unreadable);
        return new ContactEpisodeBook.CommitProbe() {
            @Override
            public Optional<Receipt> settled(SliceRef slice) {
                Entry entry = byKey.get(Key.of(slice));
                if (entry != null) {
                    return Optional.of(entry.receipt(slice));
                }
                boolean gone = lost.stream().anyMatch(id -> id[0] == slice.episode().generation()
                        && id[1] == slice.episode().ordinal());
                // The journal that would have said what committed is gone: refuse the slice, never re-run it.
                return gone ? Optional.of(new Receipt(slice, Receipt.Outcome.REFUSED, 0, 0, 0, 0, 0, 0))
                        : Optional.empty();
            }

            @Override
            public List<Receipt> unseen(dev.voidcraft.model.collision.EpisodeId episode, long fromSlice) {
                List<Receipt> receipts = new ArrayList<>();
                for (Entry entry : byKey.values()) {
                    Key key = entry.key();
                    if (key.generation() == episode.generation() && key.ordinal() == episode.ordinal()
                            && key.slice() >= fromSlice) {
                        Receipt receipt = entry.receipt(new SliceRef(episode, key.slice()));
                        if (receipt.outcome() != Receipt.Outcome.ROLLED_BACK) {
                            receipts.add(receipt);
                        }
                    }
                }
                return receipts;
            }
        };
    }
}
