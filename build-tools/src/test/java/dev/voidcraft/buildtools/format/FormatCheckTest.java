package dev.voidcraft.buildtools.format;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class FormatCheckTest {

    @Test
    void acceptsAWellFormedFile(@TempDir Path root) throws IOException {
        write(root, "modules/voidcraft-model/src/main/java/Example.java",
                "package example;\n\nfinal class Example {\n    int value() {\n        return 1;\n    }\n}\n");

        assertEquals(List.of(), FormatCheck.check(root, List.of("modules")));
    }

    @Test
    void rejectsCarriageReturns(@TempDir Path root) throws IOException {
        write(root, "modules/a/Example.java", "package example;\r\n\r\nfinal class Example { }\r\n");

        assertEquals(List.of("CRLF_LINE_ENDING"), codesOf(FormatCheck.check(root, List.of("modules"))));
    }

    @Test
    void rejectsTrailingWhitespace(@TempDir Path root) throws IOException {
        write(root, "modules/a/Example.java", "package example;   \n\nfinal class Example { }\n");

        List<FormatCheck.Finding> findings = FormatCheck.check(root, List.of("modules"));
        assertEquals(List.of("TRAILING_WHITESPACE"), codesOf(findings));
        assertEquals(1, findings.get(0).line());
    }

    @Test
    void rejectsTabIndentation(@TempDir Path root) throws IOException {
        write(root, "modules/a/Example.java",
                "package example;\n\nfinal class Example {\n\tint value() { return 1; }\n}\n");

        assertEquals(List.of("TAB_INDENTATION"), codesOf(FormatCheck.check(root, List.of("modules"))));
    }

    @Test
    void rejectsAMissingFinalNewline(@TempDir Path root) throws IOException {
        write(root, "modules/a/Example.java", "package example;\n\nfinal class Example { }");

        assertEquals(List.of("MISSING_FINAL_NEWLINE"), codesOf(FormatCheck.check(root, List.of("modules"))));
    }

    @Test
    void rejectsAnOverlongJavaLine(@TempDir Path root) throws IOException {
        String longLine = "final class Example { String value = \"" + "x".repeat(140) + "\"; }";
        write(root, "modules/a/Example.java", "package example;\n\n" + longLine + "\n");

        List<FormatCheck.Finding> findings = FormatCheck.check(root, List.of("modules"));
        assertEquals(List.of("LINE_TOO_LONG"), codesOf(findings));
        assertEquals(3, findings.get(0).line());
    }

    /**
     * Prose wraps where a sentence ends, not at column 120. Applying a code
     * column limit to Markdown would only teach people to ignore the check.
     */
    @Test
    void doesNotApplyTheColumnLimitToMarkdown(@TempDir Path root) throws IOException {
        write(root, "modules/a/README.md", "# Title\n\n" + "long prose ".repeat(29) + "end\n");

        assertEquals(List.of(), FormatCheck.check(root, List.of("modules")));
    }

    @Test
    void rejectsAByteOrderMark(@TempDir Path root) throws IOException {
        write(root, "modules/a/Example.java", "\uFEFFpackage example;\n\nfinal class Example { }\n");

        assertTrue(codesOf(FormatCheck.check(root, List.of("modules"))).contains("BYTE_ORDER_MARK"));
    }

    @Test
    void ignoresFileTypesItDoesNotUnderstand(@TempDir Path root) throws IOException {
        Path binary = root.resolve("modules/a/blob.bin");
        Files.createDirectories(binary.getParent());
        Files.write(binary, new byte[] {0, 1, 2, (byte) 0xFF, 3});

        assertEquals(List.of(), FormatCheck.check(root, List.of("modules")));
    }

    @Test
    void reportsEveryFindingInAFileRatherThanStoppingAtTheFirst(@TempDir Path root) throws IOException {
        write(root, "modules/a/Example.java",
                "package example;  \n\nfinal class Example {\n\tint v() { return 1; }\n}");

        List<String> codes = codesOf(FormatCheck.check(root, List.of("modules")));
        assertTrue(codes.contains("TRAILING_WHITESPACE"), codes.toString());
        assertTrue(codes.contains("TAB_INDENTATION"), codes.toString());
        assertTrue(codes.contains("MISSING_FINAL_NEWLINE"), codes.toString());
    }

    private static List<String> codesOf(List<FormatCheck.Finding> findings) {
        return findings.stream().map(FormatCheck.Finding::code).distinct().sorted().collect(Collectors.toList());
    }

    private static void write(Path root, String relativePath, String content) throws IOException {
        Path file = root.resolve(relativePath);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }
}
