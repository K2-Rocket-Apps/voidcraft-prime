package dev.voidcraft.model.lifesupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0107 D3: the server's ledger of one player's suit tank, which writes to the item once a second
 * and must neither create nor destroy air when the suit is swapped or moved between writes.
 */
class SuitTankLedgerTest {

    /** A suit item: just its recorded tank level. */
    private static final class Suit {
        int level;

        Suit(int level) {
            this.level = level;
        }
    }

    /** One player wearing one of the given suits, mirroring how the server hook drives the ledger. */
    private static final class Wearer {
        final SuitTankLedger ledger = new SuitTankLedger();
        Suit worn;
        boolean wornStillLive;

        void wear(Suit next) {
            if (worn != null && wornStillLive) {
                ledger.writeTo().ifPresent(level -> worn.level = level);
            }
            ledger.wear(worn != null && wornStillLive, next == null ? VacuumExposure.NO_TANK : next.level)
                    .ifPresent(level -> next.level = level);
            worn = next;
            wornStillLive = true;
        }

        /** The worn stack was copied away by a move: the tracked object is now empty. */
        void copiedAway() {
            wornStillLive = false;
        }

        VacuumExposure.Step tick(boolean breathable, boolean sealed) {
            VacuumExposure.Step step = ledger.breathe(breathable, sealed);
            if (wornStillLive && worn != null) {
                ledger.dueWrite().ifPresent(level -> worn.level = level);
            }
            return step;
        }
    }

    @Test
    @DisplayName("worn in vacuum, the tank drains one tick a tick and reaches the item at least once a second")
    void drainsAndWrites() {
        Wearer player = new Wearer();
        Suit suit = new Suit(VacuumExposure.TANK_CAPACITY_TICKS);
        player.wear(suit);
        for (int i = 0; i < 100; i++) {
            player.tick(false, true);
        }
        assertEquals(VacuumExposure.TANK_CAPACITY_TICKS - 100, player.ledger.tankTicks());
        assertTrue(suit.level <= VacuumExposure.TANK_CAPACITY_TICKS - 100 + SuitTankLedger.WRITE_EVERY_TICKS);
    }

    @Test
    @DisplayName("two suits swapped every four ticks in vacuum still drain: total air falls one tick a tick")
    void rapidSwapDrains() {
        // A review found that swapping two suit chest pieces faster than the once-a-second write meant
        // neither ever drained: each swap copied the stack with its last written level.
        Wearer player = new Wearer();
        Suit a = new Suit(3000);
        Suit b = new Suit(3000);
        player.wear(a);
        for (int i = 0; i < 400; i++) {
            if (i % 4 == 0) {
                player.copiedAway();
                player.wear(i % 8 == 0 ? b : a);
            }
            player.tick(false, true);
        }
        int held = player.ledger.tankTicks();
        int other = player.worn == a ? b.level : a.level;
        assertEquals(6000 - 400, held + other, "air is conserved across the swaps");
    }

    @Test
    @DisplayName("a suit moved to the inventory and back carries its true level, not a stale one")
    void moveAndReturn() {
        Wearer player = new Wearer();
        Suit suit = new Suit(5000);
        player.wear(suit);
        for (int i = 0; i < 15; i++) {
            player.tick(false, true);
        }
        player.copiedAway();
        player.wear(null);
        player.wear(suit);
        assertEquals(5000 - 15, player.ledger.tankTicks());
    }

    @Test
    @DisplayName("refilling between writes is not lost to a swap either")
    void refillConserved() {
        Wearer player = new Wearer();
        Suit suit = new Suit(0);
        player.wear(suit);
        for (int i = 0; i < 10; i++) {
            player.tick(true, true);
        }
        player.copiedAway();
        player.wear(suit);
        assertEquals(10 * (VacuumExposure.TANK_CAPACITY_TICKS / VacuumExposure.REFILL_TICKS),
                player.ledger.tankTicks());
    }

    @Test
    @DisplayName("an unworn tank is no tank, and nothing is written when nothing changed")
    void noTank() {
        SuitTankLedger ledger = new SuitTankLedger();
        assertEquals(VacuumExposure.NO_TANK, ledger.tankTicks());
        assertFalse(ledger.dueWrite().isPresent());
        for (int i = 0; i < VacuumExposure.GRACE_TICKS; i++) {
            assertFalse(ledger.breathe(false, false).damage());
        }
        assertTrue(ledger.breathe(false, false).damage(), "no suit, no air, past the grace");
        assertFalse(ledger.dueWrite().isPresent(), "and still nothing to write");
    }
}
