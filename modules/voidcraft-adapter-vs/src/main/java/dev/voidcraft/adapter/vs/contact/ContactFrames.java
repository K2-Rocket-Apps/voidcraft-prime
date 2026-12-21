package dev.voidcraft.adapter.vs.contact;

import dev.voidcraft.adapter.vs.contact.ContactMaterial.Cell;
import dev.voidcraft.adapter.vs.contact.ShipContact.Geometry;
import dev.voidcraft.adapter.vs.contact.ShipContact.Lattice;
import dev.voidcraft.adapter.vs.contact.ShipContact.Residual;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * One survey, one physics writer, one server reader. Each dirty cell costs one
 * slot even if the server misses many steps. Coalescing is for presentation
 * only. The authoritative solver, edit receipts and work ledger are separate.
 */
public final class ContactFrames implements Consumer<Geometry> {
    public record Batch(long first, long last, Lattice left, Lattice right, List<Residual> changes) {
        public Batch {
            changes = List.copyOf(changes);
        }
    }

    private final IdentityHashMap<Cell, Integer> index = new IdentityHashMap<>();
    private final AtomicReference<Buffer> pending;
    private Buffer spare;
    private boolean resumed, sending;
    private long prior;
    private boolean started, deformed;
    private volatile boolean invalid, closed;

    private final EditWindow.Signal signal;

    public ContactFrames(List<Cell> survey) {
        this(survey, null);
    }

    /**
     * Optional coalescing wakeup for a server-side sender. Bind a presentation signal
     * independent of the edit window. Keep polling on ticks for pure motion and retries.
     */
    public ContactFrames(List<Cell> survey, EditWindow.Signal signal) {
        this.signal = signal;
        for (Cell cell : survey) {
            if (index.put(Objects.requireNonNull(cell), index.size()) != null)
                throw new IllegalArgumentException("repeated survey cell");
        }
        pending = new AtomicReference<>(new Buffer(index.size()));
        spare = new Buffer(index.size());
    }

    /** Physics thread only. Take ownership without waiting for the server's copy. */
    @Override
    public void accept(Geometry geometry) {
        if (invalid) return;
        if (closed) {
            invalid = true;
            return;
        }
        boolean wake = !started;
        var buffer = pending.getAndSet(null);
        try {
            if (started && (prior == Long.MAX_VALUE || geometry.step() != prior + 1)) {
                invalid = true;
                return;
            }
            var changes = geometry.changes();
            for (int i = 0; i < changes.size(); i++) {
                var change = changes.get(i);
                // First deformation and fresh openings matter during impact. Leave
                // long-running minor settling to the ordinary tick sender.
                wake |= !deformed || change.remaining() == 0;
                deformed = true;
                var slot = index.get(change.cell());
                if (slot == null) {
                    invalid = true;
                    return;
                }
                if (buffer.latest[slot] == null) buffer.dirty[buffer.count++] = slot;
                buffer.latest[slot] = change;
            }
            if (buffer.end == null) buffer.first = geometry.step();
            buffer.end = geometry;
            prior = geometry.step();
            started = true;
        } finally {
            pending.set(buffer);
        }
        // The reader must be able to acquire the buffer before it can be signalled.
        if (wake && signal != null) signal.publish();
    }

    /**
     * Server thread only. A concurrent writer can defer this poll. The buffer
     * is read only after swapping in an empty one, including for pose-only steps.
     */
    public Batch poll() {
        var buffer = pending.get();
        if (buffer == null || invalid || !pending.compareAndSet(buffer, spare)) return null;
        spare = buffer;
        var end = buffer.end;
        if (invalid || end == null) return null;
        var changes = new ArrayList<Residual>(buffer.count);
        for (int i = 0; i < buffer.count; i++) {
            int slot = buffer.dirty[i];
            changes.add(buffer.latest[slot]);
            buffer.latest[slot] = null;
        }
        buffer.end = null;
        buffer.count = 0;
        return new Batch(buffer.first, end.step(), end.left(), end.right(), changes);
    }

    /**
     * Server thread only, as an alternative to polling manually. The last
     * geometry change and release can share a single wake. Queue both on
     * the same ordered connection before returning. An interrupted stream
     * needs a fresh survey because the drained delta cannot be replayed.
     */
    public void sendNext(Consumer<Batch> send, Runnable resume) {
        if (resumed || sending || invalid) return;
        sending = true;
        try {
            var frame = poll();
            if (frame != null) send.accept(frame);
            if (finished()) {
                resume.run();
                resumed = true;
            }
        } catch (RuntimeException failure) {
            invalid = true;
            throw failure;
        } finally {
            sending = false;
        }
    }

    /** Physics writer only, after native collision has resumed for both ships. */
    public void finish() {
        if (closed) return;
        closed = true;
        if (!invalid && signal != null) signal.publish();
    }

    /**
     * Server reader only. Send the native-render handoff once this returns true.
     * Reading closed first observes all writer updates, including a final batch
     * published between an empty poll and this check.
     */
    public boolean finished() {
        return closed && !invalid && pending.get().end == null;
    }

    /** Discard this stream and resurvey before presenting another frame. */
    public boolean invalid() {
        return invalid;
    }

    private static final class Buffer {
        private final int[] dirty;
        private final Residual[] latest;
        private int count;
        private long first;
        private Geometry end;

        private Buffer(int cells) {
            dirty = new int[cells];
            latest = new Residual[cells];
        }
    }
}
