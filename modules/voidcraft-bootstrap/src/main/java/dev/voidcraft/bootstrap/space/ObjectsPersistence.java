package dev.voidcraft.bootstrap.space;

import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.persistence.space.DebouncedWriter;
import dev.voidcraft.persistence.space.SpaceObjectsSnapshot;
import dev.voidcraft.persistence.space.SpaceObjectsStore;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Owns {@code space-objects.dat} for one server run (ADR-0109 D8): it reads the file once, decides whether the
 * file may be written at all, creates the pin on a new world, and hands every later snapshot to a
 * {@link DebouncedWriter}.
 *
 * <p><b>A file that cannot be used is never written.</b> A file that is corrupt, was written by a newer build,
 * or was written under another lattice is something to investigate, not something to replace with a fresh seed
 * that would silently re-place every object in the world. So when the load fails, {@link #usable} is false,
 * {@link #pin} says there is none, and {@link #submit} and {@link #flush} do nothing: the run's realized state
 * lives in memory only, and the file is exactly the bytes it was.
 *
 * <p>Thread ownership: the server game thread.
 */
public final class ObjectsPersistence implements AutoCloseable {

    /** How long without a change before the newest snapshot is written: provisional until slice 4 measures. */
    public static final long QUIET_MILLIS = 2_000L;

    /** The longest a changed snapshot waits however often the state keeps changing. */
    public static final long MAX_DELAY_MILLIS = 10_000L;

    /**
     * What reading the file found.
     *
     * @param usable whether the file may be written this run: it was read, or there was none
     * @param snapshot the file's contents, empty for a world with no file and when the file was not usable
     * @param reason why the file was not usable, empty when it was
     */
    public record Loaded(boolean usable, Optional<SpaceObjectsSnapshot> snapshot, String reason) {

        public Loaded {
            Objects.requireNonNull(snapshot, "snapshot");
            Objects.requireNonNull(reason, "reason");
        }
    }

    private final SpaceObjectsStore store;
    private final Loaded loaded;
    private final DebouncedWriter writer;

    /**
     * Read the file.
     *
     * @param store where {@code space-objects.dat} lives
     * @param layout the lattice this server runs, which the file must have been written under
     * @param quietMillis the writer's quiet interval
     * @param maxDelayMillis the writer's maximum delay
     * @param onFailure told of each failed write; it must not throw
     */
    public ObjectsPersistence(SpaceObjectsStore store, SectorLayout layout, long quietMillis, long maxDelayMillis,
            Consumer<RuntimeException> onFailure) {
        this.store = Objects.requireNonNull(store, "store");
        Objects.requireNonNull(layout, "layout");
        this.loaded = read(store, layout);
        this.writer = new DebouncedWriter(store::save, quietMillis, maxDelayMillis, onFailure);
    }

    private static Loaded read(SpaceObjectsStore store, SectorLayout layout) {
        try {
            Optional<SpaceObjectsSnapshot> found = store.load();
            if (found.isPresent()) {
                found.get().requireLayout(layout);
            }
            return new Loaded(true, found, "");
        } catch (RuntimeException failure) {
            return new Loaded(false, Optional.empty(),
                    failure.getClass().getSimpleName() + ": " + failure.getMessage());
        }
    }

    /** @return what reading the file found */
    public Loaded loaded() {
        return loaded;
    }

    /** @return whether the file may be written this run */
    public boolean usable() {
        return loaded.usable();
    }

    /**
     * The world's pin and object state: what the file held, or, for a world with no file, a new one that is
     * saved before this returns, so no object is ever placed under a pin that was not durable.
     *
     * @param creator makes the pin for a world that has none
     * @return the snapshot, or empty when the file is not usable
     */
    public Optional<SpaceObjectsSnapshot> pin(Supplier<SpaceObjectsSnapshot> creator) {
        Objects.requireNonNull(creator, "creator");
        if (!loaded.usable()) {
            return Optional.empty();
        }
        if (loaded.snapshot().isPresent()) {
            return loaded.snapshot();
        }
        SpaceObjectsSnapshot created = creator.get();
        store.save(created);
        return Optional.of(created);
    }

    /**
     * Hand over the newest state to be written soon; nothing when the file is not usable.
     *
     * @param snapshot the state, which must be immutable
     */
    public void submit(SpaceObjectsSnapshot snapshot) {
        if (loaded.usable()) {
            writer.submit(snapshot);
        }
    }

    /** Write what is pending now, on this thread. */
    public void flush() {
        if (loaded.usable()) {
            writer.flush();
        }
    }

    /** @return how many snapshots have been written this run */
    public long writes() {
        return writer.writes();
    }

    /** Flush and stop the writer. */
    @Override
    public void close() {
        // An unusable file never had anything submitted, so closing the writer writes nothing.
        writer.close();
    }
}
