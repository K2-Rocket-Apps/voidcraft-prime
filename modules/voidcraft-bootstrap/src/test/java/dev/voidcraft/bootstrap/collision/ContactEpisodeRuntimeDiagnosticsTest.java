package dev.voidcraft.bootstrap.collision;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.collision.CollisionWitnessTracker;
import dev.voidcraft.model.collision.CollisionConfig;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ContactEpisodeRuntimeDiagnosticsTest {
    @TempDir Path directory;

    @Test
    void liveRuntimeCountsTheWitnessReportAndResetDoesNotChangeTheBook() {
        var runtime = ContactEpisodeRuntime.open(directory, List.of(), 1).orElseThrow();
        var report = new CollisionWitnessTracker.Report(List.of(),
                Map.of(CollisionWitnessTracker.Reason.STALE_FRAME, 2), 3, 7, 11, 0, 0, List.of(), 0, 0, List.of());
        runtime.observe(report, 2, CollisionConfig.GATES_OFF, ship -> true);
        runtime.recordTick(1_000_000, 50_000_000);
        String before = String.join("\n", runtime.stats(false));
        assertTrue(before.contains("candidate-pairs=3"));
        assertTrue(before.contains("sweeps=7"));
        assertTrue(before.contains("STALE_FRAME=2"));
        assertTrue(before.contains("2.0000%"));
        var snapshot = runtime.book().snapshot();
        String after = String.join("\n", runtime.stats(true));
        assertTrue(after.contains("candidate-pairs=0"));
        assertTrue(snapshot.open().equals(runtime.book().snapshot().open()));
    }
}
