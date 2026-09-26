package dev.voidcraft.bootstrap.pointdefense;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.VoidcraftBootstrap;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The composition root must give {@code PointDefenseSystem} the hook that puts its fire on the wire.
 *
 * <p><b>Why this reads source text instead of driving an object</b>, exactly as
 * {@code GuidedWeaponsBootstrapWiringTest} records: {@code VoidcraftBootstrap.startRuntime} builds a
 * real {@code MinecraftServer}-backed {@code VsShipAdapter} and exposes no seam a plain JVM test can
 * construct it through. Every other test in this feature can pass with the hook never installed —
 * the system would simply announce to nobody, and no mount's fire would ever be drawn — so the
 * registration itself is asserted, at the one place it exists. Deleting the call fails this test;
 * nothing else in the repository would.
 */
class PointDefenseFireWiringTest {

    @Test
    @DisplayName("the composition root registers the point-defense fire broadcast hook")
    void compositionRootRegistersTheFireHook() {
        List<String> lines = compositionRootSource().lines().map(String::strip).toList();

        // A whole statement on a line of its own, so a call that has been commented out does not count.
        // Issue #161 fans the single hook slot out to the alert feed as well; the broadcast hook is
        // still the first consumer, so what it is handed is unchanged.
        assertTrue(lines.contains("pointDefense.addFireHook(HookFanout.volleys("
                        + "new PointDefenseFireBroadcastHook(server, ships), shipAlertFeed));"),
                "VoidcraftBootstrap.startRuntime must call pointDefense.addFireHook with a "
                        + "PointDefenseFireBroadcastHook; without it a mount's fire is announced to nobody and "
                        + "the crew sees a torpedo vanish with no visible cause");
    }

    /**
     * The composition root's own source, located from the compiled class rather than from a relative
     * path, so the test does not depend on which directory Gradle happened to fork the JVM in.
     */
    private static String compositionRootSource() {
        Path candidate = classRootOf(VoidcraftBootstrap.class);
        Path relative = Path.of(
                "modules", "voidcraft-bootstrap", "src", "main", "java",
                "dev", "voidcraft", "bootstrap", "VoidcraftBootstrap.java");
        while (candidate != null) {
            Path source = candidate.resolve(relative);
            if (Files.isRegularFile(source)) {
                try {
                    return Files.readString(source, StandardCharsets.UTF_8);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            candidate = candidate.getParent();
        }
        throw new IllegalStateException(
                "could not locate " + relative + " above " + classRootOf(VoidcraftBootstrap.class));
    }

    private static Path classRootOf(Class<?> type) {
        try {
            return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("cannot locate compiled classes for " + type, e);
        }
    }
}
