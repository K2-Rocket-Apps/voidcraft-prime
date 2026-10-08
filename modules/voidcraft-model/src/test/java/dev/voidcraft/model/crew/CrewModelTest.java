package dev.voidcraft.model.crew;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRoles;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #44's versioned schemas and state machines, pinned. */
class CrewModelTest {

    private static final ShipKey SHIP = new ShipKey(7L);
    private static final ActorKey ACTOR = new ActorKey(9L);

    private static CrewTask posted() {
        return CrewTask.posted(new CrewTaskId(1L), SHIP, StationRoles.HELM, new CrewWork.StationOrder(
                StationCommandKinds.HELM_SET_THROTTLE, CommandTarget.NONE,
                new CommandPayload.HelmThrottlePayload(300, false)), CrewPriority.of(500, 200), Optional.empty(),
                CrewReachability.REACHABLE, "order:1", 4L, 10L);
    }

    @Test
    @DisplayName("the task state machine is exactly the table ADR-0112 D3 draws")
    void stateTable() {
        assertEquals(EnumSet.of(CrewTaskState.RESERVED, CrewTaskState.CANCELLED), next(CrewTaskState.OPEN));
        assertEquals(EnumSet.of(CrewTaskState.EXECUTING, CrewTaskState.OPEN, CrewTaskState.WAITING_RETRY,
                CrewTaskState.CANCELLED), next(CrewTaskState.RESERVED));
        assertEquals(EnumSet.of(CrewTaskState.COMPLETED, CrewTaskState.WAITING_RETRY, CrewTaskState.FAILED,
                CrewTaskState.RESERVED, CrewTaskState.OPEN, CrewTaskState.CANCELLED), next(CrewTaskState.EXECUTING));
        assertEquals(EnumSet.of(CrewTaskState.OPEN, CrewTaskState.FAILED, CrewTaskState.CANCELLED),
                next(CrewTaskState.WAITING_RETRY));
        for (CrewTaskState terminal : List.of(CrewTaskState.COMPLETED, CrewTaskState.FAILED, CrewTaskState.CANCELLED)) {
            assertTrue(terminal.terminal());
            assertTrue(next(terminal).isEmpty());
        }
        assertEquals(EnumSet.of(CrewTaskState.RESERVED, CrewTaskState.EXECUTING),
                EnumSet.copyOf(java.util.Arrays.stream(CrewTaskState.values()).filter(CrewTaskState::held).toList()));
    }

    private static Set<CrewTaskState> next(CrewTaskState from) {
        Set<CrewTaskState> next = EnumSet.noneOf(CrewTaskState.class);
        for (CrewTaskState to : CrewTaskState.values()) {
            if (from.canMoveTo(to)) {
                next.add(to);
            }
        }
        return next;
    }

    @Test
    @DisplayName("a task names an assignee exactly while held and an end reason exactly once ended")
    void taskInvariants() {
        CrewTask open = posted();
        assertThrows(IllegalStateException.class, () -> open.moved(CrewTaskState.EXECUTING, Optional.of(ACTOR), 11L),
                "OPEN cannot skip reservation");
        assertThrows(IllegalArgumentException.class, () -> open.moved(CrewTaskState.RESERVED, Optional.empty(), 11L));
        CrewTask held = open.moved(CrewTaskState.RESERVED, Optional.of(ACTOR), 11L);
        assertThrows(IllegalArgumentException.class, () -> held.moved(CrewTaskState.OPEN, Optional.of(ACTOR), 12L));
        CrewTask reopened = held.moved(CrewTaskState.OPEN, Optional.empty(), 12L);
        assertEquals(12L, reopened.openSinceTick(), "becoming available again restarts the wait");
        CrewTask done = reopened.ended(CrewTaskState.CANCELLED, CrewReason.ORDER_CANCELLED);
        assertThrows(IllegalStateException.class, () -> done.moved(CrewTaskState.OPEN, Optional.empty(), 13L));
        assertThrows(IllegalArgumentException.class, () -> reopened.ended(CrewTaskState.OPEN, CrewReason.APPLIED));
    }

    @Test
    @DisplayName("the revision moves when the work or its place changes, not its priority, reachability or version")
    void revision() {
        CrewTask task = posted();
        assertSame(task, task.reported(task.work(), task.priority(), task.location(), task.reachability(), 4L));
        CrewTask bumped = task.reported(task.work(), task.priority(), task.location(), task.reachability(), 5L);
        assertEquals(0L, bumped.revision());
        assertEquals(5L, bumped.sourceVersion());
        CrewTask rescored = bumped.reported(task.work(), CrewPriority.of(900, 200), task.location(),
                CrewReachability.BLOCKED, 6L);
        assertEquals(0L, rescored.revision(), "the same order or repair, scored differently: an answer still counts");
        assertEquals(CrewPriority.of(900, 200), rescored.priority());
        CrewTask moved = rescored.reported(task.work(), rescored.priority(),
                Optional.of(new BlockCell(9, 9, 9)), rescored.reachability(), 7L);
        assertEquals(1L, moved.revision());
    }

    @Test
    @DisplayName("an outcome's fault is present exactly when it was refused or interrupted")
    void outcomes() {
        assertTrue(CrewOutcome.applied(1L).applied());
        assertTrue(CrewOutcome.inProgress(1L).pending());
        assertFalse(CrewOutcome.refused("X", true, 1L).applied());
        assertThrows(IllegalArgumentException.class, () -> new CrewOutcome(CrewReason.APPLIED, "X", false, 1L));
        assertThrows(IllegalArgumentException.class, () -> new CrewOutcome(CrewReason.REFUSED, "", false, 1L));
    }

    @Test
    @DisplayName("the knowledge a crew contact can carry names no ship and no spoof flag")
    void contactCarriesNoTruth() {
        Set<String> components = new java.util.TreeSet<>();
        for (var component : CrewContact.class.getRecordComponents()) {
            components.add(component.getName() + ":" + component.getType().getSimpleName());
            assertFalse(component.getType() == ShipKey.class, "a contact may not name a ship");
        }
        assertEquals(Set.of("ageTicks:int", "confidencePermille:int", "fields:int", "state:ContactState",
                "tier:ScanTier", "token:long"), components);
        assertThrows(IllegalArgumentException.class, () -> new CrewView(ACTOR, SHIP, false,
                List.of(), List.of(new CrewContact(1L, dev.voidcraft.model.sensor.ContactState.TRACKED,
                        dev.voidcraft.model.sensor.ScanTier.values()[0], 500, 0, 0)), 1L),
                "an unloaded ship's view is empty");
    }

    @Test
    @DisplayName("actors carry 1 to 8 roles in a stable order, and a reassignment bumps their revision")
    void actors() {
        CrewActor actor = new CrewActor(ACTOR, SHIP, Set.of(StationRoles.TACTICAL, StationRoles.HELM), Set.of(),
                CrewActorState.ACTIVE, 0L, 1L);
        assertEquals(List.of(StationRoles.HELM, StationRoles.TACTICAL), List.copyOf(actor.roles()));
        assertThrows(IllegalArgumentException.class, () -> new CrewActor(ACTOR, SHIP, Set.of(), Set.of(),
                CrewActorState.ACTIVE, 0L, 1L));
        assertEquals(1L, actor.reassigned(Set.of(StationRoles.HELM), Set.of()).assignmentRevision());
    }

    @Test
    @DisplayName("the policy validates, and its backoff doubles to a cap")
    void policy() {
        CrewPolicy policy = CrewPolicy.standard();
        assertEquals(20, policy.backoffTicks(1));
        assertEquals(40, policy.backoffTicks(2));
        assertEquals(400, policy.backoffTicks(30));
        assertThrows(IllegalArgumentException.class, () -> policy.withActorsPlannedPerTick(0));
    }
}
