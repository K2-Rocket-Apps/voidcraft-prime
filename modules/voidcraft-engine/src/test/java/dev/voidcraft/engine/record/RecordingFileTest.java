package dev.voidcraft.engine.record;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.force.Gravity;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A recording read back from a file is the recording that was written, to the last bit. */
class RecordingFileTest {

    private static CrashRecording record(String title, double speed) {
        MaterialTable table = LabTables.named("B");
        LabHull hull = LabHull.box("box", LabTables.block("voidcraft:hull_plating"), 3, 2, 5);
        EngineRegion region = new EngineRegion(RegionConfig.STANDARD, table, GroundSource.space(),
                List.of(Gravity.DOWN));
        BodyStart start = BodyStart.hull(new BodyId(7), hull.with(table), new BodyMotion(
                new WorldPoint(0.1, 0.2, -1e-9), Rotation.IDENTITY, new WorldVector(1.0 / 3.0, 0, speed),
                new WorldVector(0.7, 0.1, 0)));
        region.add(start);
        CrashRecording.Recorder recorder = new CrashRecording.Recorder(title, region)
                .body(new RecordedBody("a ship with a \"name\" and\nspaces", start));
        for (int step = 0; step < 20; step++) {
            if (step == 8) {
                region.removeCell(new BodyId(7), new BlockCell(1, 1, 4));
            }
            recorder.step(region.step(StepInput.NONE));
        }
        return recorder.finish();
    }

    @Test
    void thePhaseTwoWriterHasNoImpactCellBeforeTheContactRule(@TempDir Path folder) throws IOException {
        Path file = folder.resolve("old.gz");
        // Written by the original phase two codec. The answer follows cellsLost immediately.
        String line = "step 5 0 0 1 5 1 1 2 7 HULL 0x0.0p0 0x0.0p0 0x0.0p0 0x0.0p0 0x1.0p0 0x0.0p0 "
                + "0x1.0p2 0x1.0p3 0x1.4p3 0x1.4p2 'voidcraft 'hull_plating 'voidcraft 'hull_plating "
                + "3 BREAKS BREAKS false 0x1.999999999999ap-3 0x1.999999999999ap-1";
        try (var out = new GZIPOutputStream(Files.newOutputStream(file))) {
            out.write(("voidcraft-crash 1\n" + line + "\n").getBytes(StandardCharsets.UTF_8));
        }
        var old = assertDoesNotThrow(() -> RecordingFile.read(file));
        var patch = old.steps().get(0).patches().get(0);
        assertEquals(3, patch.cellsLost());
        assertTrue(patch.impact().isEmpty());
        assertEquals(0.2, patch.answer().firstShare());
        assertEquals(0.8, patch.answer().secondShare());
    }

    @Test
    void aRamPreservesImpactBlocksAndTheWorkOutsideThePatchLimit(@TempDir Path folder) throws IOException {
        var table = LabTables.named("B");
        var hull = LabHull.box("box", LabTables.block("voidcraft:hull_plating"), 6, 6, 8);
        // Keep only one named surface so a second contact has to survive the round trip in the sum.
        var config = new RegionConfig(1, 3, 15, 2_000, 200_000L, 800_000L, 4_000, 1);
        var region = new EngineRegion(config, table, GroundSource.space(), List.of());
        var recorder = new CrashRecording.Recorder("ram", region);
        for (int id : List.of(1, 2)) {
            var pose = BodyMotion.still(new WorldPoint(0, 0, id == 1 ? -9 : 0), Rotation.IDENTITY);
            var start = BodyStart.hull(new BodyId(id), hull.with(table),
                    pose.moving(new WorldVector(0, 0, id == 1 ? 30 : 0)));
            region.add(start);
            recorder.body(new RecordedBody("box" + id, start));
        }
        for (int index = 0; index < 12; index++) {
            recorder.step(region.step(StepInput.NONE));
        }
        var file = folder.resolve("ram.gz");
        var original = recorder.finish();
        RecordingFile.write(original, file);
        var read = RecordingFile.read(file);
        assertEquals(original.steps(), read.steps());
        var hit = read.steps().stream().filter(s -> !s.patches().isEmpty()).findFirst().orElseThrow();
        assertEquals(hit.patches().size(), hit.groups().get(0).count());
        assertEquals(List.of(new BodyId(1), new BodyId(2)), hit.groups().get(0).members());
        assertTrue(hit.patches().get(0).impact().isPresent());
        assertTrue(hit.groups().get(0).rest().patches() > 0);
        assertTrue(hit.groups().get(0).rest().crushing() > 0);
    }

    @Test
    void whatIsReadIsWhatWasWritten(@TempDir Path folder) {
        CrashRecording recording = record("a box", 60);
        Path file = folder.resolve("a.crash.gz");
        assertDoesNotThrow(() -> RecordingFile.write(recording, file));
        CrashRecording read = assertDoesNotThrow(() -> RecordingFile.read(file));
        assertEquals("a box", read.title());
        assertEquals("B", read.tableName());
        assertEquals(1, read.tableVersion());
        assertEquals(recording.rows(), read.rows());
        assertEquals(recording.steps(), read.steps());
        assertEquals(1, read.bodies().size());
        assertEquals(recording.bodies().get(0).name(), read.bodies().get(0).name());
        assertEquals(RecordingFile.fingerprint(recording), RecordingFile.fingerprint(read));
        assertTrue(read.steps().stream().flatMap(step -> step.changes().stream())
                .anyMatch(change -> change instanceof Change.CellLost), "the lost block is not in it");
        assertTrue(assertDoesNotThrow(() -> Files.size(file)) < 20_000, "the file is not packed");
    }

    @Test
    void theFingerprintSeesOneBitAndNotTheTitle() {
        String sum = assertDoesNotThrow(() -> RecordingFile.fingerprint(record("a box", 60)));
        assertEquals(sum, RecordingFile.fingerprint(record("the same box", 60)));
        assertNotEquals(sum, RecordingFile.fingerprint(record("a box", Math.nextUp(60.0))));
    }
}
