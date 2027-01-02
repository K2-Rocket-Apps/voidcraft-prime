package dev.voidcraft.diagnostics.bugreport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.bugreport.BugTraceEvent;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.station.StationSession;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ServerBugTraceTest {

    private static final UUID PILOT = UUID.fromString("00000000-0000-0000-0000-000000000011");
    private static final UUID OTHER = UUID.fromString("00000000-0000-0000-0000-000000000022");
    private static final ShipKey SHIP = new ShipKey(5);

    private final ServerBugTrace trace = new ServerBugTrace();

    @Test
    void anUnusedActionCannotCrossIntoTheNextRecording() {
        assertTrue(trace.start(PILOT, true, ServerBugTrace.Scope.NORMAL, 1));
        trace.action(PILOT, 77);
        trace.stop(PILOT, 1);
        trace.nextBatch(PILOT, 1);
        trace.endTick();
        assertTrue(trace.start(PILOT, true, ServerBugTrace.Scope.NORMAL, 2));
        assertEquals(0, trace.beginButton(PILOT, BugTraceEvent.builder("server.button", 2)));
    }

    @Test
    void aPressIsJoinedToItsSubmitAndItsDrain() {
        assertTrue(trace.start(PILOT, true, ServerBugTrace.Scope.NORMAL, 10));
        trace.action(PILOT, 77);
        long action = trace.beginButton(PILOT, BugTraceEvent.builder("server.button", 11).put("button", 32));
        trace.submitted(envelope(3, 9), accepted(3, 9),
                Optional.of(session(3, PILOT, StationAccessMode.PHYSICAL)), 11);
        trace.endButton();
        trace.drained(List.of(new CommandAcknowledgement(new SessionKey(3, 1), 9,
                StationCommandKinds.POWER_REQUEST_BREAKER, CommandStatus.REJECTED,
                Optional.of(StationFaultCode.NO_CONTROL_LEASE), 12, 1)), 12);
        List<BugTraceEvent> batch = trace.nextBatch(PILOT, 12);
        assertEquals(77, action);
        assertEquals(List.of("server.started", "server.button", "server.submit", "server.drain"),
                batch.stream().map(BugTraceEvent::kind).toList());
        assertEquals(77, batch.get(1).actionId());
        assertEquals(77, batch.get(2).actionId());
        assertEquals("press", batch.get(2).field("attributed"));
        assertEquals("9", batch.get(3).field("sequence"));
        assertEquals("NO_CONTROL_LEASE", batch.get(3).field("reason"));
    }

    @Test
    void anotherPlayersAndServerSeatsCommandsAreNotTraced() {
        trace.start(PILOT, true, ServerBugTrace.Scope.NORMAL, 1);
        trace.nextBatch(PILOT, 1);
        trace.submitted(envelope(4, 1), accepted(4, 1), Optional.of(session(4, OTHER, StationAccessMode.PHYSICAL)), 2);
        trace.submitted(envelope(5, 1), accepted(5, 1), Optional.of(session(5, PILOT, StationAccessMode.SERVER)), 2);
        trace.submitted(envelope(6, 1), accepted(6, 1), Optional.empty(), 2);
        trace.drained(List.of(accepted(4, 1)), 3);
        assertTrue(trace.nextBatch(PILOT, 3).isEmpty());
    }

    @Test
    void anUnauthorizedPlayerIsToldWhyAndRecordsNothing() {
        assertFalse(trace.start(OTHER, false, ServerBugTrace.Scope.NORMAL, 1));
        assertFalse(trace.recording(OTHER));
        trace.submitted(envelope(4, 1), accepted(4, 1), Optional.of(session(4, OTHER, StationAccessMode.PHYSICAL)), 2);
        List<BugTraceEvent> batch = trace.nextBatch(OTHER, 2);
        assertEquals(1, batch.size());
        assertEquals("server.refused", batch.get(0).kind());
        assertTrue(batch.get(0).field("reason").contains("permission level 4"));
        assertTrue(trace.nextBatch(OTHER, 3).isEmpty());
    }

    /** The tag and its press are two packets: a tick may end between them. */
    @Test
    void aTagThatCameJustBeforeATickEndedReachesItsPress() {
        trace.start(PILOT, true, ServerBugTrace.Scope.NORMAL, 1);
        trace.action(PILOT, 549);
        trace.endTick();
        assertEquals(549, trace.beginButton(PILOT, BugTraceEvent.builder("server.button", 2)));
        trace.endButton();
        assertEquals(0, trace.beginButton(PILOT, BugTraceEvent.builder("server.button", 2)));
    }

    /**
     * A held player's report of their feet is tagged and leaves just ahead of a click, so two tags can come before the
     * one press: it takes the last, its own, and the client must send that one last.
     */
    @Test
    void aPressTakesTheLastTagThatCameBeforeIt() {
        trace.start(PILOT, true, ServerBugTrace.Scope.NORMAL, 1);
        trace.action(PILOT, 273);
        trace.action(PILOT, 274);
        assertEquals(274, trace.beginButton(PILOT, BugTraceEvent.builder("server.button", 1)));
        trace.endButton();
    }

    @Test
    void aTagNotUsedByTheEndOfTheNextTickAttributesNothing() {
        trace.start(PILOT, true, ServerBugTrace.Scope.NORMAL, 1);
        trace.action(PILOT, 5);
        trace.endTick();
        trace.endTick();
        assertEquals(0, trace.beginButton(PILOT, BugTraceEvent.builder("server.button", 2)));
        trace.endButton();
        trace.action(PILOT, 6);
        trace.submitted(envelope(3, 2), accepted(3, 2), Optional.of(session(3, PILOT, StationAccessMode.PHYSICAL)), 2);
        BugTraceEvent submit = trace.nextBatch(PILOT, 2).get(2);
        assertEquals(6, submit.actionId());
        assertEquals("order", submit.field("attributed"));
    }

    @Test
    void overflowIsCountedAndReportedNeverBlocking() {
        trace.start(PILOT, true, ServerBugTrace.Scope.NORMAL, 1);
        for (int index = 0; index < ServerBugTrace.MAX_QUEUED + 100; index++) {
            trace.record(PILOT, BugTraceEvent.builder("server.log", 1).put("line", "x".repeat(400)).build());
        }
        List<BugTraceEvent> all = new ArrayList<>();
        for (int round = 0; round < 100 && !trace.withQueued().isEmpty(); round++) {
            List<BugTraceEvent> batch = trace.nextBatch(PILOT, 2);
            assertTrue(batch.size() <= 64);
            all.addAll(batch);
        }
        assertEquals(ServerBugTrace.MAX_QUEUED + 1, all.size());
        BugTraceEvent overflow = all.stream().filter(event -> event.kind().equals("server.overflow")).findFirst()
                .orElseThrow();
        assertEquals("101", overflow.field("dropped"));
    }

    @Test
    void stopSendsTheRestThenForgets() {
        trace.start(PILOT, true, ServerBugTrace.Scope.DETAILED, 1);
        assertEquals(Optional.of(ServerBugTrace.Scope.DETAILED), trace.scope(PILOT));
        trace.stop(PILOT, 2);
        trace.record(PILOT, BugTraceEvent.builder("server.log", 2).build());
        List<BugTraceEvent> batch = trace.nextBatch(PILOT, 2);
        assertEquals(List.of("server.started", "server.stopped"), batch.stream().map(BugTraceEvent::kind).toList());
        assertFalse(trace.anyRecording());
    }

    @Test
    void atMostEightRecordAtOnce() {
        for (int index = 0; index < ServerBugTrace.MAX_RECORDERS; index++) {
            assertTrue(trace.start(new UUID(0, 100 + index), true, ServerBugTrace.Scope.NORMAL, 1));
        }
        assertFalse(trace.start(PILOT, true, ServerBugTrace.Scope.NORMAL, 1));
        assertTrue(trace.nextBatch(PILOT, 1).get(0).field("reason").contains("already recording"));
    }

    private static CommandEnvelope envelope(long session, long sequence) {
        return new CommandEnvelope(new SessionKey(session, 1), sequence, StationCommandKinds.POWER_REQUEST_BREAKER,
                new ShipHandle(SHIP, ShipEpoch.INITIAL), new StationId(2), new CommandTarget.None(),
                new CommandPayload.BreakerPayload(true));
    }

    private static CommandAcknowledgement accepted(long session, long sequence) {
        return new CommandAcknowledgement(new SessionKey(session, 1), sequence,
                StationCommandKinds.POWER_REQUEST_BREAKER, CommandStatus.ACCEPTED, Optional.empty(), 1, 1);
    }

    private static StationSession session(long session, UUID player, StationAccessMode access) {
        ActorKey actor = ActorKeys.fromUuid(player);
        return new StationSession(new SessionKey(session, 1), actor, SHIP, new StationId(2), StationRoles.TACTICAL,
                access, SessionState.values()[0], 0, 0);
    }
}
