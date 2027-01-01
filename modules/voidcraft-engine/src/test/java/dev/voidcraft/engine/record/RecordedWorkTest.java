package dev.voidcraft.engine.record;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.engine.RegionView;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.contact.ContactGroup;
import dev.voidcraft.engine.contact.EnergyLine;
import dev.voidcraft.engine.contact.PatchSum;
import dev.voidcraft.engine.contact.StepLedger;
import dev.voidcraft.engine.ground.GroundWork;
import dev.voidcraft.model.space.WorldVector;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RecordedWorkTest {

    // Simulate a broken effect producer. It dropped a contact, so its patches cannot recover the original work.
    private static CrashRecording recording(double crushed, double torn, double rubbed) {
        var spent = Map.of(EnergyLine.CRUSHING, crushed, EnergyLine.TEARING, torn, EnergyLine.RUBBING, rubbed);
        var ledger = new StepLedger(crushed + torn + rubbed, 0, 0, spent, 0, WorldVector.ZERO,
                WorldVector.ZERO, WorldVector.ZERO, WorldVector.ZERO);
        var group = new ContactGroup(List.of(new BodyId(7)), ledger, List.of(), PatchSum.NONE,
                List.of(), List.of(), GroundWork.NONE);
        var step = new StepResult(new RegionView(5, new TreeMap<>()), List.of(), List.of(group), List.of());
        return new CrashRecording("ledger", "B", 1, List.of(), List.of(), List.of(RecordedStep.of(step)));
    }

    @Test
    void aLostPatchCannotAlsoEraseTheIndependentWorkMeasurement() {
        String initial = RecordingFile.fingerprint(recording(3, 5, 7));
        assertNotEquals(initial, RecordingFile.fingerprint(recording(Math.nextUp(3.0), 5, 7)));
        assertNotEquals(initial, RecordingFile.fingerprint(recording(3, Math.nextUp(5.0), 7)));
        assertNotEquals(initial, RecordingFile.fingerprint(recording(3, 5, Math.nextUp(7.0))));
    }

    @Test
    void theThreeLinesKeepTheirNamesAndBitsAcrossPlayback(@TempDir Path folder) throws IOException {
        var original = recording(3, 5, 7);
        Path file = folder.resolve("work.gz");
        RecordingFile.write(original, file);
        assertEquals(original.steps(), RecordingFile.read(file).steps());
        try (var input = new GZIPInputStream(Files.newInputStream(file))) {
            String text = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            assertEquals("voidcraft-crash 4", text.lines().findFirst().orElseThrow());
            assertEquals("step 5 0 0 0 1 7 0 0 0x0.0p0 0x0.0p0 0x0.0p0 0 1 7 1 0x1.8p1 0x1.4p2 0x1.cp2",
                    text.lines().filter(line -> line.startsWith("step ")).findFirst().orElseThrow());
        }
    }

    private static Path file(Path folder, int version, String suffix) throws IOException {
        Path file = folder.resolve("old.gz");
        String text = "voidcraft-crash " + version + "\nstep 5 0 0 0 1 7 0 1 2.0 4.0 6.0 0" + suffix + "\n";
        try (var output = new GZIPOutputStream(Files.newOutputStream(file))) {
            output.write(text.getBytes(StandardCharsets.UTF_8));
        }
        return file;
    }

    @Test
    void previousVersionsKeepTheirOmissionsWithoutInventingLedgerTotals(@TempDir Path folder) throws IOException {
        for (int version : List.of(2, 3)) {
            String members = version == 2 ? "" : " 1 7";
            var old = RecordingFile.read(file(folder, version, members));
            var group = old.steps().get(0).groups().get(0);
            assertEquals(version == 2 ? List.of() : List.of(new BodyId(7)), group.members());
            assertEquals(new PatchSum(1, 2, 4, 6, 0), group.rest());
            Path updated = folder.resolve("rewritten.gz");
            RecordingFile.write(old, updated);
            assertEquals(old.steps(), RecordingFile.read(updated).steps());
            try (var input = new GZIPInputStream(Files.newInputStream(updated))) {
                String text = new String(input.readAllBytes(), StandardCharsets.UTF_8);
                assertEquals("step 5 0 0 0 1 7 0 1 0x1.0p1 0x1.0p2 0x1.8p2 0" + (version == 2 ? " 0" : members)
                        + " 0", text.lines().filter(line -> line.startsWith("step ")).findFirst().orElseThrow());
            }
        }
    }

    @Test
    void aPartialLedgerIsNotAnOldRecording(@TempDir Path folder) throws IOException {
        for (String suffix : List.of("", " 1", " 1 3.0 5.0", " 1 NaN 0 0", " 1 3 5 -1", " 2", " 0 17")) {
            Path broken = file(folder, 4, " 1 7" + suffix);
            assertThrows(IOException.class, () -> RecordingFile.read(broken), suffix);
        }
    }
}
