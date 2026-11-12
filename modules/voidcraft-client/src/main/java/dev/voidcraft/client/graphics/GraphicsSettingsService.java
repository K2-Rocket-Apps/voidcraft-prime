package dev.voidcraft.client.graphics;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** A published snapshot and a coalescing, ordered background writer for one client profile. */
public final class GraphicsSettingsService implements AutoCloseable {
    private final Path path;
    private final Consumer<IOException> onFailure;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "voidcraft-graphics-settings");
        thread.setDaemon(true);
        return thread;
    });
    private volatile GraphicsSettings current;
    private volatile IOException lastFailure;
    private GraphicsSettings pending;
    private boolean writing;
    private boolean closed;

    public GraphicsSettingsService(Path path, Consumer<IOException> onFailure) {
        this.path = Objects.requireNonNull(path);
        this.onFailure = Objects.requireNonNull(onFailure);
        current = GraphicsSettings.load(path);
        try {
            if (GraphicsSettings.isNewerVersion(path)) {
                lastFailure = new IOException("newer graphics settings cannot be overwritten");
            }
        } catch (IOException failure) {
            lastFailure = failure;
        }
    }

    public GraphicsSettings get() { return current; }

    public java.util.Optional<IOException> lastFailure() { return java.util.Optional.ofNullable(lastFailure); }

    public synchronized boolean isSaving() { return writing; }

    public synchronized void set(GraphicsSettings updated) {
        if (closed) {
            throw new IllegalStateException("graphics settings service is closed");
        }
        current = Objects.requireNonNull(updated);
        pending = updated;
        if (!writing) {
            writing = true;
            writer.execute(this::drain);
        }
    }

    private void drain() {
        while (true) {
            GraphicsSettings next;
            synchronized (this) {
                next = pending;
                pending = null;
                if (next == null) {
                    writing = false;
                    return;
                }
            }
            try {
                next.save(path);
                lastFailure = null;
            } catch (IOException failure) {
                lastFailure = failure;
                onFailure.accept(failure);
            }
        }
    }

    @Override
    public void close() throws IOException {
        synchronized (this) {
            closed = true;
            writer.shutdown();
        }
        try {
            if (!writer.awaitTermination(5, TimeUnit.SECONDS)) {
                throw new IOException("graphics settings did not finish saving before shutdown");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while saving graphics settings", interrupted);
        }
    }
}
