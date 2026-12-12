package dev.voidcraft.bootstrap.collision;

import dev.voidcraft.persistence.io.FileReplace;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** Bounded off-thread JSONL output. Only a fully drained, complete run receives the final suffix. */
public final class CollisionReportWriter {
    private final ArrayBlockingQueue<String> queue = new ArrayBlockingQueue<>(8192);
    private final AtomicLong dropped = new AtomicLong();
    private final CompletableFuture<Path> result = new CompletableFuture<>();
    private volatile boolean closing;
    private int rows;

    public CollisionReportWriter(Path destination) throws IOException {
        Files.createDirectories(destination.getParent());
        if (Files.exists(destination) || Files.exists(Path.of(destination + ".partial"))) {
            throw new IOException("range report already exists: " + destination);
        }
        Thread writer = new Thread(() -> write(destination), "voidcraft-collision-report");
        writer.setDaemon(true);
        writer.start();
    }

    public void offer(String line) {
        if (closing || ++rows > 160000 || !queue.offer(line)) { dropped.incrementAndGet(); }
    }

    public long dropped() { return dropped.get(); }
    public CompletableFuture<Path> finish() { closing = true; return result; }

    private void write(Path destination) {
        Path partial = Path.of(destination + ".partial");
        try (BufferedWriter output = Files.newBufferedWriter(partial, StandardCharsets.UTF_8)) {
            long bytes = 0;
            while (!closing || !queue.isEmpty()) {
                String line = queue.poll(100, TimeUnit.MILLISECONDS);
                if (line == null) { continue; }
                bytes += line.getBytes(StandardCharsets.UTF_8).length + 1L;
                if (bytes > 128L * 1024 * 1024) { throw new IOException("range report byte limit exceeded"); }
                output.write(line);
                output.newLine();
            }
        } catch (IOException | InterruptedException failure) {
            if (failure instanceof InterruptedException) { Thread.currentThread().interrupt(); }
            result.completeExceptionally(failure);
            return;
        }
        try {
            if (dropped.get() != 0) { throw new IOException("range writer dropped " + dropped.get() + " rows"); }
            FileReplace.move(partial, destination, StandardCopyOption.ATOMIC_MOVE);
            result.complete(destination);
        } catch (IOException failure) { result.completeExceptionally(failure); }
    }
}
