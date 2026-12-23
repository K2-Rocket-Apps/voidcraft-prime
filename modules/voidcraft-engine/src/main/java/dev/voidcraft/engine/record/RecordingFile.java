package dev.voidcraft.engine.record;

import java.io.IOException;
import java.nio.file.Path;

/**
 * A recording as a packed text file. Each line starts with its kind. Numbers with a fraction are written as Java writes
 * them in hexadecimal, so that reading back gives the same bits.
 */
public final class RecordingFile {

    private RecordingFile() {
    }

    public static void write(CrashRecording recording, Path file) throws IOException {
        throw new UnsupportedOperationException("a recording cannot be written yet");
    }

    public static CrashRecording read(Path file) throws IOException {
        throw new UnsupportedOperationException("a recording cannot be read yet");
    }

    /**
     * A short sum of everything in a recording but its title. Two runs that gave the same bits have the same sum, and
     * two that differ in one bit have not.
     */
    public static String fingerprint(CrashRecording recording) {
        throw new UnsupportedOperationException("a recording has no fingerprint yet");
    }
}
