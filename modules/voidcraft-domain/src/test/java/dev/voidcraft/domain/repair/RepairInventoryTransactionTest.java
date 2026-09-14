package dev.voidcraft.domain.repair;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairRequest;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairStatus;
import dev.voidcraft.model.repair.RepairTarget;
import dev.voidcraft.model.repair.RepairTaskId;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Issue #33 section 8's fifth required family, and acceptance criterion 5: the material
 * transaction is atomic, idempotent, and rolls back on every defined failure.
 *
 * <p>The ledger below records every call the system makes on the inventory port in order, so a
 * case can assert not only the end state but that the server never reached for the crew's
 * inventory twice, consumed something it had not escrowed, or refunded a reservation it had
 * already spent.
 */
class RepairInventoryTransactionTest {

    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(41L), new ShipEpoch(1L));
    private static final ActorKey CREW = new ActorKey(201L);
    private static final BlockCell CELL = new BlockCell(2, 2, 2);
    private static final BlockTypeId HULL = new BlockTypeId("voidcraft", "hull_plating");

    @Test
    void aSuccessfulRepairEscrowsOnceAndConsumesOnceWithNoRefundInBetween() {
        Ledger ledger = new Ledger();
        RepairFixtures fixtures = fixtures(ledger);
        RepairTaskId task = breach(fixtures);
        RepairActionKey action = new RepairActionKey(CREW, 1L);

        fixtures.repairs().start(new RepairRequest(action, task, target()), new TickStamp(2L));
        fixtures.repairs().advance(new TickStamp(3L));
        fixtures.repairs().advance(new TickStamp(4L));
        fixtures.repairs().advance(new TickStamp(5L));
        fixtures.repairs().commit(new TickStamp(5L));

        assertEquals(List.of("reserve", "consume"), ledger.calls());
        assertEquals(HULL, fixtures.blocks().typeAt(CELL));
    }

    @Test
    void theEscrowIsTakenBeforeAnyWorkHappensRatherThanAtTheMomentOfCommit() {
        Ledger ledger = new Ledger();
        RepairFixtures fixtures = fixtures(ledger);
        RepairTaskId task = breach(fixtures);

        fixtures.repairs().start(
                new RepairRequest(new RepairActionKey(CREW, 2L), task, target()), new TickStamp(2L));

        assertEquals(List.of("reserve"), ledger.calls(),
                "material is held before the crew starts working, not charged afterwards");
        assertEquals(BlockTypeId.AIR, fixtures.blocks().typeAt(CELL));
    }

    @Test
    void everyDefinedFailureRefundsExactlyOnceAndConsumesNothing() {
        record Case(String name, RepairFaultCode expected, java.util.function.Consumer<RepairFixtures> fail) {
        }
        List<Case> cases = List.of(
                new Case("protection", RepairFaultCode.PROTECTION_DENIED,
                        fixtures -> fixtures.access().refuse(RepairFaultCode.PROTECTION_DENIED)),
                new Case("range", RepairFaultCode.OUT_OF_RANGE,
                        fixtures -> fixtures.access().refuse(RepairFaultCode.OUT_OF_RANGE)),
                new Case("tool", RepairFaultCode.TOOL_MISSING,
                        fixtures -> fixtures.access().refuse(RepairFaultCode.TOOL_MISSING)),
                new Case("interruption", RepairFaultCode.INTERRUPTED,
                        fixtures -> fixtures.access().interrupt()),
                new Case("stale target", RepairFaultCode.STALE_TARGET,
                        fixtures -> fixtures.blocks().place(CELL, HULL)),
                new Case("refused commit", RepairFaultCode.COMMIT_REFUSED,
                        fixtures -> fixtures.blocks().refuseCommits()));

        for (Case scenario : cases) {
            Ledger ledger = new Ledger();
            RepairFixtures fixtures = fixtures(ledger);
            RepairTaskId task = breach(fixtures);
            RepairActionKey action = new RepairActionKey(CREW, 10L);
            fixtures.repairs().start(new RepairRequest(action, task, target()), new TickStamp(2L));
            fixtures.repairs().advance(new TickStamp(3L));

            scenario.fail().accept(fixtures);
            fixtures.repairs().advance(new TickStamp(4L));
            fixtures.repairs().advance(new TickStamp(5L));
            fixtures.repairs().advance(new TickStamp(6L));
            fixtures.repairs().commit(new TickStamp(6L));

            assertEquals(List.of("reserve", "refund"), ledger.calls(),
                    scenario.name() + " must refund the held material exactly once");
            assertEquals(RepairStatus.INTERRUPTED,
                    fixtures.repairs().resultOf(action).orElseThrow().status(), scenario.name());
            assertEquals(scenario.expected(),
                    fixtures.repairs().resultOf(action).orElseThrow().fault().orElseThrow(),
                    scenario.name() + " must keep its own name rather than collapsing into one");
        }
    }

    @Test
    void aRefusedStartNeverReachesTheInventoryPortForConsumeOrRefund() {
        Ledger ledger = new Ledger();
        RepairFixtures fixtures = fixtures(ledger);
        RepairTaskId task = breach(fixtures);
        fixtures.access().refuse(RepairFaultCode.PROTECTION_DENIED);

        fixtures.repairs().start(
                new RepairRequest(new RepairActionKey(CREW, 3L), task, target()), new TickStamp(2L));

        assertTrue(ledger.calls().isEmpty(),
                "a refusal decided before escrow must not touch the crew's inventory at all, was "
                        + ledger.calls());
    }

    @Test
    void repeatedStartsForOneActionKeyReserveOnlyOnce() {
        Ledger ledger = new Ledger();
        RepairFixtures fixtures = fixtures(ledger);
        RepairTaskId task = breach(fixtures);
        RepairActionKey action = new RepairActionKey(CREW, 4L);

        for (int attempt = 0; attempt < 5; attempt++) {
            fixtures.repairs().start(new RepairRequest(action, task, target()), new TickStamp(2L));
        }

        assertEquals(List.of("reserve"), ledger.calls(), "a retried click must not escrow five times");
    }

    @Test
    void aReplayAfterACompletedRepairNeitherConsumesNorRefundsASecondTime() {
        Ledger ledger = new Ledger();
        RepairFixtures fixtures = fixtures(ledger);
        RepairTaskId task = breach(fixtures);
        RepairActionKey action = new RepairActionKey(CREW, 5L);
        fixtures.repairs().start(new RepairRequest(action, task, target()), new TickStamp(2L));
        fixtures.repairs().advance(new TickStamp(3L));
        fixtures.repairs().advance(new TickStamp(4L));
        fixtures.repairs().advance(new TickStamp(5L));
        fixtures.repairs().commit(new TickStamp(5L));

        fixtures.repairs().start(new RepairRequest(action, task, target()), new TickStamp(6L));
        fixtures.repairs().advance(new TickStamp(7L));
        fixtures.repairs().commit(new TickStamp(7L));

        assertEquals(List.of("reserve", "consume"), ledger.calls());
    }

    @Test
    void anInterruptedActionIsNotRefundedAgainWhenTheServerLaterStops() {
        Ledger ledger = new Ledger();
        RepairFixtures fixtures = fixtures(ledger);
        RepairTaskId task = breach(fixtures);
        RepairActionKey action = new RepairActionKey(CREW, 6L);
        fixtures.repairs().start(new RepairRequest(action, task, target()), new TickStamp(2L));
        fixtures.repairs().interruptActor(CREW, RepairFaultCode.INTERRUPTED);

        assertEquals(0, fixtures.repairs().interruptAll(RepairFaultCode.SHIP_UNAVAILABLE));

        assertEquals(List.of("reserve", "refund"), ledger.calls());
    }

    @Test
    void theServerEscrowsTheExactDeclaredQuantityRatherThanAnUnboundedAmount() {
        Ledger ledger = new Ledger();
        RepairFixtures fixtures = fixtures(ledger);
        RepairTaskId task = breach(fixtures);
        RepairActionKey action = new RepairActionKey(CREW, 7L);

        fixtures.repairs().start(new RepairRequest(action, task, target()), new TickStamp(2L));

        RepairMaterial escrowed = ledger.delegate().escrowedFor(action).orElseThrow();
        assertEquals(HULL, escrowed.type());
        assertEquals(RepairTuning.defaults().recipes().get(RepairKind.HULL_SEAL).material().count(),
                escrowed.count());
        assertFalse(ledger.delegate().consumed(action));
    }

    private static RepairFixtures fixtures(Ledger ledger) {
        return RepairFixtures.hull(SHIP, CELL, BlockTypeId.AIR, ledger);
    }

    private static RepairTaskId breach(RepairFixtures fixtures) {
        return fixtures.repairs().report(
                SHIP, RepairKind.HULL_SEAL, target(), "damage:inventory", new TickStamp(1L)).orElseThrow();
    }

    private static RepairTarget.Block target() {
        return new RepairTarget.Block(CELL);
    }

    /** Records the exact order of inventory calls the repair system makes. */
    static final class Ledger implements RepairInventoryPort {

        private final List<String> calls = new ArrayList<>();
        private final RepairFixtures.TestInventory delegate = new RepairFixtures.TestInventory();

        List<String> calls() {
            return List.copyOf(calls);
        }

        RepairFixtures.TestInventory delegate() {
            return delegate;
        }

        @Override
        public Optional<RepairReservation> reserve(RepairActionKey action, RepairToolId tool, RepairMaterial material) {
            Optional<RepairReservation> reservation = delegate.reserve(action, tool, material);
            // Recorded either way. A ledger that logged only successful reservations could not
            // tell "the server never asked" from "the server asked and the stores were empty",
            // which is the whole point of the refused-start case below.
            calls.add(reservation.isPresent() ? "reserve" : "reserve-refused");
            return reservation;
        }

        @Override
        public void consume(RepairReservation reservation) {
            calls.add("consume");
            delegate.consume(reservation);
        }

        @Override
        public void refund(RepairReservation reservation) {
            calls.add("refund");
            delegate.refund(reservation);
        }
    }
}
