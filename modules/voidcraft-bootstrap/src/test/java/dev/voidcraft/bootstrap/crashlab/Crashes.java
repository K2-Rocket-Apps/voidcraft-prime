package dev.voidcraft.bootstrap.crashlab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.scenario.LabShips;
import dev.voidcraft.engine.lab.CrashReport;
import dev.voidcraft.engine.lab.CrashRun;
import dev.voidcraft.engine.lab.Fault;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.record.CrashRecording;
import dev.voidcraft.engine.record.RecordingFile;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** What the crash tests with real ships share: the ships, today's table, and what every crash has to be. */
final class Crashes {

    /**
     * The tag of the long runs. They stay out of {@code ./gradlew build} and run with {@code ./gradlew crashLabTest}.
     */
    static final String LONG = "crashlab";

    static final MaterialTable TODAY = LabTables.named(LabTables.TODAY);

    private static final LabShips SHIPS = new LabShips();

    private Crashes() {
    }

    /** A ship as the game builds her, without the stone plate she was built on. */
    static LabHull ship(String name) {
        return withPlate(name).withoutPlate();
    }

    /** A ship as the game leaves her now, with the stone plate still under her. */
    static synchronized LabHull withPlate(String name) {
        return SHIPS.get(name);
    }

    /** What her engines that push up are rated for together, in newtons. */
    static synchronized double lift(String name) {
        return SHIPS.lift(name);
    }

    /** Writes the recording of a run to the folder that was asked for with {@code -Pcrashlab.record}, if any was. */
    static CrashRun keep(CrashRun run) {
        String folder = System.getProperty("voidcraft.crashlab.record", "");
        if (!folder.isEmpty()) {
            try {
                Path into = Files.createDirectories(Path.of(folder));
                RecordingFile.write(run.recording(), into.resolve(fileName(run.recording())));
            } catch (IOException failed) {
                throw new UncheckedIOException(failed);
            }
        }
        return run;
    }

    /** A name every file system takes: small letters, digits, dots and dashes. */
    static String fileName(CrashRecording recording) {
        String name = recording.title() + " " + recording.tableName() + " v" + recording.tableVersion();
        return name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9.]+", "-") + ".crash.gz";
    }

    /** Refuses a run in which the ships did not hit and break each other. Every crash test asks this first. */
    static void crashed(CrashReport report) {
        System.out.print(report.text());
        assertFalse(report.has(Fault.Kind.WENT_THROUGH), () -> "one went through the other\n" + report.text());
        assertTrue(report.meetings().stream().allMatch(meeting -> meeting.touchedAt() >= 0),
                () -> "they never touched\n" + report.text());
        assertTrue(report.blocksLost() + report.groundLost() > 0, () -> "nothing broke\n" + report.text());
    }

    /** Refuses a crash the judge has anything against. */
    static void accepted(CrashRun run) {
        crashed(keep(run).report());
        assertEquals("[]", run.report().faults().toString(), run.report()::text);
    }
}
