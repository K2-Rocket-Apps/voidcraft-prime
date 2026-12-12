package dev.voidcraft.persistence.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * A store that renames with {@code Files.move} directly brings the 2026-12-12 Windows crash back
 * the first time a scanner holds its file: every rename in this module goes through
 * {@link FileReplace}.
 */
class EveryStoreReplacesThroughFileReplaceTest {

    private static final Pattern DIRECT_MOVE = Pattern.compile("(?<![\\w.])(?:java\\.nio\\.file\\.)?Files\\.move\\(");

    @Test
    void noMainSourceRenamesWithFilesMoveDirectly() throws IOException {
        Path sources = Path.of("src", "main", "java");
        assertTrue(Files.isDirectory(sources), "run from the module directory: " + sources.toAbsolutePath());
        List<String> offenders = new ArrayList<>();
        try (Stream<Path> files = Files.walk(sources)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                if (file.endsWith(Path.of("io", "FileReplace.java"))) {
                    continue;
                }
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++) {
                    if (DIRECT_MOVE.matcher(lines.get(i)).find()) {
                        offenders.add(file + ":" + (i + 1));
                    }
                }
            }
        }
        assertEquals(List.of(), offenders);
    }
}
