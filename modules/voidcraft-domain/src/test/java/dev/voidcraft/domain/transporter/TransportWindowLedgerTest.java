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
}
