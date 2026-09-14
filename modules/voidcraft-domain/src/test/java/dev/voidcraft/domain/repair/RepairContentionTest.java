package dev.voidcraft.domain.repair;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairKind;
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
import org.junit.jupiter.api.Test;

/**
 * Issue #33 section 8's fourth required family: two actors on one target, disconnect and death,
 * replayed actions, stale tasks, and the bounded-queue abuse cases acceptance criterion 7 names.
 *
 * <p>The through-line is that an action key is the unit of identity. Two crew cannot hold one
 * task, a replay of a settled key cannot repeat its physical outcome or its material cost, and a
 * client that spams the ingress cannot grow server state past its configured bound.
 */
class RepairContentionTest {

    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(21L), new ShipEpoch(4L));
    private static final ActorKey ALICE = new ActorKey(101L);
    private static final ActorKey BOB = new ActorKey(102L);
    private static final BlockCell BREACH = new BlockCell(3, 1, 2);
    private static final BlockTypeId HULL = new BlockTypeId("voidcraft", "hull_plating");

    @Test
    void theSecondClientIsRefusedWhileTheFirstHoldsTheTaskAndMayTakeItOverAfterwards() {
        RepairFixtures fixtures = fixtures();
        RepairTaskId task = breach(fixtures, 1L);
        RepairActionKey alice = new RepairActionKey(ALICE, 1L);
        RepairActionKey bob = new RepairActionKey(BOB, 1L);

        assertEquals(RepairStatus.STARTED,
                fixtures.repairs().start(new RepairRequest(alice, task, target()), new TickStamp(2L)).status());
        RepairResult contended = fixtures.repairs().start(
                new RepairRequest(bob, task, target()), new TickStamp(2L));

        assertEquals(RepairStatus.REFUSED, contended.status());
        assertEquals(RepairFaultCode.TASK_BUSY, contended.fault().orElseThrow());
        assertEquals(1, fixtures.inventory().reservationCount(), "only the holder may escrow material");
        assertFalse(fixtures.inventory().held(bob));

        // Alice walks away; the work order survives and Bob can now take it.
        fixtures.repairs().interruptActor(ALICE, RepairFaultCode.INTERRUPTED);
        RepairActionKey bobAgain = new RepairActionKey(BOB, 2L);
        assertEquals(RepairStatus.STARTED,
                fixtures.repairs().start(new RepairRequest(bobAgain, task, target()), new TickStamp(3L)).status());
        assertTrue(fixtures.inventory().refunded(alice), "the abandoning actor must be refunded exactly once");
    }

    @Test
    void twoClientsRacingTheSameTickProduceOneCommittedBlockAndOneSpentMaterial() {
        RepairFixtures fixtures = fixtures();
        RepairTaskId task = breach(fixtures, 2L);
        RepairActionKey alice = new RepairActionKey(ALICE, 10L);
        RepairActionKey bob = new RepairActionKey(BOB, 10L);

        fixtures.repairs().start(new RepairRequest(alice, task, target()), new TickStamp(2L));
        fixtures.repairs().start(new RepairRequest(bob, task, target()), new TickStamp(2L));
        fixtures.repairs().advance(new TickStamp(3L));
        fixtures.repairs().advance(new TickStamp(4L));
        fixtures.repairs().advance(new TickStamp(5L));
        int committed = fixtures.repairs().commit(new TickStamp(5L));

        assertEquals(1, committed, "one task may commit once, however many clients asked");
        assertEquals(1, fixtures.blocks().committed().size());
        assertEquals(1, fixtures.inventory().consumedCount());
        assertTrue(fixtures.inventory().consumed(alice));
        assertFalse(fixtures.inventory().held(bob));
    }

    @Test
    void aDisconnectedOrDeadActorLosesEveryActionAndIsRefundedOnceForEach() {
        RepairFixtures fixtures = fixtures();
        RepairTaskId first = breach(fixtures, 3L);
        RepairTaskId second = fixtures.repairs().report(
                SHIP, RepairKind.HULL_SEAL, new RepairTarget.Block(new BlockCell(9, 9, 9)),
                "damage:second", new TickStamp(1L)).orElseThrow();
        RepairActionKey one = new RepairActionKey(ALICE, 20L);
        RepairActionKey two = new RepairActionKey(ALICE, 21L);
        RepairActionKey other = new RepairActionKey(BOB, 20L);
        fixtures.repairs().start(new RepairRequest(one, first, target()), new TickStamp(2L));
        fixtures.repairs().start(
                new RepairRequest(two, second, new RepairTarget.Block(new BlockCell(9, 9, 9))), new TickStamp(2L));

        int interrupted = fixtures.repairs().interruptActor(ALICE, RepairFaultCode.INTERRUPTED);

        assertEquals(2, interrupted);
        assertEquals(2, fixtures.inventory().refundCount());
        assertTrue(fixtures.inventory().refunded(one));
        assertTrue(fixtures.inventory().refunded(two));
        assertFalse(fixtures.inventory().held(other), "an untouched actor must not be affected");
        assertEquals(2, fixtures.repairs().tasks(SHIP).size(), "the physical work still needs doing");
    }

    @Test
    void aShutdownInterruptsEveryActiveActionAndRefundsEveryHeldReservation() {
        RepairFixtures fixtures = fixtures();
        RepairTaskId task = breach(fixtures, 4L);
        RepairActionKey alice = new RepairActionKey(ALICE, 30L);
        fixtures.repairs().start(new RepairRequest(alice, task, target()), new TickStamp(2L));

        assertEquals(1, fixtures.repairs().interruptAll(RepairFaultCode.SHIP_UNAVAILABLE));

        assertEquals(RepairFaultCode.SHIP_UNAVAILABLE,
                fixtures.repairs().resultOf(alice).orElseThrow().fault().orElseThrow());
        assertTrue(fixtures.inventory().refunded(alice));
        assertEquals(BlockTypeId.AIR, fixtures.blocks().typeAt(BREACH));
    }

    @Test
    void replayingACompletedActionReturnsTheSameResultWithoutRepeatingTheRepairOrTheCost() {
        RepairFixtures fixtures = fixtures();
        RepairTaskId task = breach(fixtures, 5L);
        RepairActionKey alice = new RepairActionKey(ALICE, 40L);
        fixtures.repairs().start(new RepairRequest(alice, task, target()), new TickStamp(2L));
        fixtures.repairs().advance(new TickStamp(3L));
        fixtures.repairs().advance(new TickStamp(4L));
        fixtures.repairs().advance(new TickStamp(5L));
        fixtures.repairs().commit(new TickStamp(5L));
        RepairResult settled = fixtures.repairs().resultOf(alice).orElseThrow();

        RepairResult replay = fixtures.repairs().start(new RepairRequest(alice, task, target()), new TickStamp(6L));
        fixtures.repairs().advance(new TickStamp(7L));
        fixtures.repairs().commit(new TickStamp(7L));

        assertEquals(settled, replay, "a replayed completed key must return its immutable result");
        assertEquals(1, fixtures.blocks().committed().size(), "a replay must not commit a second plan");
        assertEquals(1, fixtures.inventory().consumedCount(), "a replay must not spend a second material");
        assertEquals(HULL, fixtures.blocks().typeAt(BREACH));
    }

    @Test
    void anActionNamingACompletedOrUnknownTaskIsRefusedRatherThanResurrectingIt() {
        RepairFixtures fixtures = fixtures();
        RepairTaskId task = breach(fixtures, 6L);
        RepairActionKey alice = new RepairActionKey(ALICE, 50L);
        fixtures.repairs().start(new RepairRequest(alice, task, target()), new TickStamp(2L));
        fixtures.repairs().advance(new TickStamp(3L));
        fixtures.repairs().advance(new TickStamp(4L));
        fixtures.repairs().advance(new TickStamp(5L));
        fixtures.repairs().commit(new TickStamp(5L));

        RepairResult stale = fixtures.repairs().start(
                new RepairRequest(new RepairActionKey(BOB, 51L), task, target()), new TickStamp(6L));

        assertEquals(RepairStatus.REFUSED, stale.status());
        assertEquals(RepairFaultCode.UNKNOWN_TASK, stale.fault().orElseThrow());
        assertEquals(1, fixtures.blocks().committed().size());
    }

    @Test
    void anActionWhoseTargetDisagreesWithItsServerIssuedTaskIsRefused() {
        RepairFixtures fixtures = fixtures();
        RepairTaskId task = breach(fixtures, 7L);

        RepairResult mismatched = fixtures.repairs().start(
                new RepairRequest(
                        new RepairActionKey(ALICE, 60L), task, new RepairTarget.Block(new BlockCell(0, 0, 0))),
                new TickStamp(2L));

        assertEquals(RepairStatus.REFUSED, mismatched.status());
        assertEquals(RepairFaultCode.TASK_TARGET_MISMATCH, mismatched.fault().orElseThrow());
        assertEquals(0, fixtures.inventory().reservationCount());
    }

    @Test
    void repeatedReportsForOneTargetReuseItsWorkOrderRatherThanGrowingTheQueue() {
        RepairFixtures fixtures = fixtures();

        RepairTaskId first = breach(fixtures, 8L);
        RepairTaskId again = breach(fixtures, 9L);
        RepairTaskId third = breach(fixtures, 10L);

        assertSame(first, again);
        assertSame(first, third);
        assertEquals(1, fixtures.repairs().tasks(SHIP).size());
    }

    @Test
    void theServerStopsMintingWorkOrdersAtItsConfiguredPerShipBoundInsteadOfGrowing() {
        RepairFixtures fixtures = fixtures();
        int limit = RepairTuning.defaults().maxTasksPerShip();

        for (int index = 0; index < limit; index++) {
            assertTrue(fixtures.repairs().report(
                    SHIP,
                    RepairKind.HULL_SEAL,
                    new RepairTarget.Block(new BlockCell(index, 40, 0)),
                    "damage:flood",
                    new TickStamp(1L)).isPresent());
        }

        assertTrue(fixtures.repairs().report(
                SHIP,
                RepairKind.HULL_SEAL,
                new RepairTarget.Block(new BlockCell(limit, 40, 0)),
                "damage:flood",
                new TickStamp(1L)).isEmpty(), "the queue must refuse rather than exceed its bound");
        assertEquals(limit, fixtures.repairs().tasks(SHIP).size());
    }

    @Test
    void theServerStopsAdmittingConcurrentActionsAtItsConfiguredBoundAndEscrowsNothingExtra() {
        RepairFixtures fixtures = fixtures();
        int limit = RepairTuning.defaults().maxActiveActions();
        for (int index = 0; index < limit; index++) {
            BlockCell cell = new BlockCell(index, 50, 0);
            RepairTaskId task = fixtures.repairs().report(
                    SHIP, RepairKind.HULL_SEAL, new RepairTarget.Block(cell), "damage:active",
                    new TickStamp(1L)).orElseThrow();
            fixtures.repairs().start(
                    new RepairRequest(new RepairActionKey(ALICE, 1_000L + index), task, new RepairTarget.Block(cell)),
                    new TickStamp(2L));
        }
        BlockCell overflow = new BlockCell(limit, 50, 0);
        RepairTaskId extra = fixtures.repairs().report(
                SHIP, RepairKind.HULL_SEAL, new RepairTarget.Block(overflow), "damage:active",
                new TickStamp(1L)).orElseThrow();
        RepairActionKey denied = new RepairActionKey(BOB, 9_000L);

        RepairResult result = fixtures.repairs().start(
                new RepairRequest(denied, extra, new RepairTarget.Block(overflow)), new TickStamp(2L));

        assertEquals(RepairStatus.REFUSED, result.status());
        assertEquals(RepairFaultCode.TASK_BUSY, result.fault().orElseThrow());
        assertEquals(limit, fixtures.inventory().reservationCount());
        assertFalse(fixtures.inventory().held(denied));
    }

    @Test
    void aTickCommitsNoMoreRepairsThanItsConfiguredBudgetAndFinishesTheRestNextTick() {
        RepairFixtures fixtures = fixtures();
        int budget = RepairTuning.defaults().maxCommitsPerTick();
        int ready = budget + 3;
        for (int index = 0; index < ready; index++) {
            BlockCell cell = new BlockCell(index, 60, 0);
            RepairTaskId task = fixtures.repairs().report(
                    SHIP, RepairKind.HULL_SEAL, new RepairTarget.Block(cell), "damage:burst",
                    new TickStamp(1L)).orElseThrow();
            fixtures.repairs().start(
                    new RepairRequest(new RepairActionKey(ALICE, 2_000L + index), task, new RepairTarget.Block(cell)),
                    new TickStamp(2L));
        }
        fixtures.repairs().advance(new TickStamp(3L));
        fixtures.repairs().advance(new TickStamp(4L));
        fixtures.repairs().advance(new TickStamp(5L));

        assertEquals(budget, fixtures.repairs().commit(new TickStamp(5L)));

        fixtures.repairs().advance(new TickStamp(6L));
        assertEquals(ready - budget, fixtures.repairs().commit(new TickStamp(6L)));
        assertEquals(ready, fixtures.blocks().committed().size());
        assertEquals(ready, fixtures.inventory().consumedCount());
    }

    private static RepairFixtures fixtures() {
        return RepairFixtures.hull(SHIP, BREACH, BlockTypeId.AIR);
    }

    private static RepairTaskId breach(RepairFixtures fixtures, long sequence) {
        return fixtures.repairs().report(
                SHIP, RepairKind.HULL_SEAL, target(), "damage:" + sequence, new TickStamp(1L)).orElseThrow();
    }

    private static RepairTarget.Block target() {
        return new RepairTarget.Block(BREACH);
    }
}
