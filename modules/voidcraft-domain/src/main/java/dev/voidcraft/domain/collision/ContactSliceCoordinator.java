package dev.voidcraft.domain.collision;

import dev.voidcraft.domain.collision.ContactEpisodeBook.Ack;
import dev.voidcraft.domain.collision.ContactEpisodeBook.Receipt;
import dev.voidcraft.domain.collision.ContactEpisodeBook.Reserved;
import dev.voidcraft.domain.collision.ContactEpisodeBook.SliceRef;
import dev.voidcraft.domain.collision.ContactSliceJournal.Entry;
import dev.voidcraft.domain.collision.ContactSliceJournal.Key;
import dev.voidcraft.model.collision.EpisodeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Issue #668 (C1): the one coordinator through which a collision slice's damage is committed to every ship it names
 * (ADR-0169 D9, the coordinator the owner chose over a saga).
 *
 * <p><b>The guarantee:</b> {@value #GUARANTEE}
 *
 * <p>Protocol, per slice:
 * <ol>
 *   <li>P7 {@link #reserve}: one reservation for every side in the book, then the journal's intent written durably
 *   ({@link FaultPoint#AFTER_RESERVE}). A journal that cannot be written rolls the reservation back at once.</li>
 *   <li>P8 {@link #settle}: preflight every side in ship-key order. A side that answers {@link Verdict#RETRY} (a
 *   region, budget or revision that may clear) rolls the whole slice back and abandons every staged plan. A side that
 *   answers {@link Verdict#REFUSE} (protected, nonresident, gone) has its share refused by name; the other side's
 *   share is <em>not</em> increased.</li>
 *   <li>Commit the sides that passed, in ship-key order, journalling each commit as it happens
 *   ({@link FaultPoint#BETWEEN_COMMITS} after the first). Preflight ran on the same thread in the same P8 with nothing
 *   in between, so a passed side does not fail its commit; if one ever does, it is refused, never retried, because
 *   the side before it cannot be uncommitted.</li>
 *   <li>Acknowledge the book once with every side's consumption ({@link FaultPoint#BEFORE_ACKNOWLEDGE} before,
 *   {@link FaultPoint#BEFORE_PUBLISH} after), mark the journal entry settled, then publish to the caller.</li>
 * </ol>
 *
 * <p>Idempotent by episode, slice and ship: a second {@link #settle} of a slice already settled returns its recorded
 * result and touches nothing.
 */
@CalledOn(ThreadRole.GAME)
public final class ContactSliceCoordinator {

    /** The one sentence ADR-0169 D9 states and {@code ContactSliceCoordinatorTest} tests. */
    public static final String GUARANTEE = "Every side of a collision slice is debited at most once, by the side's own "
            + "committed damage, and a slice no side committed returns its whole share to the episode; whatever fails "
            + "and whenever the server stops, a restart settles each journalled slice from what committed and never "
            + "commits it again.";

    /** Where a test (or {@code -Dvoidcraft.collision.faultPause}) may stop the protocol. */
    public enum FaultPoint {
        /** After the book reserved the slice and the journal holds its intent. */
        AFTER_RESERVE,
        /** After the first side committed and before the second. */
        BETWEEN_COMMITS,
        /** After every side committed and before the book was acknowledged. */
        BEFORE_ACKNOWLEDGE,
        /** After the acknowledgement and before the result was published. */
        BEFORE_PUBLISH;

        /** @return the property spelling, {@code after-reserve} and so on */
        public String spelling() {
            return name().toLowerCase(java.util.Locale.ROOT).replace('_', '-');
        }

        public static Optional<FaultPoint> parse(String text) {
            if (text == null) {
                return Optional.empty();
            }
            for (FaultPoint point : values()) {
                if (point.spelling().equals(text.trim()) || point.name().equalsIgnoreCase(text.trim())) {
                    return Optional.of(point);
                }
            }
            return Optional.empty();
        }
    }

    /** A test's or an operator's stop: thrown or blocked inside, as the transporter's fault pause does. */
    @FunctionalInterface
    public interface Faults {
        Faults NONE = (point, slice) -> { };

        void at(FaultPoint point, SliceRef slice);
    }

    /** What a side's preflight decided. */
    public enum Verdict { PASS, RETRY, REFUSE }

    /** One ship's staged damage for one slice. */
    public interface Side {
        ShipKey ship();

        /** @return joules this side consumes when it commits (at most its reserved share) */
        long joules();

        long eu();

        int calibration();

        /** @return the verdict and, unless it passed, why */
        Preflight preflight();

        /** @return empty when committed, else why not */
        Optional<String> commit();

        /** Advance the local wave only after the physical mutation succeeded, before journalling COMMITTED. */
        default Optional<dev.voidcraft.model.collision.CrushProgress> continuationAfterCommit() {
            return Optional.empty();
        }

        /** Drops the staged plan without committing it. */
        void abandon();
    }

    public record Preflight(Verdict verdict, String reason) {
        public static final Preflight PASS = new Preflight(Verdict.PASS, "");

        public Preflight {
            Objects.requireNonNull(verdict, "verdict");
            Objects.requireNonNull(reason, "reason");
        }

        public static Preflight retry(String reason) {
            return new Preflight(Verdict.RETRY, reason);
        }

        public static Preflight refuse(String reason) {
            return new Preflight(Verdict.REFUSE, reason);
        }
    }

    /** What one slice came to. */
    public record Result(SliceRef slice, Receipt.Outcome outcome, long consumedA, long consumedB, long refused,
            List<ShipKey> committed, String detail, boolean replay) {
        public Result {
            committed = List.copyOf(committed);
        }
    }

    private record Pending(Reserved reserved, long toA, long toB) { }

    private static final int REMEMBERED = 512;

    private final ContactEpisodeBook book;
    private final ContactSliceJournal journal;
    private Faults faults;
    private final Map<Key, Pending> pending = new LinkedHashMap<>();
    private final Map<Key, Entry> entries = new LinkedHashMap<>();
    private final Map<Key, Result> results = new LinkedHashMap<>();
    private long journalWrites;
    private long journalFailures;
    private long journalNanos;
    private long slicesCommitted;
    private long slicesRolledBack;
    private long slicesRefused;
    private String lastFault = "none";

    public ContactSliceCoordinator(ContactEpisodeBook book, ContactSliceJournal journal, Faults faults) {
        this.book = Objects.requireNonNull(book, "book");
        this.journal = Objects.requireNonNull(journal, "journal");
        this.faults = Objects.requireNonNull(faults, "faults");
    }

    /** Replaces the fault hook (tests). */
    public void useFaults(Faults hook) {
        faults = Objects.requireNonNull(hook, "hook");
    }

    /**
     * P7: reserve one slice for every side and journal its intent before anything is staged.
     *
     * @param episode the episode
     * @param toA joules for A
     * @param toB joules for B (the world's when B is terrain)
     * @param now the tick
     * @return the reservation, or why not
     */
    @CalledIn(TickPhase.P7_RESOLVE_INTERACTIONS)
    public ContactEpisodeBook.Reservation reserve(EpisodeId episode, long toA, long toB, long now) {
        var reservation = book.reserve(episode, toA, toB, now);
        if (!(reservation instanceof Reserved reserved)) {
            return reservation;
        }
        Entry intent = Entry.intent(reserved.slice(), reserved.toA(), reserved.toB());
        var record = book.snapshot().open().stream().filter(row -> row.id().equals(episode)).findFirst();
        if (record.isPresent() && record.get().progress().isPresent()) {
            intent = intent.checkpoint(record.get());
        }
        if (!write(intent)) {
            book.acknowledge(rolledBack(reserved.slice()), now);
            return new ContactEpisodeBook.ReserveRefused("the slice journal could not be written: " + lastFault);
        }
        entries.put(intent.key(), intent);
        pending.put(intent.key(), new Pending(reserved, reserved.toA(), reserved.toB()));
        faults.at(FaultPoint.AFTER_RESERVE, reserved.slice());
        return reserved;
    }

    /**
     * P7 or P8: a reserved slice that will not be staged after all (nothing was planned or admitted).
     *
     * @param slice the slice
     * @param now the tick
     * @return the result
     */
    public Result rollBack(SliceRef slice, String why, long now) {
        return finish(slice, rolledBack(slice), List.of(), "rolled back: " + why, now);
    }

    /**
     * P8: preflight, commit, acknowledge and publish one slice.
     *
     * @param slice the slice {@link #reserve} returned
     * @param sides the staged sides present (a side missing here, such as a nonresident ship, is refused)
     * @param now the tick
     * @return the result; a replay of a settled slice returns its recorded result
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public Result settle(SliceRef slice, List<Side> sides, long now) {
        return settle(slice, sides, now, null);
    }

    /** World edits require a committed hull side in the same slice and a durable pre-write marker. */
    @CalledIn(TickPhase.P8_COMMIT)
    Result settle(SliceRef slice, List<Side> sides, long now, java.util.function.LongSupplier terrain) {
        Key key = Key.of(slice);
        Result recorded = results.get(key);
        if (recorded != null) {
            sides.forEach(Side::abandon);
            return new Result(recorded.slice(), recorded.outcome(), recorded.consumedA(), recorded.consumedB(),
                    recorded.refused(), recorded.committed(), recorded.detail(), true);
        }
        Pending held = pending.get(key);
        if (held == null) {
            sides.forEach(Side::abandon);
            return new Result(slice, Receipt.Outcome.REFUSED, 0, 0, 0, List.of(), "slice was not reserved here",
                    true);
        }
        List<Side> ordered = new ArrayList<>(sides);
        ordered.sort(Comparator.comparingLong(side -> side.ship().value()));
        EpisodeId id = slice.episode();
        List<Side> passed = new ArrayList<>();
        List<String> reasons = new ArrayList<>();
        List<ShipKey> refusedSides = new ArrayList<>();
        for (Side side : ordered) {
            if (!side.ship().equals(id.a()) && !id.b().map(side.ship()::equals).orElse(false)) {
                side.abandon();
                reasons.add(side.ship() + " is not a side of " + key.text());
                continue;
            }
            Preflight verdict = side.preflight();
            switch (verdict.verdict()) {
                case PASS -> passed.add(side);
                case REFUSE -> {
                    side.abandon();
                    refusedSides.add(side.ship());
                    reasons.add(side.ship() + " refused: " + verdict.reason());
                }
                case RETRY -> {
                    ordered.forEach(Side::abandon);
                    return finish(slice, rolledBack(slice), List.of(),
                            "rolled back: " + side.ship() + " " + verdict.reason(), now);
                }
            }
        }
        Entry entry = entries.get(key);
        // A side refused by name, or absent (nonresident, gone), has its share refused: never moved to the other.
        for (ShipKey ship : List.of(id.a(), id.b().orElse(id.a()))) {
            boolean present = passed.stream().anyMatch(side -> side.ship().equals(ship));
            if (!present && shareOf(entry, ship).stage() == ContactSliceJournal.Stage.RESERVED
                    && (refusedSides.contains(ship) || shareOf(entry, ship).reserved() > 0)) {
                entry = entry.with(shareOf(entry, ship).refused());
                if (!refusedSides.contains(ship)) {
                    reasons.add(ship + " refused: no staged plan (nonresident or gone)");
                }
            }
        }
        entries.put(key, entry);
        List<ShipKey> committed = new ArrayList<>();
        for (Side side : passed) {
            long share = side.ship().equals(id.a()) ? held.toA() : held.toB();
            if (side.joules() > share) {
                side.abandon();
                entry = entry.with(shareOf(entry, side.ship()).refused());
                entries.put(key, entry);
                reasons.add(side.ship() + " planned " + side.joules() + " J above its " + share + " J share");
                continue;
            }
            Entry marked = entry.with(shareOf(entry, side.ship()).committing());
            if (!write(marked)) {
                // The journal cannot say this commit may have run: do not run it.
                if (committed.isEmpty()) {
                    passed.forEach(Side::abandon);
                    return finish(slice, rolledBack(slice), List.of(), "rolled back: " + lastFault, now);
                }
                side.abandon();
                entry = entry.with(shareOf(entry, side.ship()).refused());
                entries.put(key, entry);
                reasons.add(side.ship() + " not committed: " + lastFault);
                continue;
            }
            entry = marked;
            entries.put(key, entry);
            Optional<String> failure = side.commit();
            if (failure.isPresent()) {
                if (committed.isEmpty()) {
                    // Nothing has changed yet: the whole slice can still go back to the episode.
                    passed.forEach(Side::abandon);
                    return finish(slice, rolledBack(slice), List.of(),
                            "rolled back: " + side.ship() + " commit " + failure.get(), now);
                }
                // The side before it cannot be uncommitted: this side's share is refused, never retried.
                entry = entry.with(shareOf(entry, side.ship()).refused());
                entries.put(key, entry);
                reasons.add(side.ship() + " commit failed after " + committed.get(0) + ": " + failure.get());
                continue;
            }
            committed.add(side.ship());
            var advanced = side.continuationAfterCommit();
            if (advanced.isPresent() && entry.checkpoint().isPresent()) {
                entry = entry.checkpoint(entry.checkpoint().get().withProgress(advanced.get()));
            }
            entry = entry.with(shareOf(entry, side.ship()).committed(side.joules(), side.eu(), side.calibration()));
            entries.put(key, entry);
            // The commit is the truth now; a journal that cannot record it is reported, and the probe answers this
            // slice as refused after a crash rather than re-running it.
            write(entry);
            if (committed.size() == 1 && passed.size() > 1) {
                faults.at(FaultPoint.BETWEEN_COMMITS, slice);
            }
        }
        if (entry.worldShare() > 0 && entry.a().committed()) {
            var marked = entry.world(ContactSliceJournal.Stage.COMMITTING, 0);
            if (terrain == null || journal == ContactSliceJournal.NONE || !write(marked)) {
                reasons.add("terrain refused: no durable plan");
                entry = entry.world(ContactSliceJournal.Stage.REFUSED, 0);
            } else {
                faults.at(FaultPoint.BETWEEN_COMMITS, slice);
                entry = marked;
                try {
                    entry = entry.world(ContactSliceJournal.Stage.COMMITTED, terrain.getAsLong());
                } catch (RuntimeException uncertain) {
                    reasons.add("terrain uncertain: " + uncertain);
                }
                write(entry);
            }
            entries.put(key, entry);
            reasons.add("terrainJ=" + entry.worldConsumed() + "/" + entry.worldShare());
        }
        Receipt receipt = entry.receipt(slice);
        return finish(slice, receipt, committed, reasons.isEmpty() ? "committed" : String.join("; ", reasons), now);
    }

    private static ContactSliceJournal.Share shareOf(Entry entry, ShipKey ship) {
        return entry.a().ship().equals(ship) ? entry.a() : entry.b().orElseThrow();
    }

    private Result finish(SliceRef slice, Receipt receipt, List<ShipKey> committed, String detail, long now) {
        Key key = Key.of(slice);
        if (receipt.outcome() == Receipt.Outcome.COMMITTED) {
            faults.at(FaultPoint.BEFORE_ACKNOWLEDGE, slice);
        }
        Ack ack = book.acknowledge(receipt, now);
        pending.remove(key);
        Entry entry = entries.remove(key);
        if (entry != null && receipt.outcome() == Receipt.Outcome.COMMITTED) {
            // Kept, settled, until the book's saved ledger holds this settlement (prune).
            Entry settled = entry.settledAt(ack.version(), now);
            entries.put(key, settled);
            write(settled);
            faults.at(FaultPoint.BEFORE_PUBLISH, slice);
        } else if (entry != null) {
            // Nothing committed: the book holds the whole answer, and a crash before its write rolls back the same way.
            if (!remove(key)) { entries.put(key, entry.settledAt(ack.version(), now)); }
        }
        switch (receipt.outcome()) {
            case COMMITTED -> slicesCommitted++;
            case ROLLED_BACK -> slicesRolledBack++;
            case REFUSED -> slicesRefused++;
        }
        Result result = new Result(slice, receipt.outcome(), receipt.consumedA(), receipt.consumedB(),
                receipt.refused(), committed, detail + " (" + ack.outcome() + ")", false);
        results.put(key, result);
        while (results.size() > REMEMBERED) {
            results.remove(results.keySet().iterator().next());
        }
        return result;
    }

    /**
     * After the book's shards were written: forget every settled entry the saved ledger now holds.
     *
     * @param now the tick
     * @param graceTicks how long a settled entry of an episode the book no longer holds is kept
     */
    public void prune(long now, long graceTicks) {
        for (Entry entry : List.copyOf(entries.values())) {
            if (!entry.settled() || pending.containsKey(entry.key())) {
                continue;
            }
            EpisodeId id = book.snapshot().open().stream()
                    .filter(open -> open.id().generation() == entry.key().generation()
                            && open.id().ordinal() == entry.key().ordinal())
                    .map(open -> open.id()).findFirst().orElse(null);
            boolean saved = id != null && book.durableVersion(id) >= entry.ackVersion();
            boolean gone = id == null && now - entry.settledTick() >= graceTicks;
            if (saved || gone) {
                if (remove(entry.key())) { entries.remove(entry.key()); }
            }
        }
    }

    private boolean write(Entry entry) {
        long started = System.nanoTime();
        try {
            journal.write(entry);
            journalWrites++;
            return true;
        } catch (IOException | RuntimeException failure) {
            journalFailures++;
            lastFault = "journal write " + entry.key().text() + ": " + failure.getMessage();
            return false;
        } finally {
            journalNanos += System.nanoTime() - started;
        }
    }

    private boolean remove(Key key) {
        try {
            journal.remove(key);
            return true;
        } catch (IOException | RuntimeException failure) {
            journalFailures++;
            lastFault = "journal remove " + key.text() + ": " + failure.getMessage();
            return false;
        }
    }

    private static Receipt rolledBack(SliceRef slice) {
        return new Receipt(slice, Receipt.Outcome.ROLLED_BACK, 0, 0, 0, 0, 0, 0);
    }

    /** @return the journal entries still held, oldest first */
    public List<Entry> held() {
        return List.copyOf(entries.values());
    }

    /** @return one line for {@code collision stats} */
    public String describe() {
        return String.format(java.util.Locale.ROOT,
                "slice coordinator #668: committed=%d rolledBack=%d refused=%d inFlight=%d journalHeld=%d "
                        + "journalWrites=%d journalFailures=%d journalMeanMs=%.3f lastFault=%s",
                slicesCommitted, slicesRolledBack, slicesRefused, pending.size(), entries.size(), journalWrites,
                journalFailures, journalWrites == 0 ? 0.0 : journalNanos / 1e6 / journalWrites, lastFault);
    }
}
