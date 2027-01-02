package dev.voidcraft.bootstrap.space;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.VesselTemplate;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/** Hands the crash lab the survey skiff, the one lab ship that comes from a template file and not from a builder. */
public final class LabSkiff {

    private LabSkiff() {
    }

    public static VesselTemplate template() {
        String file = "/data/voidcraft/space/vessels/survey_skiff.json";
        try (InputStream in = VesselTemplateFiles.class.getResourceAsStream(file)) {
            return VesselTemplateFiles.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8),
                    new CelestialKey("voidcraft", "survey_skiff"), 100_000);
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        } catch (VesselTemplateFiles.TemplateRefusal refused) {
            throw new IllegalStateException(refused);
        }
    }
}
