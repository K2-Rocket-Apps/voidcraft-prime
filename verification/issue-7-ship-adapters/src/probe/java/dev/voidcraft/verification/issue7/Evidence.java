package dev.voidcraft.verification.issue7;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Append-only JSONL evidence sink shared by the server and client halves of the
 * Issue #7 probe.
 *
 * <p>One line per observation, flushed as it is written. A run that is killed —
 * which is exactly what the reconnect and restart phases do on purpose — still
 * leaves every line it had already produced. A record longer than the writer's
 * 8 KiB buffer could in principle tear at that boundary; the longest line any
 * committed run has produced is about 1.8 KiB, so in practice a killed process
 * leaves whole lines, and the checker reports any that are not.</p>
 *
 * <p>Records are written from the server thread, the client thread, and the
 * Valkyrien Skies physics thread, so every write is serialised on one monitor.
 * Nothing here touches a Minecraft object; a physics-thread caller hands over an
 * already-materialised map.</p>
 */
public final class Evidence {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft-issue7-conformance");

    /** Identifies which process produced a record: {@code server}, {@code clientA}, {@code clientB}. */
    private static final String SOURCE = System.getProperty("voidcraft.conformance.source", "unknown");

    private static final Object LOCK = new Object();
    private static final AtomicLong SEQUENCE = new AtomicLong();
    private static final AtomicLong WRITE_FAILURES = new AtomicLong();

    private static final Path FILE = resolveFile();

    private static Writer writer;

    private Evidence() {
    }

    /** Must only be called while holding {@link #LOCK}. */
    private static Writer openWriter() throws IOException {
        if (writer == null) {
            if (FILE.getParent() != null) {
                Files.createDirectories(FILE.getParent());
            }
            writer = Files.newBufferedWriter(FILE, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
        }
        return writer;
    }

    private static Path resolveFile() {
        String directory = System.getProperty("voidcraft.conformance.evidenceDir", "");
        Path base = directory.isEmpty() ? Path.of(".") : Path.of(directory);
        return base.toAbsolutePath().normalize().resolve("evidence-" + SOURCE + ".jsonl");
    }

    public static String source() {
        return SOURCE;
    }

    public static Path file() {
        return FILE;
    }

    public static long writeFailures() {
        return WRITE_FAILURES.get();
    }

    /** Convenience for a record with no fields beyond the envelope. */
    public static void record(String event) {
        record(event, new LinkedHashMap<>());
    }

    /**
     * Writes one evidence record.
     *
     * <p>The envelope — sequence, wall clock, source, thread — is added here so
     * that no call site can forget the fields the checker joins on. The thread
     * name is part of the envelope rather than an optional extra because half of
     * what this harness exists to prove is which thread observed what.</p>
     */
    public static void record(String event, Map<String, Object> fields) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("seq", SEQUENCE.incrementAndGet());
        envelope.put("epochMs", System.currentTimeMillis());
        envelope.put("source", SOURCE);
        envelope.put("event", event);
        envelope.put("thread", Thread.currentThread().getName());
        envelope.putAll(fields);

        String line = Json.encode(envelope);
        synchronized (LOCK) {
            try {
                Writer writer = openWriter();
                writer.write(line);
                writer.write("\n");
                // Flushed per record on purpose: the reconnect and restart phases
                // kill these processes, and a buffered tail would be evidence the
                // experiment produced and then threw away.
                writer.flush();
            } catch (IOException failure) {
                // Losing evidence silently would turn a failed experiment into a
                // passing one, so the count is published in the run's final
                // record and the checker rejects any run with a non-zero count.
                WRITE_FAILURES.incrementAndGet();
                LOGGER.error("Issue #7 probe could not append evidence to {}", FILE, failure);
            }
        }
    }

    /** Builds a mutable field map from alternating key/value pairs. */
    public static Map<String, Object> fields(Object... keysAndValues) {
        if (keysAndValues.length % 2 != 0) {
            throw new IllegalArgumentException("fields() requires alternating keys and values");
        }
        Map<String, Object> map = new LinkedHashMap<>();
        for (int index = 0; index < keysAndValues.length; index += 2) {
            map.put(String.valueOf(keysAndValues[index]), keysAndValues[index + 1]);
        }
        return map;
    }

    /** Materialises a JOML-style three-component vector into a plain list. */
    public static List<Object> vector(double x, double y, double z) {
        List<Object> values = new ArrayList<>(3);
        values.add(x);
        values.add(y);
        values.add(z);
        return values;
    }
}
