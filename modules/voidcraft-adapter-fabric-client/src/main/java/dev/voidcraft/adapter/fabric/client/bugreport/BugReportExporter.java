package dev.voidcraft.adapter.fabric.client.bugreport;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import dev.voidcraft.client.bugreport.BugRecording;
import dev.voidcraft.client.bugreport.BugReportText;
import dev.voidcraft.client.bugreport.RecordedEvent;
import dev.voidcraft.client.bugreport.RecordingJson;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

/**
 * Writes a recording's files (ADR-0159 D5) on one daemon thread, never the game's: a full disk or a refused write
 * is reported back to the screen and logged, and nothing in the game waits for it.
 */
public final class BugReportExporter {

    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Voidcraft bug report writer");
        thread.setDaemon(true);
        return thread;
    });

    private BugReportExporter() {
    }

    /** What to write. */
    public enum Kind {
        /** {@code recording.json} and {@code steps.md}. */
        REPLAY,
        /** Every file and the ZIP. */
        FULL
    }

    /** The folder every report goes under. */
    public static Path root() {
        return FabricLoader.getInstance().getGameDir().resolve("voidcraft").resolve("bug-reports");
    }

    /**
     * Writes one recording off the game thread.
     *
     * @param recording an independent copy
     * @param kind what to write
     * @param done told the folder written, or the failure, on the game thread
     */
    public static void export(BugRecording recording, Kind kind, Consumer<String> done) {
        WRITER.execute(() -> {
            String outcome;
            try {
                Path folder = write(recording, kind);
                outcome = (kind == Kind.FULL ? "Bug report written: " : "Replay written: ") + folder;
            } catch (IOException | RuntimeException failed) {
                outcome = "Export failed: " + failed;
                BugRecorderClient.say(outcome);
            }
            String told = outcome;
            Minecraft.getInstance().execute(() -> done.accept(told));
        });
    }

    /**
     * Writes a replay's own report with its comparison, and the comparison beside the original, off the game thread.
     *
     * @param replay the replay's recording, an independent copy
     * @param comparison {@code replay-comparison.md}
     * @param originalFolder the original's folder, or null
     * @param done told the folder written, or the failure, on the game thread
     */
    public static void exportReplay(BugRecording replay, String comparison, Path originalFolder,
            Consumer<String> done) {
        WRITER.execute(() -> {
            String outcome;
            try {
                Path folder = folderOf(replay);
                Files.createDirectories(folder);
                writeText(folder.resolve("replay-comparison.md"), comparison);
                write(replay, Kind.FULL);
                if (originalFolder != null) {
                    writeText(originalFolder.resolve("replay-comparison.md"), comparison);
                }
                outcome = folder.toString();
            } catch (IOException | RuntimeException failed) {
                outcome = "Export failed: " + failed;
                BugRecorderClient.say(outcome);
            }
            String told = outcome;
            Minecraft.getInstance().execute(() -> done.accept(told));
        });
    }

    /** Writes synchronously; for the writer thread and the replay runner's own writer task. */
    static Path write(BugRecording recording, Kind kind) throws IOException {
        return write(recording, kind, folderOf(recording));
    }

    /** The same export into an explicit folder, for an isolated report destination. */
    static Path write(BugRecording recording, Kind kind, Path folder) throws IOException {
        Files.createDirectories(folder);
        writeText(folder.resolve("recording.json"), RecordingJson.write(recording));
        writeText(folder.resolve("steps.md"), BugReportText.steps(recording));
        if (kind == Kind.REPLAY) {
            return folder;
        }
        writeText(folder.resolve("summary.md"), BugReportText.summary(recording));
        writeText(folder.resolve("regression-candidate.md"), BugReportText.regressionCandidate(recording));
        JsonObject environment = new JsonObject();
        recording.environment().forEach(environment::addProperty);
        writeText(folder.resolve("environment.json"), new GsonBuilder().setPrettyPrinting().create()
                .toJson(environment));
        writeText(folder.resolve("perf.json"), perf(recording));
        writeText(folder.resolve("client-log.txt"), lines(recording, "client.log"));
        writeText(folder.resolve("server-log.txt"), lines(recording, RecordedEvent.Kinds.SERVER_LOG));
        Path zip = folder.resolve("bug-report-" + recording.id() + ".zip");
        try (OutputStream file = Files.newOutputStream(zip); ZipOutputStream out = new ZipOutputStream(file)) {
            List<Path> entries;
            try (Stream<Path> listed = Files.list(folder)) {
                entries = listed.filter(path -> !path.equals(zip) && !path.getFileName().toString().endsWith(".zip"))
                        .sorted().toList();
            }
            for (Path entry : entries) {
                out.putNextEntry(new ZipEntry(entry.getFileName().toString()));
                Files.copy(entry, out);
                out.closeEntry();
            }
        }
        return folder;
    }

    /** The folder a recording is written to. */
    static Path folderOf(BugRecording recording) {
        return root().resolve(recording.isReplay() ? recording.id() + "-replay" : recording.id());
    }

    /** The newest recording that is not itself a replay, if any. */
    static Optional<Path> newestRecording() {
        Path root = root();
        if (!Files.isDirectory(root)) {
            return Optional.empty();
        }
        try (Stream<Path> folders = Files.list(root)) {
            return folders.filter(folder -> !folder.getFileName().toString().endsWith("-replay"))
                    .map(folder -> folder.resolve("recording.json")).filter(Files::isRegularFile)
                    .max(Comparator.comparing(BugReportExporter::modified));
        } catch (IOException unreadable) {
            return Optional.empty();
        }
    }

    private static long modified(Path path) {
        try {
            return Files.getLastModifiedTime(path).toMillis();
        } catch (IOException unreadable) {
            return 0L;
        }
    }

    static void writeText(Path path, String text) throws IOException {
        Files.writeString(path, text, StandardCharsets.UTF_8);
    }

    private static String lines(BugRecording recording, String kind) {
        StringBuilder out = new StringBuilder();
        for (RecordedEvent event : recording.events()) {
            if (event.kind().equals(kind)) {
                out.append(event.field("line")).append('\n');
            }
        }
        return out.length() == 0 ? "(no lines recorded)\n" : out.toString();
    }

    /** Frame and tick percentiles over the whole recording, from its per-second samples. */
    static String perf(BugRecording recording) {
        List<Double> p95 = new ArrayList<>();
        List<Double> frameMax = new ArrayList<>();
        List<Double> tickMean = new ArrayList<>();
        List<Double> tickMax = new ArrayList<>();
        String recorderMs = "0";
        for (RecordedEvent event : recording.events()) {
            Map<String, String> fields = event.fields();
            if (event.kind().equals(RecordedEvent.Kinds.PERF)) {
                number(fields.get("p95_ms")).ifPresent(p95::add);
                number(fields.get("max_ms")).ifPresent(frameMax::add);
                recorderMs = fields.getOrDefault("recorder_ms", recorderMs);
            } else if (event.kind().equals(RecordedEvent.Kinds.SERVER_TICK)) {
                number(fields.get("mean_ms")).ifPresent(tickMean::add);
                number(fields.get("max_ms")).ifPresent(tickMax::add);
            }
        }
        JsonObject perf = new JsonObject();
        perf.addProperty("seconds_sampled", p95.size());
        perf.addProperty("frame_p95_ms_median_second", percentile(p95, 0.5));
        perf.addProperty("frame_p95_ms_worst_second", percentile(p95, 1.0));
        perf.addProperty("frame_max_ms", percentile(frameMax, 1.0));
        perf.addProperty("server_tick_mean_ms_median_second", percentile(tickMean, 0.5));
        perf.addProperty("server_tick_max_ms", percentile(tickMax, 1.0));
        perf.addProperty("server_seconds_over_50ms", tickMax.stream().filter(value -> value > 50.0).count());
        perf.addProperty("recorder_self_ms_total", recorderMs);
        perf.addProperty("note", "per-second samples; for a profile use JFR (see docs/bug-recorder.md)");
        return new GsonBuilder().setPrettyPrinting().create().toJson(perf);
    }

    private static Optional<Double> number(String text) {
        try {
            return text == null ? Optional.empty() : Optional.of(Double.parseDouble(text));
        } catch (NumberFormatException notANumber) {
            return Optional.empty();
        }
    }

    private static double percentile(List<Double> values, double fraction) {
        if (values.isEmpty()) {
            return 0.0;
        }
        double[] sorted = values.stream().mapToDouble(Double::doubleValue).toArray();
        Arrays.sort(sorted);
        int index = Math.min(sorted.length - 1, (int) Math.floor(fraction * sorted.length));
        return Double.parseDouble(String.format(Locale.ROOT, "%.3f", sorted[index]));
    }
}
