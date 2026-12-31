package dev.voidcraft.domain.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The open transport windows (ADR-0156, plan section 12.3). */
class TransportWindowLedgerTest {

    private static final ShipKey SHIP = new ShipKey(5);

    @Test
    void tacticalCanCloseOnlyItsOwnManualRegionOnce() {
        var ledger = new TransportWindowLedger();
        var other = new ShipKey(11);
        var manual = new TransportWindowLedger.Window(SHIP, ShieldRegion.AFT, 0, 100);
        var bound = new TransportWindowLedger.Window(SHIP, ShieldRegion.PORT, 0, 200,
                java.util.Optional.of(new TransportWindowLedger.Binding(other,
                        new dev.voidcraft.model.component.ComponentKey(3))));
        ledger.open(manual);
        ledger.open(bound);
        assertTrue(ledger.closeManual(other, ShieldRegion.AFT).isEmpty());
        assertTrue(ledger.closeManual(SHIP, ShieldRegion.PORT).isEmpty());
        assertEquals(manual, ledger.closeManual(SHIP, ShieldRegion.AFT).orElseThrow());
        assertTrue(ledger.closeManual(SHIP, ShieldRegion.AFT).isEmpty());
        assertTrue(ledger.isOpen(SHIP, ShieldRegion.PORT, 50));
        assertEquals(java.util.List.of(bound), ledger.closeDue(200));
    }

    @Test
    @DisplayName("a window is open until its closing tick, a later one extends it, and it closes once")
    void openExtendClose() {
        TransportWindowLedger ledger = new TransportWindowLedger();
        ledger.open(new TransportWindowLedger.Window(SHIP, ShieldRegion.PORT, 10, 50));
        assertTrue(ledger.isOpen(SHIP, ShieldRegion.PORT, 49));
        assertFalse(ledger.isOpen(SHIP, ShieldRegion.FORWARD, 20), "only its own region");
        ledger.open(new TransportWindowLedger.Window(SHIP, ShieldRegion.PORT, 30, 90));
        ledger.open(new TransportWindowLedger.Window(SHIP, ShieldRegion.PORT, 31, 40));
        assertTrue(ledger.isOpen(SHIP, ShieldRegion.PORT, 80), "extended, and a shorter one does not shorten it");
        assertTrue(ledger.closeDue(80).isEmpty());
        assertEquals(1, ledger.closeDue(90).size());
        assertFalse(ledger.isOpen(SHIP, ShieldRegion.PORT, 90));
        assertTrue(ledger.closeDue(200).isEmpty(), "closed once");
        assertTrue(ledger.windowsOf(SHIP).isEmpty());
    }

    @Test
    @DisplayName("a window for a transport closes early when it completes, aborts or is left; a Tactical one stays")
    void boundWindowsCloseWhenTheirTransportEnds() {
        TransportWindowLedger ledger = new TransportWindowLedger();
        ShipKey requester = new ShipKey(9);
        dev.voidcraft.model.component.ComponentKey core = new dev.voidcraft.model.component.ComponentKey(3);
        TransportWindowLedger.Window bound = new TransportWindowLedger.Window(SHIP, ShieldRegion.PORT, 0, 200,
                java.util.Optional.of(new TransportWindowLedger.Binding(requester, core)));
        ledger.open(bound);
        ledger.open(new TransportWindowLedger.Window(SHIP, ShieldRegion.FORWARD, 0, 200));
        java.util.concurrent.atomic.AtomicReference<java.util.Optional<dev.voidcraft.model.transporter.TransportStage>>
                stage = new java.util.concurrent.atomic.AtomicReference<>(
                        java.util.Optional.of(dev.voidcraft.model.transporter.TransportStage.LOCKED));
        java.util.function.BiFunction<ShipKey, dev.voidcraft.model.component.ComponentKey,
                java.util.Optional<dev.voidcraft.model.transporter.TransportStage>> stageOf = (ship, key) -> {
                    assertEquals(requester, ship);
                    assertEquals(core, key);
                    return stage.get();
                };
        assertTrue(ledger.closeEnded(stageOf).isEmpty(), "locked, before ENERGIZE: still waiting for it");
        stage.set(java.util.Optional.of(dev.voidcraft.model.transporter.TransportStage.ENERGIZING));
        assertTrue(ledger.closeEnded(stageOf).isEmpty(), "in its sequence");
        stage.set(java.util.Optional.of(dev.voidcraft.model.transporter.TransportStage.TARGETING));
        assertEquals(java.util.List.of(bound), ledger.closeEnded(stageOf), "its sequence left: aborted at commit");
        assertFalse(ledger.isOpen(SHIP, ShieldRegion.PORT, 1));
        assertTrue(ledger.isOpen(SHIP, ShieldRegion.FORWARD, 1), "the Tactical window waits for its own time");

        ledger.open(bound);
        stage.set(java.util.Optional.of(dev.voidcraft.model.transporter.TransportStage.COMPLETED));
        assertEquals(java.util.List.of(bound), ledger.closeEnded(stageOf), "completed");
        ledger.open(bound);
        stage.set(java.util.Optional.of(dev.voidcraft.model.transporter.TransportStage.CANCELLED));
        assertEquals(java.util.List.of(bound), ledger.closeEnded(stageOf), "cancelled");
        ledger.open(bound);
        stage.set(java.util.Optional.empty());
        assertEquals(java.util.List.of(bound), ledger.closeEnded(stageOf), "nothing chosen any more");
        assertTrue(ledger.closeEnded(stageOf).isEmpty(), "closed once");
    }
}
