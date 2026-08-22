package dev.voidcraft.verification.issue25;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Append-only JSONL evidence sink shared by the server and client halves of the Issue #25 probe,
 * copied from Issue #8's {@code Evidence} with the property namespace changed. One line per
 * observation, flushed as written, so a run killed mid-scenario (the disconnect/reconnect phase
 * kills a client on purpose) still leaves every line already produced.
 */
public final class Evidence {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft-issue25-weapon-combat");

    /** Identifies which process produced a record: {@code server}, {@code clientA}, {@code clientB}. */
    private static final String SOURCE = System.getProperty("voidcraft.weaponCombat.source", "unknown");

    private static final Object LOCK = new Object();
    private static final AtomicLong SEQUENCE = new AtomicLong();
    private static final AtomicLong WRITE_FAILURES = new AtomicLong();

    private static final Path FILE = resolveFile();

    private static Writer writer;

    private Evidence() {
    }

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
        String directory = System.getProperty("voidcraft.weaponCombat.evidenceDir", "");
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

    public static void record(String event) {
        record(event, new LinkedHashMap<>());
    }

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
                writer.flush();
            } catch (IOException failure) {
                WRITE_FAILURES.incrementAndGet();
                LOGGER.error("Issue #25 probe could not append evidence to {}", FILE, failure);
            }
        }
    }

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
}
