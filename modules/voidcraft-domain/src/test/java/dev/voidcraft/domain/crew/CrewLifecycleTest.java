package dev.voidcraft.domain.crew;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.crew.CrewActor;
import dev.voidcraft.model.crew.CrewActorState;
import dev.voidcraft.model.crew.CrewDecision;
import dev.voidcraft.model.crew.CrewOutcome;
import dev.voidcraft.model.crew.CrewReason;
import dev.voidcraft.model.crew.CrewShipSnapshot;
import dev.voidcraft.model.crew.CrewTask;
import dev.voidcraft.model.crew.CrewTaskId;
import dev.voidcraft.model.crew.CrewTaskState;
import dev.voidcraft.model.crew.CrewWork;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.StationRoles;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #44's lifecycle cases: reassign, death, disconnect, unload, retirement, and restart. */
class CrewLifecycleTest {

    private static CrewRig busyRig() {
        CrewRig rig = new CrewRig();
        rig.answer = attempt -> CrewOutcome.inProgress(attempt.issuedTick());
        return rig;
    }

    @Test
    @DisplayName("a reassigned actor gives up work it can no longer do, and a capable actor takes it")
    void reassign() {
        CrewRig rig = busyRig();
        CrewActor first = rig.enlist(StationRoles.HELM);
        CrewTaskId order = rig.post(CrewRig.throttle("order:1", 300, 500));
        rig.steps(2);
        assertEquals(first.actor(), rig.crew.task(order).orElseThrow().assignee().orElseThrow());
        CrewActor second = rig.enlist(StationRoles.HELM);
        assertTrue(rig.crew.reassign(first.actor(), Set.of(StationRoles.TACTICAL), Set.of(), rig.tick()));
        assertEquals(1L, rig.crew.actor(first.actor()).orElseThrow().assignmentRevision());
        assertEquals(CrewTaskState.OPEN, rig.crew.task(order).orElseThrow().state());
        assertTrue(rig.stoodDown.contains(first.actor()));
        rig.steps(2);
        assertEquals(second.actor(), rig.crew.task(order).orElseThrow().assignee().orElseThrow());
        assertTrue(rig.crew.journal(CrewRig.SHIP).stream().anyMatch(entry -> entry.kind()
                == CrewDecision.Kind.RELEASED && entry.reason() == CrewReason.ASSIGNMENT_CHANGED));
    }

    @Test
    @DisplayName("a reassignment that keeps the role keeps the work")
    void reassignKeepingRole() {
        CrewRig rig = busyRig();
        CrewActor helm = rig.enlist(StationRoles.HELM);
        CrewTaskId order = rig.post(CrewRig.throttle("order:1", 300, 500));
        rig.steps(2);
        rig.crew.reassign(helm.actor(), Set.of(StationRoles.HELM, StationRoles.TACTICAL), Set.of(), rig.tick());
        assertEquals(helm.actor(), rig.crew.task(order).orElseThrow().assignee().orElseThrow());
    }

    @Test
    @DisplayName("death and disconnect release what the actor held; resuming puts them back on the roster")
    void deathAndDisconnect() {
        for (CrewActorState lost : List.of(CrewActorState.SUSPENDED, CrewActorState.DISCONNECTED)) {
            CrewRig rig = busyRig();
            CrewActor gone = rig.enlist(StationRoles.HELM);
            CrewTaskId order = rig.post(CrewRig.throttle("order:1", 300, 500));
            rig.steps(2);
            CrewActor spare = rig.enlist(StationRoles.HELM);
            assertTrue(rig.crew.suspend(gone.actor(), lost, rig.tick()));
            assertEquals(lost, rig.crew.actor(gone.actor()).orElseThrow().state());
            assertTrue(rig.crew.pendingOf(gone.actor()).isEmpty());
            rig.steps(2);
            assertEquals(spare.actor(), rig.crew.task(order).orElseThrow().assignee().orElseThrow(), lost.name());
            assertTrue(rig.crew.resume(gone.actor(), rig.tick()));
            assertTrue(rig.crew.actor(gone.actor()).orElseThrow().active());
            assertFalse(rig.crew.resume(gone.actor(), rig.tick()), "already active");
        }
    }

    @Test
    @DisplayName("a dismissed actor's work goes back to the board and their identity is not reused")
    void dismiss() {
        CrewRig rig = busyRig();
        CrewActor gone = rig.enlist(StationRoles.HELM);
        CrewTaskId order = rig.post(CrewRig.throttle("order:1", 300, 500));
        rig.steps(2);
        assertTrue(rig.crew.dismiss(gone.actor(), rig.tick()));
        assertEquals(CrewTaskState.OPEN, rig.crew.task(order).orElseThrow().state());
        CrewActor next = rig.enlist(StationRoles.HELM);
        assertTrue(next.actor().value() > gone.actor().value());
    }

    @Test
    @DisplayName("an unloaded ship keeps her board and crew, holds nothing, plans nothing; loading resumes her")
    void unloadAndReload() {
        CrewRig rig = busyRig();
        CrewActor helm = rig.enlist(StationRoles.HELM);
        CrewTaskId order = rig.post(CrewRig.throttle("order:1", 300, 500));
        rig.steps(2);
        rig.crew.shipInactive(CrewRig.SHIP, rig.tick());
        rig.unloaded.add(CrewRig.SHIP);
        assertEquals(CrewTaskState.OPEN, rig.crew.task(order).orElseThrow().state());
        assertEquals(CrewReason.SHIP_UNLOADED, rig.crew.idleReason(helm.actor()).orElseThrow());
        rig.post(CrewRig.throttle("order:2", 400, 900));
        rig.steps(20);
        assertEquals(1, rig.dispatched.size(), "nothing is planned for an unloaded ship");
        assertEquals(2, rig.crew.tasksOf(CrewRig.SHIP).size());
        rig.unloaded.remove(CrewRig.SHIP);
        rig.crew.shipActive(CrewRig.SHIP, rig.tick());
        rig.steps(2);
        assertEquals(2, rig.dispatched.size());
        assertEquals(400, rig.throttles().get(1), "the more urgent order first");
    }

    @Test
    @DisplayName("a retired ship's crew and work are forgotten and her durable state is marked for deletion")
    void retire() {
        CrewRig rig = busyRig();
        rig.enlist(StationRoles.HELM);
        rig.post(CrewRig.throttle("order:1", 300, 500));
        rig.steps(2);
        rig.crew.shipRetired(CrewRig.SHIP, rig.tick());
        assertTrue(rig.crew.actorsOf(CrewRig.SHIP).isEmpty());
        assertTrue(rig.crew.tasksOf(CrewRig.SHIP).isEmpty());
        assertEquals(Set.of(CrewRig.SHIP), rig.crew.retiredShips());
        rig.crew.acknowledgeRetired(Set.of(CrewRig.SHIP));
        assertTrue(rig.crew.retiredShips().isEmpty());
    }

    @Test
    @DisplayName("a restart restores roster and board, reopens held work, rebases ticks, and reserves identities")
    void restart() {
        CrewRig before = busyRig();
        CrewActor helm = before.enlist(StationRoles.HELM);
        before.enlistWith(CrewRig.SPLICER, StationRoles.DAMAGE_CONTROL);
        before.steps(10);
        CrewTaskId held = before.post(CrewRig.throttle("order:held", 300, 900));
        CrewTaskId waiting = before.post(CrewRig.throttle("order:waiting", 200, 100));
        before.steps(2);
        assertEquals(CrewTaskState.EXECUTING, before.crew.task(held).orElseThrow().state());
        List<CrewShipSnapshot> saved = before.crew.snapshotDirty(before.tick());
        assertEquals(1, saved.size());
        CrewShipSnapshot snapshot = saved.get(0);
        assertTrue(snapshot.tasks().stream().noneMatch(task -> task.state().held()),
                "nothing is saved as held: the seat it was held through does not survive");
        before.crew.acknowledge(saved);
        assertTrue(before.crew.snapshotDirty(before.tick()).isEmpty(), "acknowledged state is clean");

        CrewRig after = busyRig();
        after.now = 3L;
        assertEquals(4, after.crew.install(snapshot, after.tick()));
        assertEquals(2, after.crew.actorsOf(CrewRig.SHIP).size());
        CrewTask restored = after.crew.task(held).orElseThrow();
        assertEquals(CrewTaskState.OPEN, restored.state());
        assertTrue(restored.assignee().isEmpty());
        assertEquals(1L, restored.openSinceTick(), "it keeps the wait it had: open at 10, rebased by -9");
        assertEquals(12L, snapshot.savedTick());
        CrewTask other = after.crew.task(waiting).orElseThrow();
        assertEquals(1L, other.createdTick(), "posted at 10, saved at 12, installed at 3: rebased by -9");
        assertEquals(1L, other.openSinceTick(), "so it has waited exactly as long as it had");
        assertTrue(after.crew.journal(CrewRig.SHIP).stream().anyMatch(entry -> entry.reason() == CrewReason.RECOVERED));
        CrewTaskId fresh = after.post(CrewRig.throttle("order:new", 500, 100));
        assertTrue(fresh.value() > Math.max(held.value(), waiting.value()), "restored task ids are not minted again");
        CrewActor newcomer = after.enlist(StationRoles.SCIENCE);
        assertTrue(newcomer.actor().value() > helm.actor().value() + 1, "restored actor ids are not minted again");
        after.steps(2);
        assertEquals(held, after.dispatched.get(0).task(), "the restored crew takes the restored work");
        assertEquals(helm.actor(), after.dispatched.get(0).actor());
    }

    @Test
    @DisplayName("what a snapshot holds that cannot be restored is journalled NOT_RESTORED with why, not dropped")
    void notRestoredIsJournalled() {
        CrewRig before = new CrewRig();
        before.enlist(StationRoles.HELM);
        before.post(CrewRig.throttle("order:clash", 300, 500));
        CrewShipSnapshot snapshot = before.crew.snapshotDirty(before.tick()).get(0);

        CrewRig after = new CrewRig();
        after.post(CrewRig.throttle("order:clash", 700, 500));
        assertEquals(1, after.crew.install(snapshot, after.tick()), "the actor is restored, the clashing task not");
        assertEquals(700, ((CommandPayload.HelmThrottlePayload) ((CrewWork.StationOrder)
                after.crew.taskBySource(CrewRig.SHIP, "order:clash").orElseThrow().work()).payload()).permille(),
                "the live task is kept");
        List<CrewDecision> journal = after.crew.journal(CrewRig.SHIP);
        assertTrue(journal.stream().anyMatch(entry -> entry.reason() == CrewReason.NOT_RESTORED
                && entry.detail().startsWith("its identity is live")), journal.toString());
    }
}
