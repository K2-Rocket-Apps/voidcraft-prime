package dev.voidcraft.domain.crew;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.crew.CrewActor;
import dev.voidcraft.model.crew.CrewActorState;
import dev.voidcraft.model.crew.CrewAttempt;
import dev.voidcraft.model.crew.CrewDecision;
import dev.voidcraft.model.crew.CrewOutcome;
import dev.voidcraft.model.crew.CrewPolicy;
import dev.voidcraft.model.crew.CrewPriority;
import dev.voidcraft.model.crew.CrewReachability;
import dev.voidcraft.model.crew.CrewReason;
import dev.voidcraft.model.crew.CrewTask;
import dev.voidcraft.model.crew.CrewTaskId;
import dev.voidcraft.model.crew.CrewTaskState;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #44's deterministic scheduler cases: priority, reservation, preemption, starvation, retry, cancel. */
class CrewSchedulerTest {

    @Test
    @DisplayName("the highest-scoring open task is taken first, then the next, ties broken by task id")
    void priorityOrder() {
        CrewRig rig = new CrewRig();
        rig.enlist(StationRoles.HELM);
        rig.post(CrewRig.throttle("order:low", 100, 100));
        rig.post(CrewRig.throttle("order:high", 900, 900));
        rig.post(CrewRig.throttle("order:mid-a", 500, 500));
        rig.post(CrewRig.throttle("order:mid-b", 501, 500));
        rig.steps(6);
        assertEquals(List.of(900, 500, 501, 100), rig.throttles());
        assertTrue(rig.crew.tasksOf(CrewRig.SHIP).isEmpty(), "every applied order completed");
        assertTrue(rig.crew.endedOf(CrewRig.SHIP).stream()
                .allMatch(task -> task.state() == CrewTaskState.COMPLETED
                        && task.endReason().orElseThrow() == CrewReason.APPLIED));
    }

    @Test
    @DisplayName("a task is reserved by exactly one actor; two actors take two different tasks")
    void reservationIsExclusive() {
        CrewRig rig = new CrewRig();
        rig.answer = attempt -> CrewOutcome.inProgress(attempt.issuedTick());
        CrewActor first = rig.enlist(StationRoles.HELM);
        CrewActor second = rig.enlist(StationRoles.HELM);
        CrewTaskId only = rig.post(CrewRig.throttle("order:1", 300, 500));
        rig.steps(3);
        assertEquals(1, rig.dispatched.size(), "one task, one dispatch");
        assertEquals(first.actor(), rig.crew.task(only).orElseThrow().assignee().orElseThrow());
        assertTrue(rig.crew.reservationOf(second.actor()).isEmpty());
        CrewTaskId next = rig.post(CrewRig.throttle("order:2", 400, 100));
        rig.steps(2);
        assertEquals(second.actor(), rig.crew.task(next).orElseThrow().assignee().orElseThrow(),
                "the second actor takes the second task rather than contending for the first");
        assertEquals(2, rig.dispatched.size());
    }

    @Test
    @DisplayName("a much more urgent task preempts an action in flight; a marginally better one does not")
    void preemption() {
        CrewRig rig = new CrewRig();
        rig.answer = attempt -> CrewOutcome.inProgress(attempt.issuedTick());
        CrewActor helm = rig.enlist(StationRoles.HELM);
        CrewTaskId routine = rig.post(CrewRig.throttle("order:routine", 300, 200));
        rig.steps(2);
        assertEquals(routine, rig.crew.reservationOf(helm.actor()).orElseThrow().task());
        rig.post(CrewRig.throttle("order:marginal", 350, 300));
        rig.steps(2);
        assertEquals(routine, rig.crew.reservationOf(helm.actor()).orElseThrow().task(),
                "100 points is inside the 250-point preemption margin");
        CrewTaskId urgent = rig.post(CrewRig.throttle("order:urgent", 1000, 1000));
        rig.steps(2);
        assertEquals(urgent, rig.crew.reservationOf(helm.actor()).orElseThrow().task());
        assertEquals(CrewTaskState.OPEN, rig.crew.task(routine).orElseThrow().state(), "given back, not lost");
        assertTrue(rig.stoodDown.contains(helm.actor()), "the action in flight was stood down");
        assertTrue(rig.crew.journal(CrewRig.SHIP).stream().anyMatch(entry -> entry.kind()
                == CrewDecision.Kind.PREEMPTED && entry.task().equals(Optional.of(routine))));

        CrewRig off = new CrewRig(CrewPolicy.standard().withPreemption(false));
        off.answer = attempt -> CrewOutcome.inProgress(attempt.issuedTick());
        CrewActor steady = off.enlist(StationRoles.HELM);
        CrewTaskId kept = off.post(CrewRig.throttle("order:routine", 300, 200));
        off.steps(2);
        off.post(CrewRig.throttle("order:urgent", 1000, 1000));
        off.steps(3);
        assertEquals(kept, off.crew.reservationOf(steady.actor()).orElseThrow().task(),
                "with preemption configured off the actor finishes what it holds");
    }

    @Test
    @DisplayName("aging lets a low-priority task through a steady stream of higher ones; without it, it starves")
    void starvation() {
        assertTrue(lowTaskCompletesWithin(CrewPolicy.standard().withAging(1, 2_000), 700),
                "one point a tick overtakes 500 points within 700 ticks");
        assertFalse(lowTaskCompletesWithin(CrewPolicy.standard().withAging(1, 0), 700),
                "the same stream with aging capped at zero starves it");
    }

    private static boolean lowTaskCompletesWithin(CrewPolicy policy, int ticks) {
        CrewRig rig = new CrewRig(policy);
        rig.enlist(StationRoles.HELM);
        rig.post(CrewRig.throttle("order:low", 111, CrewPriority.of(0, 0)));
        for (int index = 0; index < ticks; index++) {
            rig.post(CrewRig.throttle("order:stream-" + index, 600, CrewPriority.of(500, 0)));
            rig.step();
            if (rig.throttles().contains(111)) {
                return true;
            }
        }
        return false;
    }

    @Test
    @DisplayName("a retryable refusal waits out a doubling backoff, then fails once retries are spent")
    void retryThenFail() {
        CrewRig rig = new CrewRig();
        rig.answer = attempt -> CrewOutcome.refused("NO_CONTROL_LEASE", true, attempt.issuedTick());
        rig.enlist(StationRoles.HELM);
        CrewTaskId order = rig.post(CrewRig.throttle("order:1", 300, 500));
        rig.step();
        assertEquals(1, rig.dispatched.size());
        CrewTask waiting = rig.crew.task(order).orElseThrow();
        assertEquals(CrewTaskState.WAITING_RETRY, waiting.state());
        assertEquals(1, waiting.attempts());
        assertEquals(rig.now + 20, waiting.notBeforeTick(), "the first backoff is the base");
        rig.steps(19);
        assertEquals(1, rig.dispatched.size(), "nothing is retried before its backoff");
        rig.steps(2000);
        assertEquals(5, rig.dispatched.size(), "five attempts in all");
        assertTrue(rig.crew.task(order).isEmpty());
        CrewTask failed = rig.crew.endedOf(CrewRig.SHIP).get(0);
        assertEquals(CrewTaskState.FAILED, failed.state());
        assertEquals(CrewReason.RETRIES_EXHAUSTED, failed.endReason().orElseThrow());
        List<Long> gaps = new ArrayList<>();
        for (int index = 1; index < rig.dispatched.size(); index++) {
            gaps.add(rig.dispatched.get(index).issuedTick() - rig.dispatched.get(index - 1).issuedTick());
        }
        assertEquals(List.of(20L, 40L, 80L, 160L), gaps, "backoff doubles, and a retry is planned the tick it reopens");
    }

    @Test
    @DisplayName("a final refusal fails the task at once")
    void finalRefusalFails() {
        CrewRig rig = new CrewRig();
        rig.answer = attempt -> CrewOutcome.refused("NO_PERMISSION", false, attempt.issuedTick());
        rig.enlist(StationRoles.HELM);
        rig.post(CrewRig.throttle("order:1", 300, 500));
        rig.steps(50);
        assertEquals(1, rig.dispatched.size());
        assertEquals(CrewReason.REFUSED, rig.crew.endedOf(CrewRig.SHIP).get(0).endReason().orElseThrow());
    }

    @Test
    @DisplayName("cancelling a task in flight stands its actor down, and the late answer is stale")
    void cancelInFlight() {
        CrewRig rig = new CrewRig();
        rig.answer = attempt -> CrewOutcome.inProgress(attempt.issuedTick());
        CrewActor helm = rig.enlist(StationRoles.HELM);
        CrewTaskId order = rig.post(CrewRig.throttle("order:1", 300, 500));
        rig.steps(2);
        CrewAttempt sent = rig.crew.pendingOf(helm.actor()).orElseThrow();
        assertTrue(rig.crew.cancel(order, rig.tick()));
        assertTrue(rig.stoodDown.contains(helm.actor()));
        assertTrue(rig.crew.pendingOf(helm.actor()).isEmpty());
        assertFalse(rig.crew.report(helm.actor(), sent.sequence(), CrewOutcome.applied(rig.now), rig.tick()),
                "an answer to a cancelled attempt changes nothing");
        assertEquals(CrewReason.ORDER_CANCELLED, rig.crew.endedOf(CrewRig.SHIP).get(0).endReason().orElseThrow());
    }

    @Test
    @DisplayName("a task whose deadline passes unserved is cancelled with that reason")
    void deadline() {
        CrewRig rig = new CrewRig();
        rig.post(CrewRig.throttle("order:1", 300, CrewPriority.of(500, 0).dueBy(30L)));
        rig.steps(30);
        assertEquals(1, rig.crew.tasksOf(CrewRig.SHIP).size(), "still live on its deadline tick");
        rig.step();
        assertEquals(CrewReason.DEADLINE_PASSED, rig.crew.endedOf(CrewRig.SHIP).get(0).endReason().orElseThrow());
    }

    @Test
    @DisplayName("an answer for a revision the source has since changed is stale; the new revision is dispatched")
    void staleRevision() {
        CrewRig rig = new CrewRig();
        rig.answer = attempt -> CrewOutcome.inProgress(attempt.issuedTick());
        CrewActor helm = rig.enlist(StationRoles.HELM);
        CrewTaskId order = rig.post(CrewRig.throttle("order:1", 300, 500));
        rig.steps(2);
        CrewAttempt first = rig.crew.pendingOf(helm.actor()).orElseThrow();
        assertEquals(0L, first.taskRevision());
        rig.crew.post(CrewRig.SHIP, CrewRig.throttle("order:1", 700, 500), rig.tick());
        assertEquals(1L, rig.crew.task(order).orElseThrow().revision(), "the work changed, so the revision moved");
        assertTrue(rig.crew.report(helm.actor(), first.sequence(), CrewOutcome.applied(rig.now), rig.tick()));
        assertTrue(rig.crew.task(order).isPresent(), "an answer to the old order does not complete the new one");
        rig.steps(2);
        CrewAttempt second = rig.crew.pendingOf(helm.actor()).orElseThrow();
        assertEquals(1L, second.taskRevision());
        assertEquals(List.of(300, 700), rig.throttles());
        assertTrue(rig.crew.journal(CrewRig.SHIP).stream()
                .anyMatch(entry -> entry.reason() == CrewReason.STALE_RESULT));
    }

    @Test
    @DisplayName("a new priority for an order in flight re-scores it: the answer still completes it, and nothing is"
            + " sent twice")
    void priorityOnlyUpdate() {
        CrewRig rig = new CrewRig();
        rig.answer = attempt -> CrewOutcome.inProgress(attempt.issuedTick());
        CrewActor helm = rig.enlist(StationRoles.HELM);
        CrewTaskId order = rig.post(CrewRig.throttle("order:1", 300, 500));
        rig.steps(2);
        CrewAttempt sent = rig.crew.pendingOf(helm.actor()).orElseThrow();
        rig.crew.post(CrewRig.SHIP, CrewRig.throttle("order:1", 300, 900), rig.tick());
        assertEquals(0L, rig.crew.task(order).orElseThrow().revision());
        assertEquals(900, rig.crew.task(order).orElseThrow().priority().urgency());
        assertTrue(rig.crew.report(helm.actor(), sent.sequence(), CrewOutcome.applied(rig.now), rig.tick()));
        rig.steps(5);
        assertEquals(List.of(300), rig.throttles(), "the order was given once");
        assertEquals(CrewReason.APPLIED, rig.crew.endedOf(CrewRig.SHIP).get(0).endReason().orElseThrow());
        assertTrue(rig.crew.journal(CrewRig.SHIP).stream().noneMatch(entry -> entry.reason()
                == CrewReason.SOURCE_CHANGED), "and a re-score is not journalled as changed work");
    }

    @Test
    @DisplayName("work an actor can do is found behind any run of work nobody can do, or that it cannot")
    void workIsNotHiddenBehindIneligibleHeads() {
        CrewRig rig = new CrewRig();
        RepairToolId welder = new RepairToolId("voidcraft", "hull_welder");
        for (int index = 0; index < 40; index++) {
            rig.post(CrewRig.conduit("dc:seal-" + index, index, 1_000, Optional.empty(), CrewReachability.REACHABLE));
            rig.post(CrewRig.conduit("dc:weld-" + index, 100 + index, 990, Optional.of(welder),
                    CrewReachability.REACHABLE));
            rig.post(CrewRig.conduit("dc:cut-" + index, 200 + index, 1_000, Optional.of(CrewRig.SPLICER),
                    CrewReachability.BLOCKED));
        }
        CrewTaskId doable = rig.post(CrewRig.conduit("dc:splice", 300, 10, Optional.of(CrewRig.SPLICER),
                CrewReachability.REACHABLE));
        rig.step();
        CrewActor splicer = rig.enlistWith(CrewRig.SPLICER, StationRoles.DAMAGE_CONTROL);
        rig.step();
        assertEquals(1, rig.dispatched.size(), "40 parked seals, 40 blocked cuts and 40 welds rank above it");
        assertEquals(doable, rig.dispatched.get(0).task());
        assertEquals(splicer.actor(), rig.dispatched.get(0).actor());
    }

    @Test
    @DisplayName("a source key re-posted for another role is refused: a producer's work does not change hands")
    void rePostForAnotherRole() {
        CrewRig rig = new CrewRig();
        rig.post(CrewRig.throttle("order:1", 300, 500));
        CrewTaskReport tactical = new CrewTaskReport("order:1", StationRoles.TACTICAL,
                CrewRig.throttle("order:1", 300, 500).work(), CrewPriority.of(500, 0), Optional.empty(),
                CrewReachability.REACHABLE, 1L);
        assertThrows(IllegalArgumentException.class, () -> rig.crew.post(CrewRig.SHIP, tactical, rig.tick()));
        assertEquals(StationRoles.HELM, rig.crew.taskBySource(CrewRig.SHIP, "order:1").orElseThrow().role());
    }

    @Test
    @DisplayName("parked work wakes nobody: posting work no policy can act on plans no actor")
    void parkedWorkWakesNobody() {
        CrewRig rig = new CrewRig();
        rig.enlistWith(CrewRig.SPLICER, StationRoles.DAMAGE_CONTROL);
        rig.step();
        assertEquals(0, rig.crew.queued());
        rig.post(CrewRig.conduit("dc:seal", 1, 900, Optional.empty(), CrewReachability.REACHABLE));
        rig.post(CrewRig.conduit("dc:cut", 2, 900, Optional.of(CrewRig.SPLICER), CrewReachability.BLOCKED));
        assertEquals(0, rig.crew.queued(), "nobody is woken for work nobody could take");
        rig.post(CrewRig.conduit("dc:cut", 2, 900, Optional.of(CrewRig.SPLICER), CrewReachability.REACHABLE));
        assertEquals(1, rig.crew.queued(), "and the actor is woken the moment it clears");
    }

    @Test
    @DisplayName("an answer that never comes lets the reservation lapse and the task go back to the board")
    void reservationExpiry() {
        CrewRig rig = new CrewRig();
        rig.answer = attempt -> CrewOutcome.inProgress(attempt.issuedTick());
        CrewActor helm = rig.enlist(StationRoles.HELM);
        CrewTaskId order = rig.post(CrewRig.throttle("order:1", 300, 500));
        rig.step();
        long reserved = rig.now;
        assertEquals(reserved + 200, rig.crew.reservationOf(helm.actor()).orElseThrow().expiresTick());
        rig.steps(200);
        assertEquals(1, rig.dispatched.size(), "held through its expiry tick");
        assertFalse(rig.stoodDown.contains(helm.actor()));
        rig.step();
        assertTrue(rig.stoodDown.contains(helm.actor()));
        assertTrue(rig.crew.journal(CrewRig.SHIP).stream()
                .anyMatch(entry -> entry.reason() == CrewReason.RESERVATION_EXPIRED));
        assertEquals(2, rig.dispatched.size(), "given back and re-planned the tick it lapsed");
        assertEquals(helm.actor(), rig.crew.task(order).orElseThrow().assignee().orElseThrow());
    }

    @Test
    @DisplayName("equipment, reachability and role gate who may take a task, and each rejection is named")
    void eligibility() {
        CrewRig rig = new CrewRig();
        CrewActor bare = rig.enlist(StationRoles.DAMAGE_CONTROL);
        CrewTaskId needsTool = rig.post(CrewRig.conduit("dc:1", 1, 800, Optional.of(CrewRig.SPLICER),
                CrewReachability.REACHABLE));
        rig.post(CrewRig.conduit("dc:2", 2, 900, Optional.of(CrewRig.SPLICER), CrewReachability.BLOCKED));
        rig.steps(2);
        assertTrue(rig.dispatched.isEmpty());
        List<CrewDecision> journal = rig.crew.journal(CrewRig.SHIP);
        assertTrue(journal.stream().anyMatch(entry -> entry.reason() == CrewReason.EQUIPMENT_MISSING));
        assertTrue(journal.stream().anyMatch(entry -> entry.reason() == CrewReason.UNREACHABLE));
        assertEquals(CrewReason.NO_ELIGIBLE_TASK, rig.crew.idleReason(bare.actor()).orElseThrow());
        CrewActor equipped = rig.enlistWith(CrewRig.SPLICER, StationRoles.DAMAGE_CONTROL);
        rig.steps(2);
        assertEquals(1, rig.dispatched.size());
        assertEquals(equipped.actor(), rig.dispatched.get(0).actor());
        assertEquals(needsTool, rig.dispatched.get(0).task(), "the blocked one is never offered");
    }

    @Test
    @DisplayName("damage-control work with no crew action yet is refused by name, not faked")
    void noFakeCompletion() {
        CrewRig rig = new CrewRig();
        CrewActor dc = rig.enlistWith(CrewRig.SPLICER, StationRoles.DAMAGE_CONTROL);
        rig.post(CrewRig.conduit("dc:seal", 1, 900, Optional.empty(), CrewReachability.REACHABLE));
        rig.steps(5);
        assertTrue(rig.dispatched.isEmpty());
        assertEquals(1, rig.crew.tasksOf(CrewRig.SHIP).size(), "still open: nobody pretended to do it");
        assertEquals(CrewReason.NO_ELIGIBLE_TASK, rig.crew.idleReason(dc.actor()).orElseThrow());
        assertTrue(rig.crew.journal(CrewRig.SHIP).stream()
                .anyMatch(entry -> entry.reason() == CrewReason.NO_ACTION_AVAILABLE));
    }

    @Test
    @DisplayName("the planning budget bounds how many actors are planned a tick; the rest wait their turn")
    void planningBudget() {
        CrewRig rig = new CrewRig(CrewPolicy.standard().withActorsPlannedPerTick(2));
        rig.answer = attempt -> CrewOutcome.inProgress(attempt.issuedTick());
        for (int index = 0; index < 5; index++) {
            rig.enlist(StationRoles.HELM);
            rig.post(CrewRig.throttle("order:" + index, 100 + index, 500));
        }
        rig.step();
        assertEquals(2, rig.dispatched.size());
        assertEquals(3, rig.crew.metrics(CrewRig.SHIP, rig.tick()).deferredLastTick());
        rig.steps(2);
        assertEquals(5, rig.dispatched.size(), "everyone has been planned within three ticks");
    }

    @Test
    @DisplayName("a full board refuses a new post and evicts nothing")
    void boardFull() {
        CrewRig rig = new CrewRig(CrewPolicy.standard().withCapacity(2, 4));
        rig.post(CrewRig.throttle("order:1", 100, 500));
        rig.post(CrewRig.throttle("order:2", 200, 500));
        CrewPostResult refused = rig.crew.post(CrewRig.SHIP, CrewRig.throttle("order:3", 300, 900), rig.tick());
        assertEquals(CrewPostResult.Status.REFUSED_FULL, refused.status());
        assertEquals(2, rig.crew.tasksOf(CrewRig.SHIP).size());
        assertEquals(1, rig.crew.metrics(CrewRig.SHIP, rig.tick()).refusedPosts());
        assertTrue(rig.crew.journal(CrewRig.SHIP).stream().anyMatch(entry -> entry.reason() == CrewReason.BOARD_FULL));
    }

    @Test
    @DisplayName("the same posts, answers and ticks always produce the same decisions, dispatches and board")
    void deterministic() {
        List<String> first = scripted();
        assertTrue(first.size() > 200, "the trace covers the whole run, not the journal's last entries: "
                + first.size());
        assertEquals(first, scripted());
    }

    /** Every dispatch, every journal entry as it was made, and the final board and ended list. */
    private static List<String> scripted() {
        CrewRig rig = new CrewRig();
        int[] calls = {0};
        rig.answer = attempt -> ++calls[0] % 3 == 0
                ? CrewOutcome.refused("RATE_LIMITED", true, attempt.issuedTick())
                : CrewOutcome.applied(attempt.issuedTick());
        List<String> trace = new ArrayList<>();
        long[] journalled = {-1L};
        Runnable record = () -> {
            for (CrewDecision entry : rig.crew.journal(CrewRig.SHIP)) {
                if (entry.tick() > journalled[0]) {
                    trace.add(entry.toString());
                }
            }
            journalled[0] = rig.now;
        };
        for (int index = 0; index < 4; index++) {
            rig.enlist(StationRoles.HELM);
            rig.enlistWith(CrewRig.SPLICER, StationRoles.DAMAGE_CONTROL);
        }
        for (int index = 0; index < 40; index++) {
            rig.post(CrewRig.throttle("order:" + index, 100 + index, (index * 37) % 1000));
            rig.post(CrewRig.conduit("dc:" + index, index, (index * 53) % 1000,
                    Optional.of(CrewRig.SPLICER), CrewReachability.REACHABLE));
            rig.step();
            record.run();
        }
        for (int index = 0; index < 400; index++) {
            rig.step();
            record.run();
        }
        rig.dispatched.forEach(attempt -> trace.add(attempt.toString()));
        rig.crew.tasksOf(CrewRig.SHIP).forEach(task -> trace.add(task.toString()));
        rig.crew.endedOf(CrewRig.SHIP).forEach(task -> trace.add(task.toString()));
        return trace;
    }

    @Test
    @DisplayName("an idle reason is journalled when it changes, not every time the actor looks")
    void idleOnce() {
        CrewRig rig = new CrewRig();
        CrewActor helm = rig.enlist(StationRoles.HELM);
        rig.step();
        for (int index = 0; index < 10; index++) {
            rig.crew.nudge(CrewRig.SHIP);
            rig.step();
        }
        long idles = rig.crew.journal(CrewRig.SHIP).stream()
                .filter(entry -> entry.kind() == CrewDecision.Kind.IDLE).count();
        assertEquals(1L, idles);
        assertEquals(CrewReason.NO_TASKS, rig.crew.idleReason(helm.actor()).orElseThrow());
    }

    @Test
    @DisplayName("the crew of a ship is capped and the cap is honoured")
    void crewCap() {
        CrewRig rig = new CrewRig(CrewPolicy.standard().withCapacity(8, 2));
        rig.enlist(StationRoles.HELM);
        rig.enlist(StationRoles.HELM);
        assertTrue(rig.crew.enlist(CrewRig.SHIP, Set.of(StationRoles.HELM), Set.of(), rig.tick()).isEmpty());
        assertEquals(2, rig.crew.actorsOf(CrewRig.SHIP).size());
        ActorKey first = rig.crew.actorsOf(CrewRig.SHIP).get(0).actor();
        assertTrue(first.value() > CrewSystem.ACTOR_BASE, "crew identities sit in their own range");
        assertTrue(rig.crew.actorsOf(CrewRig.SHIP).stream().allMatch(actor -> actor.state() == CrewActorState.ACTIVE));
    }
}
