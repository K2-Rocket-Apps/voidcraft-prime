package dev.voidcraft.bootstrap.crashlab;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.engine.lab.Approach;
import dev.voidcraft.engine.lab.CrashLab;
import dev.voidcraft.engine.lab.CrashRun;
import dev.voidcraft.engine.record.CrashRecording;
import dev.voidcraft.engine.record.RecordingFile;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A run with real ships is kept as a file when somebody asks for it, and the file says what the run did. */
class KeptRecordingTest {

    @Test
    void aRunIsKeptAndReadBack(@TempDir Path folder) {
        CrashRun run = CrashLab.run(Approach.seeded(Crashes.ship("shuttle"), Crashes.ship("escape_pod"), 60.0, 7,
                Crashes.TODAY));
        System.setProperty("voidcraft.crashlab.record", folder.resolve("runs").toString());
        try {
            Crashes.keep(run);
        } finally {
            System.clearProperty("voidcraft.crashlab.record");
        }
        Path file = folder.resolve("runs").resolve(Crashes.fileName(run.recording()));
        CrashRecording read = assertDoesNotThrow(() -> RecordingFile.read(file));
        assertEquals(RecordingFile.fingerprint(run.recording()), RecordingFile.fingerprint(read));
        assertEquals(run.report().steps(), read.steps().size());
        assertEquals("today", read.tableName());
        assertEquals("escape-pod-into-shuttle-at-60.0-m-s-seed-7-other-order-today-v1.crash.gz",
                file.getFileName().toString());
    }
}
