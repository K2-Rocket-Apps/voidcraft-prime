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

class ForceEvidenceCheckCliTest {

    @TempDir
    Path root;

    @Test
    void exitsZeroAndWritesAReportForACleanMatrix() throws IOException {
        Path evidence = root.resolve("evidence");
        ForceEvidenceFixture.passingMatrix(Files.createDirectories(evidence));
        Path report = root.resolve("reports").resolve("force-evidence.txt");

        int status = ForceEvidenceCheck.run(new String[] {
                "--root", evidence.toString(), "--report", report.toString() });

        assertEquals(0, status);
        String rendered = Files.readString(report, StandardCharsets.UTF_8);
        assertTrue(rendered.contains("findings: 0"), rendered);
    }

    @Test
    void exitsOneAndNamesTheFindings() throws IOException {
        Path evidence = root.resolve("evidence");
        ForceEvidenceFixture.passingMatrix(Files.createDirectories(evidence));
        ForceEvidenceFixture.passingRun()
                .without("adapter-attached")
                .writeTo(evidence, "conservative-krunch-classic");
        Path report = root.resolve("force-evidence.txt");

        int status = ForceEvidenceCheck.run(new String[] {
                "--root", evidence.toString(), "--report", report.toString() });

        assertEquals(1, status);
        assertTrue(Files.readString(report, StandardCharsets.UTF_8)
                .contains("ADAPTER_NEVER_ATTACHED"));
    }

    @Test
    void runsWithoutAReportFile() throws IOException {
        Path evidence = root.resolve("evidence");
        ForceEvidenceFixture.passingMatrix(Files.createDirectories(evidence));
        assertEquals(0, ForceEvidenceCheck.run(new String[] { "--root", evidence.toString() }));
    }

    @Test
    void rejectsAMissingRootOption() {
        assertThrows(IllegalArgumentException.class,
                () -> ForceEvidenceCheck.run(new String[] { "--report", "x" }));
    }

    @Test
    void rejectsAnUnknownOption() {
        assertThrows(IllegalArgumentException.class,
                () -> ForceEvidenceCheck.run(new String[] { "--nope", "x" }));
    }

    @Test
    void rejectsAnOptionWithoutAValue() {
        assertThrows(IllegalArgumentException.class,
                () -> ForceEvidenceCheck.run(new String[] { "--root" }));
    }

    @Test
    void reportsAnEvidenceRootThatDoesNotExist() throws IOException {
        int status = ForceEvidenceCheck.run(new String[] {
                "--root", root.resolve("absent").toString() });
        assertEquals(1, status);
    }
}
