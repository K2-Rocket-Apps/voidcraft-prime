package dev.voidcraft.domain.repair;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairRequest;
import dev.voidcraft.model.repair.RepairResult;
import dev.voidcraft.model.repair.RepairStatus;
import dev.voidcraft.model.repair.RepairTarget;
import dev.voidcraft.model.repair.RepairTaskId;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #33 section 8's sixth required family and section 9's performance clause: a repair burst
 * is bounded work, and nothing in the loop scans every damaged block on every tick.
 *
 * <p>These are structural bounds, not absolute timings. ADR-0003's absolute budgets are blocked on
 * a reference host this repository does not have, so asserting milliseconds here would produce a
 * number that means whatever the CI runner felt like that morning. What <em>is</em> falsifiable
 * without a reference host is the shape of the work: commits per tick never exceed the configured
 * budget, retained state never exceeds its configured bound however hard the ingress is hammered,
 * and the cost of a tick is a function of <em>active</em> actions rather than of how many damaged
 * cells the ship is carrying. Each of those would fail loudly on a per-tick full scan.
 */
class RepairBurstBenchmarkTest {

    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(77L), new ShipEpoch(1L));
    private static final ActorKey CREW = new ActorKey(700L);
    private static final BlockTypeId HULL = new BlockTypeId("voidcraft", "hull_plating");

    @Test
    @DisplayName("a burst of ready repairs commits at the configured budget and drains in order")
    void aBurstDrainsAtItsBudgetRatherThanInOneTick() {
        RepairTuning tuning = RepairTuning.defaults();
        int budget = tuning.maxCommitsPerTick();
        int actions = tuning.maxActiveActions();
        RepairFixtures fixtures = fixtures();
        List<RepairActionKey> keys = startMany(fixtures, actions);
        fixtures.repairs().advance(new TickStamp(3L));
        fixtures.repairs().advance(new TickStamp(4L));

        int committed = 0;
        int ticks = 0;
        long tick = 5L;
        while (committed < actions) {
            fixtures.repairs().advance(new TickStamp(tick));
            int thisTick = fixtures.repairs().commit(new TickStamp(tick));
            assertTrue(thisTick <= budget,
                    "tick " + tick + " committed " + thisTick + ", above the budget of " + budget);
            committed += thisTick;
            ticks++;
            tick++;
            if (ticks > actions) {
                throw new AssertionError("the burst never drained; committed " + committed);
            }
        }

        assertEquals(actions, committed);
        assertEquals((actions + budget - 1) / budget, ticks,
                "a burst must take exactly as many ticks as its budget implies");
        assertEquals(actions, fixtures.inventory().consumedCount());
        for (RepairActionKey key : keys) {
            assertEquals(RepairStatus.COMPLETED, fixtures.repairs().resultOf(key).orElseThrow().status());
        }
    }

    @Test
    @DisplayName("an idle tick over a large damaged backlog does no per-task work")
    void anIdleTickCostsNothingPerOutstandingTask() {
        RepairFixtures fixtures = fixtures();
        int backlog = RepairTuning.defaults().maxTasksPerShip();
        for (int index = 0; index < backlog; index++) {
            report(fixtures, new BlockCell(index, 0, 0));
        }
        assertEquals(backlog, fixtures.repairs().tasks(SHIP).size());

        int validationsBefore = fixtures.access().validations();
        for (long tick = 10L; tick < 110L; tick++) {
            fixtures.repairs().advance(new TickStamp(tick));
            assertEquals(0, fixtures.repairs().commit(new TickStamp(tick)));
        }

        assertEquals(validationsBefore, fixtures.access().validations(),
                "a hundred ticks over a full backlog with nobody working must validate nothing; "
                        + "any growth here is a per-damaged-block scan");
        assertTrue(fixtures.blocks().committed().isEmpty());
    }

    @Test
    @DisplayName("tick cost tracks active actions, not the size of the damage backlog")
    void perTickWorkScalesWithActiveActionsNotWithTheBacklog() {
        int active = 8;
        RepairFixtures small = fixtures();
        List<RepairActionKey> smallKeys = startMany(small, active);
        RepairFixtures large = fixtures();
        // Fill every slot the active actions below will not need, so the backlog is as large as
        // the bound allows and startMany still finds headroom for its own cells.
        for (int index = 0; index < RepairTuning.defaults().maxTasksPerShip() - active; index++) {
            report(large, new BlockCell(index, 0, 0));
        }
        List<RepairActionKey> largeKeys = startMany(large, active);
        assertEquals(smallKeys.size(), largeKeys.size());

        int smallBefore = small.access().validations();
        int largeBefore = large.access().validations();
        for (long tick = 3L; tick < 23L; tick++) {
            small.repairs().advance(new TickStamp(tick));
            large.repairs().advance(new TickStamp(tick));
        }

        assertEquals(small.access().validations() - smallBefore,
                large.access().validations() - largeBefore,
                "a ship carrying a full backlog must cost exactly what a nearly clean one costs "
                        + "for the same number of crew actually working");
    }

    @Test
    @DisplayName("hammering the work-order ingress cannot grow retained state past its bound")
    void aFloodedTaskIngressStaysWithinItsRetainedBound() {
        RepairTuning tuning = RepairTuning.defaults();
        RepairFixtures fixtures = fixtures();
        int minted = 0;
        for (int round = 0; round < 4; round++) {
            for (int index = 0; index < tuning.maxTasksPerShip(); index++) {
                if (report(fixtures, new BlockCell(index, 1, round)) != null) {
                    minted++;
                }
            }
        }

        assertEquals(tuning.maxTasksPerShip(), minted,
                "exactly the bound may be minted, however many distinct cells are reported");
        assertEquals(tuning.maxTasksPerShip(), fixtures.repairs().tasks(SHIP).size(),
                "retained work orders must sit exactly on the per-ship bound under flood");
    }

    @Test
    @DisplayName("hammering the action ingress cannot escrow past the active-action bound")
    void aFloodedActionIngressStaysWithinItsEscrowBound() {
        RepairTuning tuning = RepairTuning.defaults();
        int attempts = tuning.maxActiveActions() * 2;
        // Deliberately sized so every attempt has a real task to name: a flood that runs out of
        // work orders first would exercise the task cap again and say nothing about escrow.
        assertTrue(attempts <= tuning.maxTasksPerShip(),
                "this case needs more task headroom than actions it intends to start");
        RepairFixtures fixtures = fixtures();
        int started = 0;
        int refused = 0;
        for (int index = 0; index < attempts; index++) {
            BlockCell cell = new BlockCell(index, 2, 0);
            RepairTaskId task = report(fixtures, cell);
            assertTrue(task != null, "the fixture must still have task headroom at " + index);
            RepairResult result = fixtures.repairs().start(
                    new RepairRequest(new RepairActionKey(CREW, 5_000L + index), task,
                            new RepairTarget.Block(cell)),
                    new TickStamp(2L));
            if (result.status() == RepairStatus.REFUSED) {
                assertEquals(RepairFaultCode.TASK_BUSY, result.fault().orElseThrow(),
                        "the bound must refuse by name rather than by silence");
                refused++;
            } else {
                started++;
            }
        }

        assertEquals(tuning.maxActiveActions(), started,
                "exactly the bound may be admitted concurrently");
        assertEquals(attempts - tuning.maxActiveActions(), refused);
        assertEquals(tuning.maxActiveActions(), fixtures.inventory().reservationCount(),
                "and escrow must be held for exactly those, not for the refused ones");
    }

    @Test
    @DisplayName("the retained result window is bounded, so replay memory cannot grow without end")
    void settledResultsAreRetainedWithinABoundedWindow() {
        RepairTuning tuning = RepairTuning.defaults();
        RepairFixtures fixtures = fixtures();
        int settled = tuning.retainedResults() + 32;
        for (int index = 0; index < settled; index++) {
            // A target mismatch settles immediately without escrow, so this measures the result
            // window alone rather than dragging the whole work loop through it.
            fixtures.repairs().start(
                    new RepairRequest(
                            new RepairActionKey(CREW, 9_000L + index),
                            new RepairTaskId(999_000L + index),
                            new RepairTarget.Block(new BlockCell(index, 3, 0))),
                    new TickStamp(2L));
        }

        int stillKnown = 0;
        for (int index = 0; index < settled; index++) {
            if (fixtures.repairs().resultOf(new RepairActionKey(CREW, 9_000L + index)).isPresent()) {
                stillKnown++;
            }
        }

        assertTrue(stillKnown <= tuning.retainedResults(),
                "retained results must stay inside the configured window, was " + stillKnown);
        assertTrue(fixtures.repairs().resultOf(new RepairActionKey(CREW, 9_000L + settled - 1)).isPresent(),
                "the most recent results are the ones a reconnecting client actually replays");
    }

    private static RepairFixtures fixtures() {
        return RepairFixtures.hull(SHIP, new BlockCell(-1, -1, -1), HULL);
    }

    private static RepairTaskId report(RepairFixtures fixtures, BlockCell cell) {
        return fixtures.repairs().report(
                SHIP, RepairKind.HULL_SEAL, new RepairTarget.Block(cell), "damage:burst",
                new TickStamp(1L)).orElse(null);
    }

    private static List<RepairActionKey> startMany(RepairFixtures fixtures, int count) {
        List<RepairActionKey> keys = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            BlockCell cell = new BlockCell(index, 9, 0);
            RepairTaskId task = report(fixtures, cell);
            if (task == null) {
                throw new AssertionError(
                        "the fixture ran out of task headroom at " + index + " of " + count);
            }
            RepairActionKey key = new RepairActionKey(CREW, 100_000L + index);
            fixtures.repairs().start(
                    new RepairRequest(key, task, new RepairTarget.Block(cell)), new TickStamp(2L));
            keys.add(key);
        }
        return keys;
    }
}
