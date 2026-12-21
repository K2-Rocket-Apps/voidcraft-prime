package dev.voidcraft.model.collision;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Everything one contact episode is, as an immutable value: what the P1 snapshot publishes, the inspector prints and
 * {@link ContactEpisodeCodec} writes (Issue #647, A4).
 *
 * <p>The constructor checks the bounds and the cross-field identities, so a record read back from disk that does not
 * balance is refused rather than believed: the entries' joules sum to the ledger's {@code generated}, the reserved
 * slices sum to its {@code reserved}, and a terminal state holds no pending or reserved work.
 *
 * @param id the identity
 * @param a A's handle as last bound (epochs only ever rise)
 * @param b B's handle, empty for terrain
 * @param state the state
 * @param held the state to resume after a deferral ({@code state} itself when not deferred)
 * @param patches the contact anchors, in deterministic order, at most {@link #MAX_PATCHES}
 * @param first the first fact's step
 * @param last the latest contact fact's step
 * @param watermark the latest step applied; a fact at or before it is a duplicate
 * @param apart consecutive physics steps the anchors have been seen apart
 * @param separated whether the bodies have separated (closing waits only on the work)
 * @param armed whether the episode may still admit an impact pulse (only before its first)
 * @param pulses impact pulses admitted
 * @param continuing validated witnesses that arrived while the episode was disarmed: never new work
 * @param entries the ledger's entries, at most {@link #MAX_ENTRIES}
 * @param slices outstanding and recently settled slices, at most {@link #MAX_SLICES}
 * @param nextSlice the next slice sequence; every acknowledgment below it that is not outstanding is a duplicate
 * @param ledger the joule ledger
 * @param sequence the transition sequence, monotonic
 * @param history the latest transitions, at most {@link #MAX_HISTORY}
 * @param openedTick the simulation tick the episode opened
 * @param progressTick the simulation tick of the latest admission, reservation or settlement
 * @param dormantSince the simulation tick a participant became nonresident, or {@code -1}
 * @param progress pending normal load after the most recent settlement
 * @param authorization how the episode was classified when it opened (Issue #664, B6); never reclassified
 */
public record EpisodeRecord(EpisodeId id, ShipHandle a, Optional<ShipHandle> b, EpisodeState state,
        EpisodeState held, List<Patch> patches, Mark first, Mark last, Mark watermark, int apart, boolean separated,
        boolean armed, long pulses, long continuing, List<Entry> entries, List<Slice> slices, long nextSlice,
        WorkLedger ledger, long sequence, List<Transition> history, long openedTick, long progressTick,
        long dormantSince, ContactAuthorization authorization, Optional<CrushProgress> progress) {

    public EpisodeRecord(EpisodeId id, ShipHandle a, Optional<ShipHandle> b, EpisodeState state,
            EpisodeState held, List<Patch> patches, Mark first, Mark last, Mark watermark, int apart, boolean separated,
            boolean armed, long pulses, long continuing, List<Entry> entries, List<Slice> slices, long nextSlice,
            WorkLedger ledger, long sequence, List<Transition> history, long openedTick, long progressTick,
            long dormantSince, ContactAuthorization authorization) {
        this(id, a, b, state, held, patches, first, last, watermark, apart, separated, armed, pulses, continuing,
                entries, slices, nextSlice, ledger, sequence, history, openedTick, progressTick, dormantSince,
                authorization, Optional.empty());
    }

    /** An episode classified as an ordinary impact ({@link ContactAuthorization#LEGACY}). */
    public EpisodeRecord(EpisodeId id, ShipHandle a, Optional<ShipHandle> b, EpisodeState state,
            EpisodeState held, List<Patch> patches, Mark first, Mark last, Mark watermark, int apart,
            boolean separated, boolean armed, long pulses, long continuing, List<Entry> entries, List<Slice> slices,
            long nextSlice, WorkLedger ledger, long sequence, List<Transition> history, long openedTick,
            long progressTick, long dormantSince) {
        this(id, a, b, state, held, patches, first, last, watermark, apart, separated, armed, pulses, continuing,
                entries, slices, nextSlice, ledger, sequence, history, openedTick, progressTick, dormantSince,
                ContactAuthorization.LEGACY);
    }

    /** The same reservation with the queue advanced by the sides the durable journal proves. */
    public EpisodeRecord withProgress(CrushProgress next) {
        return new EpisodeRecord(id, a, b, state, held, patches, first, last, watermark, apart, separated, armed,
                pulses, continuing, entries, slices, nextSlice, ledger, sequence, history, openedTick, progressTick,
                dormantSince, authorization, Optional.of(next));
    }

    /** The most contact anchors one episode keeps. */
    public static final int MAX_PATCHES = 8;
    /** The most ledger entries one episode keeps. */
    public static final int MAX_ENTRIES = 8;
    /** The most slices one episode keeps. */
    public static final int MAX_SLICES = 16;
    /** The most transitions one episode remembers. */
    public static final int MAX_HISTORY = 16;

    /** A physics step, scoped to the boot generation that numbered it. */
    public record Mark(long generation, long callback) implements Comparable<Mark> {
        /** Before every step. */
        public static final Mark NONE = new Mark(0, 0);

        public Mark {
            if (generation < 0 || callback < 0) {
                throw new IllegalArgumentException("negative step mark");
            }
        }

        @Override
        public int compareTo(Mark other) {
            int byGeneration = Long.compare(generation, other.generation);
            return byGeneration != 0 ? byGeneration : Long.compare(callback, other.callback);
        }

        /** @param other another mark @return whether this one is strictly later */
        public boolean after(Mark other) {
            return compareTo(other) > 0;
        }
    }

    /**
     * One contact anchor: where on A, and on B or the world, the bodies touched, and the normal from B to A then.
     * Separation is judged from these: the anchors moved apart along the normal.
     *
     * @param cellA A's ship-local cell
     * @param pointA the contact point on A's model axes
     * @param cellB B's ship-local cell, or the terrain cell
     * @param pointB the contact point on B's model axes, empty for terrain
     * @param world the contact point in the world at first contact
     * @param normal the unit normal from B toward A at first contact
     */
    public record Patch(BlockCell cellA, ModelPoint pointA, BlockCell cellB, Optional<ModelPoint> pointB,
            WorldPoint world, WorldVector normal) {
        public Patch {
            Objects.requireNonNull(cellA, "cellA");
            Objects.requireNonNull(pointA, "pointA");
            Objects.requireNonNull(cellB, "cellB");
            Objects.requireNonNull(pointB, "pointB");
            Objects.requireNonNull(world, "world");
            Objects.requireNonNull(normal, "normal");
            if (!finite(pointA.x(), pointA.y(), pointA.z()) || !finite(world.x(), world.y(), world.z())
                    || pointB.isPresent() && !finite(pointB.get().x(), pointB.get().y(), pointB.get().z())
                    || Math.abs(normal.length() - 1) > 1.0e-6) {
                throw new IllegalArgumentException("invalid contact anchor");
            }
        }
    }

    /** What a ledger entry is. {@code SLIDE} is C9 #676's, reserved now so its schema needs no change. */
    public enum EntryType { IMPACT, SLIDE }

    /**
     * One admission of work. Its amount is fixed when it is admitted and never recalculated (B8 #666's hook).
     *
     * @param type the kind of work
     * @param pulse the pulse's number in the episode, from one
     * @param source the step of the witness that justified it
     * @param joules the joules authorized by the contact mathematics (A3)
     * @param capped of those, the joules the episode cap released
     * @param basis the A3 ledger's basis
     * @param patches how many simultaneous patches the step had
     */
    public record Entry(EntryType type, long pulse, Mark source, long joules, long capped, ContactTrace.Basis basis,
            int patches) {
        public Entry {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(basis, "basis");
            if (pulse <= 0 || joules < 0 || capped < 0 || capped > joules || patches <= 0) {
                throw new IllegalArgumentException("invalid ledger entry");
            }
        }
    }

    /** Where a slice is. */
    public enum SliceState { RESERVED, COMMITTED, ROLLED_BACK, REFUSED }

    /**
     * A slice of pending work reserved for one P8 commit of both participants, and what became of it. Both targets
     * share one sequence: C1's coordinator settles a pair with one acknowledgment (ADR-0169).
     *
     * @param sequence the slice's number in the episode, from one
     * @param toA joules reserved for A
     * @param toB joules reserved for B (the world's blocks for terrain)
     * @param state where it is
     * @param consumedA joules A's commit consumed
     * @param consumedB joules B's commit consumed
     * @param refused joules a protection refused
     * @param euA EU A's commit was granted
     * @param euB EU B's commit was granted
     * @param calibrationVersion the {@code calibration.version} that converted them, {@code 0} for none
     * @param tick the simulation tick of the reservation
     */
    public record Slice(long sequence, long toA, long toB, SliceState state, long consumedA, long consumedB,
            long refused, long euA, long euB, int calibrationVersion, long tick) {
        public Slice {
            Objects.requireNonNull(state, "state");
            if (sequence <= 0 || toA < 0 || toB < 0 || consumedA < 0 || consumedB < 0 || refused < 0 || euA < 0
                    || euB < 0 || calibrationVersion < 0 || consumedA > toA || consumedB > toB
                    || refused > toA - consumedA + toB - consumedB
                    || state == SliceState.RESERVED && (consumedA != 0 || consumedB != 0 || refused != 0)) {
                throw new IllegalArgumentException("invalid slice");
            }
        }

        /** @return the joules reserved */
        public long reserved() {
            return toA + toB;
        }
    }

    /**
     * One transition, with its exactly-once sequence.
     *
     * @param sequence the episode's transition number, from one
     * @param from the state before
     * @param to the state after
     * @param reason why
     * @param tick the simulation tick
     * @param at the step, {@link Mark#NONE} when no physics step caused it
     */
    public record Transition(long sequence, EpisodeState from, EpisodeState to, EpisodeReason reason, long tick,
            Mark at) {
        public Transition {
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(to, "to");
            Objects.requireNonNull(reason, "reason");
            Objects.requireNonNull(at, "at");
            if (sequence <= 0) {
                throw new IllegalArgumentException("transition sequence must be positive");
            }
        }
    }

    public EpisodeRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(a, "a");
        Objects.requireNonNull(b, "b");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(held, "held");
        Objects.requireNonNull(first, "first");
        Objects.requireNonNull(last, "last");
        Objects.requireNonNull(watermark, "watermark");
        Objects.requireNonNull(ledger, "ledger");
        if (progress.isPresent()) {
            var saved = progress.get();
            if (saved.b().isPresent() && b.isEmpty() || saved.allowance() > ledger.generated()) {
                throw new IllegalArgumentException("crush checkpoint does not belong to episode");
            }
            for (var side : List.of(saved.a(), saved.b())) {
                if (side.isPresent() && side.get().ordinal() >= patches.size()) {
                    throw new IllegalArgumentException("unknown crush anchor");
                }
            }
        }
        Objects.requireNonNull(authorization, "authorization");
        patches = List.copyOf(patches);
        entries = List.copyOf(entries);
        slices = List.copyOf(slices);
        history = List.copyOf(history);
        if (!a.ship().equals(id.a()) || !b.map(ShipHandle::ship).equals(id.b())) {
            throw new IllegalArgumentException("episode handles do not match its identity");
        }
        if (patches.isEmpty() || patches.size() > MAX_PATCHES || entries.size() > MAX_ENTRIES
                || slices.size() > MAX_SLICES || history.size() > MAX_HISTORY) {
            throw new IllegalArgumentException("episode exceeds its bounds");
        }
        if (apart < 0 || pulses < 0 || continuing < 0 || nextSlice <= 0 || sequence < 0 || openedTick < 0
                || progressTick < openedTick || dormantSince < -1) {
            throw new IllegalArgumentException("invalid episode counters");
        }
        if (state == EpisodeState.DEFERRED ? held == EpisodeState.DEFERRED || held.terminal() : held != state) {
            throw new IllegalArgumentException("deferral does not name what it holds");
        }
        if (first.after(last) || last.after(watermark)) {
            throw new IllegalArgumentException("episode steps out of order");
        }
        long generated = 0;
        for (Entry entry : entries) {
            generated = Math.addExact(generated, entry.joules());
        }
        long reserved = 0;
        long previousSlice = 0;
        for (Slice slice : slices) {
            if (slice.sequence() <= previousSlice || slice.sequence() >= nextSlice) {
                throw new IllegalArgumentException("slices out of order");
            }
            previousSlice = slice.sequence();
            if (slice.state() == SliceState.RESERVED) {
                reserved = Math.addExact(reserved, slice.reserved());
            }
        }
        if (generated != ledger.generated() || reserved != ledger.reserved()) {
            throw new IllegalArgumentException("entries or slices disagree with the ledger");
        }
        if (authorization.kind().soft() && (ledger.generated() != 0 || pulses != 0)) {
            throw new IllegalArgumentException("an authorized soft contact admits no impact work");
        }
        if (state.terminal() && ledger.pending() != 0) {
            throw new IllegalArgumentException("a terminal episode holds pending work");
        }
        if (state == EpisodeState.CLOSED && ledger.reserved() != 0) {
            throw new IllegalArgumentException("a closed episode holds reserved work");
        }
    }

    /** @return whether a slice is reserved and not yet settled */
    public boolean awaitingSettlement() {
        return ledger.reserved() > 0;
    }

    private static boolean finite(double x, double y, double z) {
        return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z);
    }
}
