package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

/** Issue #43: the chunks a destination is prepared over, before the hull and her riders are put there. */
class WarpPreparationTest {

    @Test
    void aHullsChunksCoverEveryBlockOfHerAcrossChunkEdges() {
        // A hull in the shipyard, west of its origin: her blocks touch three chunks across and two along.
        List<ChunkPos> chunks = WarpRuntime.hullChunks(dev.voidcraft.model.space.BlockRegion.between(
                new dev.voidcraft.model.space.BlockCell(-17, 120, 30),
                        new dev.voidcraft.model.space.BlockCell(0, 140, 32)));
        assertEquals(6, chunks.size());
        assertTrue(chunks.containsAll(List.of(new ChunkPos(-2, 1), new ChunkPos(-1, 1), new ChunkPos(0, 1),
                new ChunkPos(-2, 2), new ChunkPos(-1, 2), new ChunkPos(0, 2))), chunks.toString());
    }

    @Test
    void aHullAtRestNeedsOnlyHerOwnChunk() {
        assertEquals(List.of(new ChunkPos(0, 0)), WarpRuntime.trackChunks(5, 5, 0, 0));
    }

    @Test
    void theTrackFollowsHerCoastWithoutGapsOrRepeats() {
        // 30 m/s down +x for TRACK_SECONDS.
        List<ChunkPos> track = WarpRuntime.trackChunks(0.5, 0.5, 30, 0);
        assertEquals(new ChunkPos(0, 0), track.get(0));
        int last = (int) Math.floor((0.5 + 30 * WarpRuntime.TRACK_SECONDS) / 16);
        assertEquals(new ChunkPos(last, 0), track.get(track.size() - 1));
        assertEquals(track.size(), new HashSet<>(track).size());
        for (int i = 1; i < track.size(); i++) {
            ChunkPos a = track.get(i - 1);
            ChunkPos b = track.get(i);
            assertTrue(Math.abs(a.x - b.x) <= 1 && Math.abs(a.z - b.z) <= 1, "neighbours: " + a + " " + b);
        }
    }

    @Test
    void aDiagonalTrackGoesBothWays() {
        List<ChunkPos> track = WarpRuntime.trackChunks(4_915_147, -4_915_147, 84.85, -84.85);
        ChunkPos first = track.get(0);
        ChunkPos last = track.get(track.size() - 1);
        assertTrue(last.x > first.x && last.z < first.z, first + " -> " + last);
    }

    @Test
    void theRadiusCoversTheHullAndAMarginAndIsCapped() {
        assertEquals(WarpRuntime.PREPARE_MARGIN_CHUNKS, WarpRuntime.prepareRadiusChunks(0));
        assertEquals(3 + WarpRuntime.PREPARE_MARGIN_CHUNKS, WarpRuntime.prepareRadiusChunks(40));
        assertEquals(WarpRuntime.PREPARE_MAX_RADIUS_CHUNKS, WarpRuntime.prepareRadiusChunks(10_000));
    }
}
