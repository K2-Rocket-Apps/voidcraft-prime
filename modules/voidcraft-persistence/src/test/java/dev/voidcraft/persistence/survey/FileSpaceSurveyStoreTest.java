package dev.voidcraft.persistence.survey;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.survey.SpaceSurveyLog;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.survey.SurveyFact;
import dev.voidcraft.model.survey.SurveyInstrument;
import dev.voidcraft.model.survey.SurveyReading;
import dev.voidcraft.model.survey.SurveyState;
import java.nio.ByteBuffer;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Plan 8.3 and 13.1: {@code space-survey.dat} round-trips, a newer build's file is left byte for byte, an unreadable
 * one is set aside, and on Windows a refused replace leaves the previous file (plan 13.8).
 */
class FileSpaceSurveyStoreTest {

    @TempDir
    Path directory;

    private static SpaceSurveyLog sample() {
        SpaceSurveyLog log = new SpaceSurveyLog();
        log.record(new ShipKey(7), SurveyReading.detected(new CelestialKey("voidcraft", "rock/a"),
                ContentClass.ASTEROID, new WorldPoint(1.5, -2, 30_000.25), 22, SurveyInstrument.SEARCH_ARRAY,
                ComponentGrade.LIGHT), 100);
        log.record(new ShipKey(7), new SurveyReading(new CelestialKey("voidcraft", "current"), ContentClass.ANOMALY,
                SurveyState.SURVEYED, new WorldPoint(9, 9, 9), 0, 96, SurveyFact.UNKNOWN, SurveyFact.UNKNOWN, 300,
                true, SurveyInstrument.SPACE_SENSOR, ComponentGrade.STRATEGIC), 140);
        log.record(new ShipKey(2), new SurveyReading(new CelestialKey("voidcraft", "station/x"),
                ContentClass.STATION, SurveyState.SURVEYED, new WorldPoint(4, 5, 6), 0, 40, SurveyFact.YES,
                SurveyFact.NO, 0, false, SurveyInstrument.SURVEY_ARRAY, ComponentGrade.CAPITAL), 160);
        return log;
    }

    @Test
    @DisplayName("a saved log reads back row for row")
    void roundTrip() {
        List<SpaceSurveyLog.Row> rows = sample().snapshot();
        assertEquals(rows, SpaceSurveySaveCodec.decode(SpaceSurveySaveCodec.encode(rows)));
        try (FileSpaceSurveyStore store = new FileSpaceSurveyStore(directory)) {
            assertEquals(FileSpaceSurveyStore.Outcome.ABSENT, store.load().outcome());
            store.saveNow(SpaceSurveySaveCodec.encode(rows));
        }
        FileSpaceSurveyStore.Load load = new FileSpaceSurveyStore(directory).load();
        assertEquals(FileSpaceSurveyStore.Outcome.LOADED, load.outcome());
        assertEquals(rows, load.rows());
    }

    @Test
    @DisplayName("a file a newer build wrote is never read and never overwritten")
    void newerSchemaKept() throws Exception {
        byte[] newer = ByteBuffer.allocate(12).putInt(SpaceSurveySaveCodec.MAGIC)
                .putInt(SpaceSurveySaveCodec.SCHEMA + 1).putInt(0).array();
        Files.createDirectories(directory);
        Files.write(directory.resolve(FileSpaceSurveyStore.FILE), newer);
        FileSpaceSurveyStore store = new FileSpaceSurveyStore(directory);
        assertEquals(FileSpaceSurveyStore.Outcome.NEWER_SCHEMA_KEPT, store.load().outcome());
        assertTrue(store.savesRefused());
        store.saveNow(SpaceSurveySaveCodec.encode(sample().snapshot()));
        store.close();
        assertArrayEquals(newer, Files.readAllBytes(directory.resolve(FileSpaceSurveyStore.FILE)));
    }

    @Test
    @DisplayName("an unreadable file is set aside and the world starts with empty logs")
    void corruptSetAside() throws Exception {
        Files.createDirectories(directory);
        Files.write(directory.resolve(FileSpaceSurveyStore.FILE), new byte[] {1, 2, 3});
        FileSpaceSurveyStore.Load load = new FileSpaceSurveyStore(directory).load();
        assertEquals(FileSpaceSurveyStore.Outcome.SET_ASIDE, load.outcome());
        assertTrue(Files.exists(directory.resolve(FileSpaceSurveyStore.FILE + ".unreadable")));
        assertFalse(Files.exists(directory.resolve(FileSpaceSurveyStore.FILE)));
    }

    @Test
    @DisplayName("on Windows a replace refused with AccessDeniedException leaves the previous file whole")
    void windowsDenialLeavesThePreviousFile() throws Exception {
        byte[] first = SpaceSurveySaveCodec.encode(sample().snapshot());
        try (FileSpaceSurveyStore store = new FileSpaceSurveyStore(directory)) {
            store.saveNow(first);
        }
        FileSpaceSurveyStore denied = new FileSpaceSurveyStore(directory, (source, target) -> {
            throw new AccessDeniedException(source.toString(), target.toString(), "held by another process");
        });
        denied.saveNow(SpaceSurveySaveCodec.encode(List.of()));
        assertTrue(denied.lastFailure().isPresent(), "the refusal is kept for the log, not thrown at the tick");
        denied.close();
        assertArrayEquals(first, Files.readAllBytes(directory.resolve(FileSpaceSurveyStore.FILE)));
    }

    @Test
    @DisplayName("the store opens no directory to force it, which Windows refuses (ADR-0170 A6)")
    void noDirectoryChannel() throws Exception {
        String source = Files.readString(Path.of("src", "main", "java", "dev", "voidcraft", "persistence", "survey",
                "FileSpaceSurveyStore.java"));
        assertFalse(source.contains("FileChannel.open(directory"), "a directory channel throws on Windows");
    }
}
