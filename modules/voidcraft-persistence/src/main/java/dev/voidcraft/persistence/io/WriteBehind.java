package dev.voidcraft.persistence.io;

import dev.voidcraft.model.ship.ShipKey;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * One ship-keyed store's writes, made on a thread of its own (chasestage, 2026-12-30). In the owner's playtest the
 * server thread waited 854 ms in {@code FileShieldStore}'s {@code force} at the end of one tick, and 65 to 98 ms in
 * {@code FileReactorStore}'s three times while ships were built: a forced write waits for the disk, and on a machine
 * at 100 % it waits for whatever else the disk is doing. {@code FileWarpStore} already wrote from its own thread; this
 * is the same, for every store saved from P10 each tick.
 *
 * <p><b>Order.</b> Per ship, the last write wins: a save or delete not yet written is replaced by the next, never
 * queued behind it; one being written is followed by the newest. Ships are independent files, so their order to one
 * another is not kept. The file discipline is the store's own (a temporary file forced and moved over the last), so a
 * crash leaves the previous file whole; what a crash loses is what was not yet written, as with {@code FileWarpStore}.
 *
 * <p><b>Reads.</b> {@link #pending} and {@link #pendingAll} answer what is waiting, so a store's own reads see its last
 * write before it is on disk.
 *
 * <p><b>Failures.</b> A write that fails is kept, told, and tried again after 1 s, then 2, 4 and so on to 30 s, the
 * newest state each time; it is told again once it is written. {@link #flush} tries every one at once.
 *
 * <p><b>Flush.</b> At every world save and when the server stops ({@link #flush}, {@link #close}). After {@link #close}
 * every write is made where it is asked for, as before.
 *
 * @param <S> what one ship's file holds; immutable, since it is written on another thread
 */
public final class WriteBehind<S> implements AutoCloseable {

    /** What actually writes: the store underneath. */
    public interface Target<S> {
        /**
         * @param ship whose file
         * @param state what it holds
         */
        void save(ShipKey ship, S state);

        /** @param ship whose file is removed */
        void delete(ShipKey ship);
    }

    /** The first wait before a failed write is tried again. */
    static final long RETRY_MILLIS = 1_000;
    /** The longest wait between tries. */
    static final long MAX_RETRY_MILLIS = 30_000;

    /** One write waiting: a state, or a delete. Compared by identity, so a newer equal write is never lost. */
    private static final class Entry<S> {
        final Optional<S> state;

        Entry(Optional<S> state) {
            this.state = state;
        }
    }

    private final String name;
    private final Target<S> target;
    private final Consumer<String> told;
    private final long retryMillis;
    private final ScheduledExecutorService writer;
    private final ConcurrentHashMap<ShipKey, Entry<S>> pending = new ConcurrentHashMap<>();
    private final Set<ShipKey> scheduled = ConcurrentHashMap.newKeySet();
    /** The ships whose last write failed, and the wait before their next try; the writer thread's own. */
    private final Map<ShipKey, Long> failing = new ConcurrentHashMap<>();
    private final Map<ShipKey, Integer> tries = new HashMap<>();
    private volatile boolean closed;

    /**
     * @param name the writer thread's name
     * @param target the store underneath
     * @param told where a failed write, and its recovery, are told: the log
     */
    public WriteBehind(String name, Target<S> target, Consumer<String> told) {
        this(name, target, told, RETRY_MILLIS);
    }

    WriteBehind(String name, Target<S> target, Consumer<String> told, long retryMillis) {
        this.name = Objects.requireNonNull(name, "name");
        this.target = Objects.requireNonNull(target, "target");
        this.told = Objects.requireNonNull(told, "told");
        this.retryMillis = retryMillis;
        this.writer = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, name);
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * @param ship whose file
     * @param state what it is to hold
     */
    public void save(ShipKey ship, S state) {
        put(ship, Optional.of(Objects.requireNonNull(state, "state")));
    }

    /** @param ship whose file is to be removed */
    public void delete(ShipKey ship) {
        put(ship, Optional.empty());
    }

    private void put(ShipKey ship, Optional<S> state) {
        Objects.requireNonNull(ship, "ship");
        if (closed) {
            write(ship, state);
            return;
        }
        pending.put(ship, new Entry<>(state));
        schedule(ship, 0);
    }

    /**
     * @param ship a ship
     * @return what is waiting to be written for her: a state, or empty for a delete; empty when nothing waits
     */
    public Optional<Optional<S>> pending(ShipKey ship) {
        Entry<S> entry = pending.get(Objects.requireNonNull(ship, "ship"));
        return entry == null ? Optional.empty() : Optional.of(entry.state);
    }

    /** @return every ship with a write waiting, and what it is */
    public Map<ShipKey, Optional<S>> pendingAll() {
        Map<ShipKey, Optional<S>> all = new HashMap<>();
        pending.forEach((ship, entry) -> all.put(ship, entry.state));
        return Map.copyOf(all);
    }

    /**
     * A store's read of one ship, as it will be once everything waiting is written.
     *
     * @param ship the ship
     * @param stored what the file holds now
     * @return her newest state
     */
    public Optional<S> read(ShipKey ship, java.util.function.Supplier<Optional<S>> stored) {
        Optional<Optional<S>> waiting = pending(ship);
        return waiting.isPresent() ? waiting.get() : stored.get();
    }

    /**
     * A store's read of every ship, as it will be once everything waiting is written.
     *
     * @param stored what the files hold now
     * @param shipOf whose each one is
     * @return the newest state of every ship that has one
     */
    public java.util.List<S> readAll(java.util.List<S> stored, java.util.function.Function<S, ShipKey> shipOf) {
        Map<ShipKey, S> all = new java.util.LinkedHashMap<>();
        for (S state : stored) {
            all.put(shipOf.apply(state), state);
        }
        pending.forEach((ship, entry) -> {
            if (entry.state.isPresent()) {
                all.put(ship, entry.state.get());
            } else {
                all.remove(ship);
            }
        });
        return java.util.List.copyOf(all.values());
    }

    /** @return how many ships' last write failed and waits to be tried again */
    public int failing() {
        return failing.size();
    }

    private void schedule(ShipKey ship, long delayMillis) {
        if (!scheduled.add(ship)) {
            return;
        }
        try {
            if (delayMillis <= 0) {
                writer.execute(() -> drain(ship));
            } else {
                writer.schedule(() -> drain(ship), delayMillis, TimeUnit.MILLISECONDS);
            }
        } catch (RejectedExecutionException stopped) {
            scheduled.remove(ship);
        }
    }

    /** On the writer: the newest write of one ship. */
    private void drain(ShipKey ship) {
        scheduled.remove(ship);
        Entry<S> entry = pending.get(ship);
        if (entry != null && !attempt(ship, entry)) {
            schedule(ship, failing.get(ship));
        }
    }

    /** On the writer (or the closing thread once it has stopped): one try, told when it fails or recovers. */
    private boolean attempt(ShipKey ship, Entry<S> entry) {
        try {
            write(ship, entry.state);
        } catch (RuntimeException failed) {
            int tried = tries.merge(ship, 1, Integer::sum);
            long wait = failing.containsKey(ship) ? Math.min(MAX_RETRY_MILLIS, failing.get(ship) * 2) : retryMillis;
            failing.put(ship, wait);
            told.accept(name + ": writing " + ship + " failed (" + failed.getMessage() + ", try " + tried
                    + "); her newest state is kept and tried again in " + wait + " ms");
            return false;
        }
        pending.remove(ship, entry);
        Integer tried = tries.remove(ship);
        if (failing.remove(ship) != null) {
            told.accept(name + ": " + ship + " written after " + tried + " failed tries");
        }
        return true;
    }

    private void write(ShipKey ship, Optional<S> state) {
        if (state.isPresent()) {
            target.save(ship, state.get());
        } else {
            target.delete(ship);
        }
    }

    /**
     * Writes everything waiting, failed writes tried again at once, and waits for it.
     *
     * @param timeoutMillis the longest it waits
     * @return whether nothing is left to write
     */
    public boolean flush(long timeoutMillis) {
        Runnable all = () -> {
            for (ShipKey ship : pending.keySet()) {
                Entry<S> entry = pending.get(ship);
                if (entry != null && !attempt(ship, entry) && !closed) {
                    schedule(ship, failing.get(ship));
                }
            }
        };
        Future<?> done;
        try {
            done = writer.submit(all);
        } catch (RejectedExecutionException stopped) {
            all.run();
            return pending.isEmpty();
        }
        try {
            done.get(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException notDone) {
            told.accept(name + ": a flush did not finish in " + timeoutMillis + " ms (" + notDone + ")");
        }
        return pending.isEmpty();
    }

    /** Writes what is waiting, then stops the writer; later writes are made where they are asked for. */
    @Override
    public void close() {
        flush(10_000);
        closed = true;
        writer.shutdownNow();
        try {
            writer.awaitTermination(10, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        // Anything the writer did not get to is tried once more here; a failure is told, as on the writer.
        for (ShipKey ship : pending.keySet()) {
            Entry<S> entry = pending.get(ship);
            if (entry != null) {
                attempt(ship, entry);
            }
        }
    }
}
