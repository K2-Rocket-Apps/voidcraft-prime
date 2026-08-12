package dev.voidcraft.buildtools.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LifecycleEvidenceCheckCliTest {

    @TempDir
    Path root;

    @Test
    void exitsZeroAndWritesAReportForACleanRun() throws IOException {
        Path evidence = root.resolve("evidence");
        LifecycleEvidenceFixture.passingFullRun().writeTo(Files.createDirectories(evidence), "run");
        Path report = root.resolve("reports").resolve("lifecycle-evidence.txt");

        int status = LifecycleEvidenceCheck.run(new String[] {
                "--root", evidence.toString(), "--report", report.toString() });

        assertEquals(0, status);
        String rendered = Files.readString(report, StandardCharsets.UTF_8);
        assertTrue(rendered.contains("findings: 0"), rendered);
    }

    @Test
    void exitsOneAndNamesTheFindings() throws IOException {
        Path evidence = root.resolve("evidence");
        LifecycleEvidenceFixture.passingFullRun()
                .removeServerRecordsWith("\"event\":\"physics-sample\"")
                .writeTo(Files.createDirectories(evidence), "run");
        Path report = root.resolve("lifecycle-evidence.txt");

        int status = LifecycleEvidenceCheck.run(new String[] {
                "--root", evidence.toString(), "--report", report.toString() });

        assertEquals(1, status);
        assertTrue(Files.readString(report, StandardCharsets.UTF_8).contains("NO_PHYSICS_SAMPLE"));
    }

    @Test
    void runsWithoutAReportFile() throws IOException {
        Path evidence = root.resolve("evidence");
        LifecycleEvidenceFixture.passingBackendRun().writeTo(Files.createDirectories(evidence), "run");

        assertEquals(0, LifecycleEvidenceCheck.run(new String[] { "--root", evidence.toString() }));
    }

    @Test
    void rejectsAMissingRootOption() {
        assertThrows(IllegalArgumentException.class,
                () -> LifecycleEvidenceCheck.run(new String[] { "--report", "x" }));
    }

    @Test
    void rejectsAnUnknownOption() {
        assertThrows(IllegalArgumentException.class,
                () -> LifecycleEvidenceCheck.run(new String[] { "--nope", "x" }));
    }

    @Test
    void rejectsAnOptionWithoutAValue() {
        assertThrows(IllegalArgumentException.class,
                () -> LifecycleEvidenceCheck.run(new String[] { "--root" }));
    }

    @Test
    void reportsAnEvidenceRootThatDoesNotExist() throws IOException {
        int status = LifecycleEvidenceCheck.run(new String[] {
                "--root", root.resolve("absent").toString() });

        assertEquals(1, status);
    }
}
