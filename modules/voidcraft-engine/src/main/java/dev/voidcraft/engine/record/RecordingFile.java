package dev.voidcraft.engine.record;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * A recording as a packed text file. Each line starts with its kind. Numbers with a fraction are written as Java writes
 * them in hexadecimal, so that reading back gives the same bits.
 */
public final class RecordingFile {

    static final int VERSION = 4;
    private static final String HEADER = "voidcraft-crash " + VERSION;
    private static final String MEMBERS = "voidcraft-crash 3";
    private static final String RANGES = "voidcraft-crash 2";
    private static final String LEGACY = "voidcraft-crash 1";

    private RecordingFile() {
    }

    public static void write(CrashRecording recording, Path file) throws IOException {
        try (BufferedWriter out = new BufferedWriter(new OutputStreamWriter(
                new GZIPOutputStream(Files.newOutputStream(file)), StandardCharsets.UTF_8))) {
            lines(recording, line -> {
                try {
                    out.write(line);
                    out.write('\n');
                } catch (IOException failed) {
                    throw new UncheckedIOException(failed);
                }
            });
        } catch (UncheckedIOException failed) {
            throw failed.getCause();
        }
    }

    public static CrashRecording read(Path file) throws IOException {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(file)), StandardCharsets.UTF_8))) {
            String header = in.readLine();
            if (header == null) {
                throw new IOException(file + " has no recording header");
            }
            int format = switch (header) {
                case LEGACY -> 1;
                case RANGES -> 2;
                case MEMBERS -> 3;
                case HEADER -> VERSION;
                default -> throw new IOException(file + " is not a crash recording this version can read");
            };
            String title = "";
            String table = "";
            int version = 0;
            List<RecordedRow> rows = new ArrayList<>();
            List<RecordedBody> bodies = new ArrayList<>();
            List<RecordedStep> steps = new ArrayList<>();
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                int space = line.indexOf(' ');
                RecordCodec.Reader value = new RecordCodec.Reader(line.substring(space + 1), format);
                switch (line.substring(0, space)) {
                    case "title" -> title = value.read(String.class);
                    case "table" -> {
                        table = value.read(String.class);
                        version = value.read(Integer.class);
                    }
                    case "row" -> rows.add(value.read(RecordedRow.class));
                    case "body" -> bodies.add(value.read(RecordedBody.class));
                    case "step" -> steps.add(value.read(RecordedStep.class));
                    default -> throw new IOException(file + " has a line this version cannot read: "
                            + line.substring(0, space));
                }
                value.finish();
            }
            return new CrashRecording(title, table, version, rows, bodies, steps);
        } catch (IllegalArgumentException | IllegalStateException | IndexOutOfBoundsException malformed) {
            throw new IOException(file + " contains a malformed recording", malformed);
        }
    }

    /**
     * A short sum of everything in a recording but its title. Two runs that gave the same bits have the same sum, and
     * two that differ in one bit have not.
     */
    public static String fingerprint(CrashRecording recording) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            lines(recording, line -> {
                if (!line.startsWith("title ")) {
                    digest.update(line.getBytes(StandardCharsets.UTF_8));
                    digest.update((byte) '\n');
                }
            });
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void lines(CrashRecording recording, Consumer<String> out) {
        out.accept(HEADER);
        out.accept("title " + RecordCodec.write(recording.title(), String.class));
        out.accept("table " + RecordCodec.write(recording.tableName(), String.class) + " " + recording.tableVersion());
        recording.rows().forEach(row -> out.accept("row " + RecordCodec.write(row, RecordedRow.class)));
        recording.bodies().forEach(body -> out.accept("body " + RecordCodec.write(body, RecordedBody.class)));
        recording.steps().forEach(step -> out.accept("step " + RecordCodec.write(step, RecordedStep.class)));
    }
}
