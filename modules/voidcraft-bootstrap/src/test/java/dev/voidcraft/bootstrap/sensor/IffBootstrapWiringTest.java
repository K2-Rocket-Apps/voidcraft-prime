package dev.voidcraft.bootstrap.sensor;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.VoidcraftBootstrap;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #224's composition-root wiring, asserted where it exists.
 *
 * <p>{@code IffAssessorTest} and {@code IffOverlayPipelineTest} each build their own assessor and copy the
 * tick order, so deleting the production registration or the per-tick refresh would leave both green. As
 * {@code LockEwarBootstrapWiringTest} explains, {@code startRuntime} builds a real server-backed adapter
 * and exposes no seam a plain JVM test can drive, so these assertions read the composition root's source.
 */
class IffBootstrapWiringTest {

    @Test
    @DisplayName("the assessor hears accepted hits, and both producers of an observation ask it")
    void theAssessorIsWiredIntoEveryProducer() {
        String source = compositionRootSource();
        assertTrue(source.contains("damage.addSubmitObserver(iff)"),
                "without this no hit is ever remembered and nothing reads hostile for firing");
        assertTrue(source.contains("new ScoreboardActorTeams(server)"),
                "without this no crew is ever friendly by allegiance");
        assertTrue(source.contains("EmissionTuning.DEFAULT,\n                iff);"),
                "the sweep must be built with the assessor, or no real contact carries a relation");
        assertTrue(source.contains("ScanThresholds.DEFAULT, iff);"),
                "the decoy merge must be built with the assessor, or a decoy is told apart by its relation");
    }

    @Test
    @DisplayName("the assessor is refreshed every tick, before the sweep reads it")
    void theRefreshRunsBeforeTheSweep() {
        String source = compositionRootSource();
        int refresh = source.indexOf("active.iff().refresh(");
        int sweep = source.indexOf("active.sensorDriver().tick(");
        assertTrue(refresh >= 0, "without the refresh the lock, designation and team views are never built");
        assertTrue(sweep > refresh, "the sweep must read this tick's picture, not last tick's");
    }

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
