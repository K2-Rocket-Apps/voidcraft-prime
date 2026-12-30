package dev.voidcraft.persistence.survey;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.survey.SpaceSurveyLog;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.survey.ChartFind;
import dev.voidcraft.model.survey.SurveyFact;
import dev.voidcraft.model.survey.SurveyInstrument;
import dev.voidcraft.model.survey.SurveyReading;
import dev.voidcraft.model.survey.SurveyState;
import dev.voidcraft.model.survey.WarpSurvey;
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

    private static final CelestialKey LANE = new CelestialKey("voidcraft", "lane/sol-centauri");
    private static final CelestialKey SOL = new CelestialKey("voidcraft", "sol");

    /** The sample, with what she read ahead of her in warp: two finds and a survey half done. */
    private static SpaceSurveyLog withSurveyAhead() {
        SpaceSurveyLog log = sample();
        log.recordFind(new ShipKey(7), new ChartFind(new CelestialKey("voidcraft", "sol/mars"), ChartLevel.SURVEYED,
                SurveyInstrument.DEEP_PLANET_SCANNER, ComponentGrade.CAPITAL, 220, LANE, SOL));
        log.recordFind(new ShipKey(7), new ChartFind(new CelestialKey("voidcraft", "barnard"), ChartLevel.RESOLVED,
                SurveyInstrument.STELLAR_SCANNER, ComponentGrade.STRATEGIC, 240, LANE, SOL));
        log.putWarpSurvey(new ShipKey(7), new WarpSurvey(LANE, SOL, 200, 410, List.of(
                new WarpSurvey.Track(SurveyInstrument.PLANET_SCANNER, ComponentGrade.LIGHT, 0),
                new WarpSurvey.Track(SurveyInstrument.DEEP_PLANET_SCANNER, ComponentGrade.CAPITAL, 410))));
        return log;
    }

    private static SpaceSurveySaveCodec.Saved saved(SpaceSurveyLog log) {
        return new SpaceSurveySaveCodec.Saved(log.snapshot(), log.findSnapshot(), log.surveySnapshot());
    }

    @Test
    @DisplayName("her chart finds and her survey ahead are saved with the log and read back, so a restart goes on")
    void finds() {
        SpaceSurveySaveCodec.Saved saved = saved(withSurveyAhead());
        assertEquals(2, saved.finds().size());
        assertEquals(1, saved.surveys().size());
        assertEquals(saved, SpaceSurveySaveCodec.decodeSaved(SpaceSurveySaveCodec.encode(saved)));
        try (FileSpaceSurveyStore store = new FileSpaceSurveyStore(directory)) {
            store.saveNow(SpaceSurveySaveCodec.encode(saved));
        }
        FileSpaceSurveyStore.Load load = new FileSpaceSurveyStore(directory).load();
        assertEquals(FileSpaceSurveyStore.Outcome.LOADED, load.outcome());
        assertEquals(saved, load.saved());
        SpaceSurveyLog restored = new SpaceSurveyLog();
        restored.restore(load.rows(), load.saved().finds(), load.saved().surveys());
        assertEquals(withSurveyAhead().finds(new ShipKey(7)), restored.finds(new ShipKey(7)));
        assertEquals(410, restored.warpSurvey(new ShipKey(7)).orElseThrow().tracks().get(1).travelledPermille());
        assertTrue(restored.forget(new ShipKey(7)));
        assertTrue(restored.finds(new ShipKey(7)).isEmpty(), "a retired ship's finds go with her");
        assertTrue(restored.warpSurvey(new ShipKey(7)).isEmpty());
    }

    @Test
    @DisplayName("a schema 1 file, from before the survey ahead, is still read: no finds and no survey")
    void schemaOneStillRead() {
        List<SpaceSurveyLog.Row> rows = sample().snapshot();
        byte[] two = SpaceSurveySaveCodec.encode(new SpaceSurveySaveCodec.Saved(rows, List.of(), List.of()));
        // Schema 1 is schema 2 without the two counts at the end.
        byte[] one = java.util.Arrays.copyOf(two, two.length - 8);
        ByteBuffer.wrap(one).putInt(4, 1);
        SpaceSurveySaveCodec.Saved read = SpaceSurveySaveCodec.decodeSaved(one);
        assertEquals(rows, read.rows());
        assertTrue(read.finds().isEmpty());
        assertTrue(read.surveys().isEmpty());
        assertEquals(2, SpaceSurveySaveCodec.SCHEMA);
    }

    @Test
    @DisplayName("a find naming an unknown level is a corrupt file, set aside, never half read")
    void corruptFind() throws Exception {
        byte[] good = SpaceSurveySaveCodec.encode(saved(withSurveyAhead()));
        String text = new String(good, java.nio.charset.StandardCharsets.ISO_8859_1);
        int at = text.indexOf("RESOLVED");
        byte[] bad = good.clone();
        bad[at] = 'X';
        Files.createDirectories(directory);
        Files.write(directory.resolve(FileSpaceSurveyStore.FILE), bad);
        assertEquals(FileSpaceSurveyStore.Outcome.SET_ASIDE, new FileSpaceSurveyStore(directory).load().outcome());
    }
}
