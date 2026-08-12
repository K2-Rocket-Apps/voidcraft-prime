package dev.voidcraft.buildtools.format;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class FormatCheckCliTest {

    @Test
    void returnsZeroAndWritesAReportForACleanTree(@TempDir Path root) throws IOException {
        write(root, "modules/a/Example.java", "package example;\n\nfinal class Example { }\n");
        Path report = root.resolve("reports/format-check.txt");

        int status = FormatCheck.run(new String[] {
            "--root", root.toString(),
            "--path", "modules",
            "--report", report.toString()
        });

        assertEquals(0, status);
        assertTrue(Files.readString(report, StandardCharsets.UTF_8).contains("findings: 0"));
    }

    @Test
    void returnsOneAndNamesTheFinding(@TempDir Path root) throws IOException {
        write(root, "modules/a/Example.java", "package example;   \n");
        Path report = root.resolve("reports/format-check.txt");

        int status = FormatCheck.run(new String[] {
            "--root", root.toString(),
            "--path", "modules",
            "--report", report.toString()
        });

        assertEquals(1, status, "a formatting finding must fail the gate");
        assertTrue(Files.readString(report, StandardCharsets.UTF_8).contains("TRAILING_WHITESPACE"));
    }

    @Test
    void acceptsASingleFileAsAPath(@TempDir Path root) throws IOException {
        write(root, "build.gradle", "plugins { id \"java\" }\n");

        assertEquals(0, FormatCheck.run(new String[] {
            "--root", root.toString(),
            "--path", "build.gradle"
        }));
    }

    @Test
    void skipsAPathThatDoesNotExist(@TempDir Path root) throws IOException {
        assertEquals(0, FormatCheck.run(new String[] {
            "--root", root.toString(),
            "--path", "modules"
        }), "an absent optional path is not a finding");
    }

    @Test
    void rejectsAnIncompleteCommandLine(@TempDir Path root) {
        assertThrows(IllegalArgumentException.class,
                () -> FormatCheck.run(new String[] {"--path", "modules"}));
        assertThrows(IllegalArgumentException.class,
                () -> FormatCheck.run(new String[] {"--root", root.toString()}));
        assertThrows(IllegalArgumentException.class,
                () -> FormatCheck.run(new String[] {"--root"}));
        assertThrows(IllegalArgumentException.class,
                () -> FormatCheck.run(new String[] {"--nonsense", "value"}));
    }

    private static void write(Path root, String relativePath, String content) throws IOException {
        Path file = root.resolve(relativePath);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }
}
