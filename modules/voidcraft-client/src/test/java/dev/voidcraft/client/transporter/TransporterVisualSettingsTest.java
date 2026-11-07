package dev.voidcraft.client.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Plan section 14.6: the Transporter settings, and how they meet the accessibility switches. */
class TransporterVisualSettingsTest {

    @TempDir
    Path folder;

    @Test
    @DisplayName("saved and loaded as they were; a missing or broken file is the defaults; a bad density is 100%")
    void roundTrip() throws Exception {
        Path file = folder.resolve("voidcraft-transporter-client.json");
        assertEquals(TransporterVisualSettings.defaults(), TransporterVisualSettings.load(file));
        TransporterVisualSettings chosen = new TransporterVisualSettings(TransporterVisualSettings.Intensity.MINIMAL,
                true, false, 20, false, true);
        chosen.save(file);
        assertEquals(chosen, TransporterVisualSettings.load(file));
        Files.writeString(file, "{ not json", StandardCharsets.UTF_8);
        assertEquals(TransporterVisualSettings.defaults(), TransporterVisualSettings.load(file));
        assertEquals(100, new TransporterVisualSettings(null, false, false, 37, true, false).particleDensity());
    }

    @Test
    @DisplayName("intensity sets the dissolve, brightness and ribbons; the accessibility switches also reduce")
    void derived() {
        TransporterVisualSettings minimal = new TransporterVisualSettings(TransporterVisualSettings.Intensity.MINIMAL,
                false, false, 50, true, false);
        assertFalse(minimal.shaderDissolve(), "minimal fades instead");
        assertEquals(0, minimal.ribbons());
        assertEquals(0.5, minimal.particleShare());
        TransporterVisualSettings full = TransporterVisualSettings.defaults();
        assertTrue(full.shaderDissolve());
        assertEquals(6, full.ribbons());
        AccessibilityConfig quiet = new AccessibilityConfig(true, true, false, 1.0, true, false);
        assertTrue(full.flashesReduced(quiet));
        assertTrue(full.motionReduced(quiet));
        assertTrue(full.coloursSafe(quiet));
        assertFalse(full.flashesReduced(AccessibilityConfig.defaults()));
    }
}
