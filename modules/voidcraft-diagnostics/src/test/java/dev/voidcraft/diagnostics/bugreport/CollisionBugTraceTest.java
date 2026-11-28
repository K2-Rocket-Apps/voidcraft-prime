package dev.voidcraft.diagnostics.bugreport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

import dev.voidcraft.domain.collision.ContactEpisodeBook.Event;
import dev.voidcraft.domain.collision.ContactEpisodeBook.EventKind;
import dev.voidcraft.model.collision.EpisodeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CollisionBugTraceTest {
    @Test
    void revokingPermissionDiscardsQueuedTraceButStillAllowsARefusal() {
        var recorder = new ServerBugTrace();
        UUID player = UUID.randomUUID();
        assertTrue(recorder.start(player, true, ServerBugTrace.Scope.NORMAL, 1));
        assertFalse(recorder.reauthorize(player, false));
        assertTrue(recorder.nextBatch(player, 2).isEmpty());
        assertFalse(recorder.start(player, false, ServerBugTrace.Scope.NORMAL, 3));
        assertTrue(recorder.reauthorize(player, false));
        assertTrue(recorder.nextBatch(player, 3).stream().anyMatch(e -> e.kind().equals("server.refused")));
    }

    @Test
    void openingCommitAndClosureJoinTheSameEpisodeShipsAndServerTick() {
        var id = new EpisodeId(new DimensionKey("minecraft", "overworld"), new ShipKey(7),
                Optional.of(new ShipKey(9)), 1, 4, 12, new BlockCell(0, 0, 0));
        var recorder = new ServerBugTrace();
        UUID player = UUID.randomUUID();
        assertTrue(recorder.start(player, true, ServerBugTrace.Scope.NORMAL, 100));
        for (EventKind kind : new EventKind[] {EventKind.OPENED, EventKind.COMMITTED, EventKind.RETIRED}) {
            var event = new Event(23, kind, Optional.of(id), 12, "test");
            var trace = CollisionBugTrace.event(event, 101).orElseThrow();
            assertEquals(101, trace.serverTick());
            assertEquals(id.text(), trace.field("episode"));
            assertEquals("7", trace.field("ship_a"));
            assertEquals("9", trace.field("ship_b"));
            assertEquals("23", trace.field("simulation_tick"));
            recorder.record(player, trace);
        }
        var batch = recorder.nextBatch(player, 101);
        assertEquals(3, batch.stream().filter(e -> e.kind().startsWith("server.collision_")).count());
        assertTrue(CollisionBugTrace.event(new Event(23, EventKind.DUPLICATE_FACT, Optional.of(id), 0, ""),
                101).isEmpty());
    }
}
