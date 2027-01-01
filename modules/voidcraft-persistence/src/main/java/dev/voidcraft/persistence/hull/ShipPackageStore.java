package dev.voidcraft.persistence.hull;

import dev.voidcraft.model.hull.ShipId;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** A single writer per world. The tick thread hands off immutable captures and never waits on file IO. */
public final class ShipPackageStore implements AutoCloseable {

    private static final int BATCH = 16;
    private static final long RETRY = TimeUnit.SECONDS.toNanos(1);
    private static final long NO_PROGRESS = TimeUnit.SECONDS.toNanos(10);

    @FunctionalInterface
    interface Sink {
        Map<ShipHeader, IOException> write(List<ShipPackage> batch);
    }

    private static final class Pending {
        ShipPackage latest;
        boolean warned;
        long retryAt;

        Pending(ShipPackage ship) {
            latest = ship;
        }

        long delay(long now) {
            return warned ? Math.max(0, retryAt - now) : 0;
        }
    }

    private final Map<ShipId, Pending> pending = new LinkedHashMap<>();
    private final Sink sink;
    private final LongSupplier clock;
    private final Consumer<String> log;
    private Thread worker;
    private boolean stopping;
    private RuntimeException failure;
    private boolean expired;
    private long lastProgress;

    ShipPackageStore(Sink sink, LongSupplier clock, Consumer<String> log) {
        this.sink = Objects.requireNonNull(sink);
        this.clock = Objects.requireNonNull(clock);
        this.log = Objects.requireNonNull(log);
    }

    public static ShipPackageStore start(FileShipPackages files, Consumer<String> log) {
        var store = new ShipPackageStore(files::writeBatch, System::nanoTime, log);
        store.startWriter();
        return store;
    }

    synchronized void startWriter() {
        if (worker != null || stopping) {
            throw new IllegalStateException("ship package writer already started or stopped");
        }
        worker = new Thread(this::run, "Voidcraft ship packages");
        worker.setDaemon(true);
        worker.start();
    }

    /** Replacing a waiting snapshot retains its retry deadline, even if the ship changes every tick. */
    public synchronized void submit(ShipPackage ship) {
        if (stopping) {
            throw new IllegalStateException("ship package writer is stopping", failure);
        }
        var header = ship.header();
        var entry = pending.get(header.id());
        if (entry == null) {
            pending.put(header.id(), new Pending(ship));
        } else {
            var previous = entry.latest.header();
            if (entry.latest == ship) {
                return;
            }
            if (header.owner() < previous.owner() || header.save() < previous.save()
                    || header.owner() == previous.owner() && header.save() == previous.save()
                    || !header.key().equals(previous.key()) || header.number() != previous.number()
                    || !header.transfer().equals(previous.transfer())) {
                throw new IllegalArgumentException("conflicting pending ship save " + header.id());
            }
            entry.latest = ship;
        }
        notifyAll();
    }

    public synchronized boolean dirty(ShipId id) {
        return pending.containsKey(id);
    }

    private synchronized List<ShipPackage> ready() {
        long now = clock.getAsLong();
        var batch = new ArrayList<ShipPackage>(BATCH);
        for (var entry : pending.values()) {
            if (entry.delay(now) == 0) {
                batch.add(entry.latest);
                if (batch.size() == BATCH) {
                    break;
                }
            }
        }
        return batch;
    }

    // Only the writer calls this. No lock is held while forcing the files or the directory.
    void writeReady() {
        var batch = ready();
        if (batch.isEmpty()) {
            return;
        }
        var failed = sink.write(batch);
        var messages = new ArrayList<String>();
        synchronized (this) {
            if (expired) {
                return;
            }
            long now = clock.getAsLong();
            for (var ship : batch) {
                var header = ship.header();
                var entry = pending.remove(header.id());
                var error = failed.get(header);
                if (error != null) {
                    if (!entry.warned) {
                        messages.add("Will retry saving " + header.name() + " (" + header.id() + "): " + error);
                    }
                    entry.warned = true;
                    entry.retryAt = now + RETRY;
                } else {
                    lastProgress = now;
                    if (entry.latest == ship) {
                        continue;
                    }
                    entry.warned = false;
                }
                // New captures and retries go behind other ready ships.
                pending.put(header.id(), entry);
            }
        }
        messages.forEach(log);
    }

    synchronized void beginStop() {
        if (!stopping) {
            stopping = true;
            lastProgress = clock.getAsLong();
            notifyAll();
        }
    }

    synchronized boolean finished() {
        if (stopping && !pending.isEmpty() && !expired && clock.getAsLong() - lastProgress >= NO_PROGRESS) {
            expired = true;
            log.accept("No ship file finished in 10 seconds. Leaving " + pending.size() + " ship(s) unsaved.");
        }
        return stopping && (pending.isEmpty() || expired);
    }

    private synchronized boolean awaitWork() throws InterruptedException {
        while (!finished()) {
            long now = clock.getAsLong();
            long delay = stopping ? NO_PROGRESS - (now - lastProgress) : Long.MAX_VALUE;
            for (var entry : pending.values()) {
                delay = Math.min(delay, entry.delay(now));
                if (delay == 0) {
                    return true;
                }
            }
            if (delay > 0) {
                TimeUnit.NANOSECONDS.timedWait(this, delay);
            }
        }
        return false;
    }

    private void run() {
        while (true) {
            try {
                if (!awaitWork()) {
                    return;
                }
            } catch (InterruptedException interrupted) {
                beginStop();
                continue;
            }
            try {
                writeReady();
            } catch (RuntimeException unexpected) {
                synchronized (this) {
                    stopping = true;
                    failure = unexpected;
                }
                log.accept("Ship package writer stopped unexpectedly: " + unexpected);
                return;
            }
        }
    }

    /** The caller watches progress independently. An IO stall can block the writer's own timer. */
    @Override
    public void close() {
        beginStop();
        if (worker == Thread.currentThread()) {
            throw new IllegalStateException("a ship writer cannot join itself");
        }
        boolean interrupted = false;
        try {
            while (worker != null && worker.isAlive()) {
                long left;
                boolean stalled;
                synchronized (this) {
                    finished();
                    stalled = expired;
                    left = NO_PROGRESS - (clock.getAsLong() - lastProgress);
                }
                try {
                    if (stalled) {
                        worker.interrupt();
                        worker.join(1000);
                        if (worker.isAlive()) {
                            throw new IllegalStateException("ship writer still in IO, keep the world locked");
                        }
                    } else if (left > 0) {
                        TimeUnit.NANOSECONDS.timedJoin(worker, left);
                    } else {
                        // The final batch has already drained. Only the thread exit remains.
                        worker.join(1000);
                    }
                } catch (InterruptedException interruption) {
                    interrupted = true;
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        if (failure != null) {
            throw new IllegalStateException("ship package writer failed", failure);
        }
    }
}
