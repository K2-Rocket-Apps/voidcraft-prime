package dev.voidcraft.bootstrap;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@code registryTest} forks a JVM only for classes named {@code *RegistrationTest} (build.gradle): a test tagged
 * {@code registry} under any other name would never run, in that task or in {@code test}, which excludes the tag.
 */
class RegistryTestSelectionTest {

    @Test
    @DisplayName("every test tagged registry is named so registryTest runs it, and both known ones are found")
    void everyRegistryTestIsSelected() throws IOException {
        List<String> tagged = new ArrayList<>();
        List<String> missed = new ArrayList<>();
        try (Stream<Path> modules = Files.list(Path.of("modules"))) {
            for (Path module : modules.toList()) {
                Path tests = module.resolve("src/test/java");
                if (!Files.isDirectory(tests)) {
                    continue;
                }
                try (Stream<Path> files = Files.walk(tests)) {
                    for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                        if (Files.readString(file, StandardCharsets.UTF_8).contains("Tag(\"registry\")")) {
                            String name = file.getFileName().toString();
                            tagged.add(name);
                            if (!name.endsWith("RegistrationTest.java")) {
                                missed.add(file.toString());
                            }
                        }
                    }
                }
            }
        }
        assertTrue(missed.isEmpty(), "tagged registry but not named *RegistrationTest, so never run: " + missed);
        assertTrue(tagged.contains("ModInitializerRegistrationTest.java")
                && tagged.contains("ConsoleBlockEntityRegistrationTest.java"), "found the registry tests: " + tagged);
    }
}
