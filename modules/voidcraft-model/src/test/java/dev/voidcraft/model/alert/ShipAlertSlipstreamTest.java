package dev.voidcraft.model.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.bridge.AlertLevel;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * ADR-0187 C7: a break-in turns the ship to red through her one alert book, as every alert does, and gives her back
 * exactly the level her own alerts make once it lapses. Nothing of hers is set aside or overwritten.
 */
class ShipAlertSlipstreamTest {

    private static AlertLevel level(ShipAlertBook book, long tick) {
        return book.live(tick).stream().map(ShipAlert::level).max(Enum::compareTo).orElse(AlertLevel.NOMINAL);
    }

    @Test
    void aBreakInIsRedFromItsNoticeToPastTheFilmAndAnnouncedToEveryoneAboard() {
        ShipAlertKind kind = ShipAlertKind.SLIPSTREAM_BREACH;
        assertEquals(AlertLevel.CRITICAL, kind.defaultLevel());
        assertEquals(ShipAlertKind.Visibility.ANNOUNCED, kind.visibility());
        assertEquals(200, kind.lifetimeTicks(), "100 ticks of notice, the tear, and the film's 4.4 s after it");
    }

    @Test
    void herOwnLevelIsGivenBackAsItWasWhenTheBreakInLapses() {
        ShipAlertBook book = new ShipAlertBook();
        book.replaceConditions(List.of(new ShipAlertCondition(ShipAlertKind.HULL_DAMAGED, Optional.empty(),
                AlertLevel.WARNING)), 0);
        assertEquals(AlertLevel.WARNING, level(book, 0));
        book.raise(ShipAlertKind.SLIPSTREAM_BREACH, Optional.empty(), AlertLevel.CRITICAL, 10);
        assertEquals(AlertLevel.CRITICAL, level(book, 10), "red");
        assertEquals(AlertLevel.CRITICAL, level(book, 209));
        assertEquals(AlertLevel.WARNING, level(book, 210), "hers again, as it was");
        assertEquals(1, book.live(210).size(), "and only hers: no second alert is left beside it");
    }

    @Test
    void aShipAlreadyAtRedStaysRedAndKeepsHerOwnAlert() {
        ShipAlertBook book = new ShipAlertBook();
        book.replaceConditions(List.of(new ShipAlertCondition(ShipAlertKind.FIRE, Optional.empty(),
                AlertLevel.CRITICAL)), 0);
        book.raise(ShipAlertKind.SLIPSTREAM_BREACH, Optional.empty(), AlertLevel.CRITICAL, 10);
        assertEquals(ShipAlertKind.FIRE, book.live(10).get(0).kind(), "hers outranks the chase's");
        assertEquals(AlertLevel.CRITICAL, level(book, 10));
        assertEquals(List.of(ShipAlertKind.FIRE), book.live(210).stream().map(ShipAlert::kind).toList());
    }
}
