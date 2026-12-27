package dev.voidcraft.bootstrap.survey;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.survey.SpaceSurveyLog;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.survey.SurveyInstrument;
import dev.voidcraft.model.survey.SurveyReading;
import dev.voidcraft.persistence.survey.FileSpaceSurveyStore;
import dev.voidcraft.persistence.survey.SpaceSurveySaveCodec;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Plan 8.2 and 13.1 on a running server: the survey log restored at start, saved when it changed, kept on stop. */
class SpaceSurveyRuntimeTest {

    @TempDir
    Path voidcraft;

    private static SurveyReading rock() {
        return SurveyReading.detected(new CelestialKey("voidcraft", "rock"), ContentClass.ASTEROID,
                new WorldPoint(1, 2, 3), 4, SurveyInstrument.SEARCH_ARRAY, ComponentGrade.STANDARD);
    }

    @Test
    @DisplayName("a log recorded, saved on the next save tick, and restored by the next start")
    void survivesARestart() {
        SpaceSurveyRuntime first = new SpaceSurveyRuntime(voidcraft);
        first.start();
        first.log().record(new ShipKey(3), rock(), 10);
        first.tick(SpaceSurveyRuntime.SAVE_TICKS, List.of());
        first.stop();
        SpaceSurveyRuntime second = new SpaceSurveyRuntime(voidcraft);
        second.start();
        assertEquals(1, second.log().size());
        assertTrue(second.log().entry(new ShipKey(3), new CelestialKey("voidcraft", "rock")).isPresent());
    }

    @Test
    @DisplayName("a retired ship's log goes with her, and the next save says so")
    void retiredShip() {
        SpaceSurveyRuntime runtime = new SpaceSurveyRuntime(voidcraft);
        runtime.start();
        runtime.log().record(new ShipKey(3), rock(), 10);
        runtime.retired(new ShipKey(3));
        runtime.stop();
        SpaceSurveyRuntime again = new SpaceSurveyRuntime(voidcraft);
        again.start();
        assertEquals(0, again.log().size());
    }

    @Test
    @DisplayName("a newer build's file is kept byte for byte, and the run surveys from an empty log")
    void newerKept() throws Exception {
        Path directory = voidcraft.resolve("navigation");
        Files.createDirectories(directory);
        byte[] newer = ByteBuffer.allocate(12).putInt(SpaceSurveySaveCodec.MAGIC)
                .putInt(SpaceSurveySaveCodec.SCHEMA + 1).putInt(0).array();
        Files.write(directory.resolve(FileSpaceSurveyStore.FILE), newer);
        SpaceSurveyRuntime runtime = new SpaceSurveyRuntime(voidcraft);
        assertEquals(FileSpaceSurveyStore.Outcome.NEWER_SCHEMA_KEPT, runtime.start());
        runtime.log().record(new ShipKey(3), rock(), 10);
        runtime.stop();
        assertArrayEquals(newer, Files.readAllBytes(directory.resolve(FileSpaceSurveyStore.FILE)));
        assertEquals(new SpaceSurveyLog().size(), new SpaceSurveyRuntime(voidcraft).log().size());
    }
}
