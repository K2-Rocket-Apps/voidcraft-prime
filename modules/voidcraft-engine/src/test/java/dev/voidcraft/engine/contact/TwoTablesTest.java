package dev.voidcraft.engine.contact;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.lab.CrashLab;
import dev.voidcraft.engine.lab.CrashRun;
import dev.voidcraft.engine.lab.LabBody;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.lab.Meeting;
import dev.voidcraft.engine.lab.Scene;
import dev.voidcraft.engine.material.MaterialTables;
import dev.voidcraft.engine.record.RecordingFile;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Two versions of the table in one program. No run may see the other's weights. */
class TwoTablesTest {

    private static String crash(String table) {
        LabHull hull = LabHull.box("box", LabTables.block("voidcraft:hull_plating"), 4, 4, 10);
        CrashRun run = CrashLab.run(Scene.inSpace("two boxes", MaterialTables.named(table), List.of(
                LabBody.ship("one", hull, new BodyMotion(new WorldPoint(1.3, 0.4, -10.7), Rotation.ofAxisAngle(0, 1,
                        0, 0.1), new WorldVector(0, 0, 60), WorldVector.ZERO)),
                LabBody.ship("two", hull, BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY))),
                List.of(new Meeting("one", Optional.of("two"), new WorldVector(0, 0, 1))), 300));
        assertTrue(run.report().blocksLost() > 10, run.report()::text);
        return RecordingFile.fingerprint(run.recording());
    }

    @Test
    void oneAfterTheOther() {
        String today = crash("today");
        String heavy = crash("C");
        assertNotEquals(today, heavy);
        assertEquals(today, crash("today"));
        assertEquals(heavy, crash("C"));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 4, 8})
    void sideBySide(int threads) throws Exception {
        String today = crash("today");
        String heavy = crash("C");
        ExecutorService workers = Executors.newFixedThreadPool(threads);
        try {
            List<Future<String>> runs = new ArrayList<>();
            for (int run = 0; run < 16; run++) {
                String table = run % 2 == 0 ? "today" : "C";
                runs.add(workers.submit(() -> crash(table)));
            }
            for (int run = 0; run < 16; run++) {
                assertEquals(run % 2 == 0 ? today : heavy, runs.get(run).get());
            }
        } finally {
            workers.shutdownNow();
        }
    }
}
