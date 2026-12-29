package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** A streamed hull's forced shipyard, and its narrowing to her own chunks once she is built (ADR-0097 D3). */
class ScenarioChunkLoadTest {

    @Test
    @DisplayName("a capital hull's own 594 chunks are forced in one tick, in strips the stage takes")
    void aCapitalHullIsNarrowedInStrips() {
        FakeScenarioStage stage = new FakeScenarioStage(new FakeShipWorld());
        // Streamed into her bounds and 16 blocks round them: 35 x 20 chunks.
        ScenarioBuild.ChunkLoad load = new ScenarioBuild.ChunkLoad(-16, -16, 33 * 16 + 15, 18 * 16 + 15);
        int ticks = 0;
        while (!load.advance(stage, FakeShipWorld.OVERWORLD)) {
            ticks++;
        }
        assertEquals(35 * 20, load.chunks());

        // Built, she stands in 33 x 18 chunks: more than the stage forces in one call.
        int before = load.narrowTo(stage, FakeShipWorld.OVERWORLD, 0, 0, 33 * 16 - 1, 18 * 16 - 1);

        assertEquals(35 * 20, before);
        assertEquals(33 * 18, load.chunks());
        assertEquals(33 * 18, stage.forcedChunks());
        load.release(stage);
        assertEquals(0, stage.forcedChunks());
    }
}
