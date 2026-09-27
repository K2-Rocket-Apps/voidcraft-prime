package dev.voidcraft.domain.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.alert.ShipAlert;
import dev.voidcraft.model.alert.ShipAlertCondition;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.alert.ShipAlertSubject;
import dev.voidcraft.model.alert.ShipAlertView;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #161's per-ship home for alerts: occurrences land on the ship they name, a ship holds a
 * book only while it has something live to say, and ships that leave the active set are forgotten,
 * so the map stays bounded by the ships currently in trouble.
 */
class ShipAlertSystemTest {

    private static final ShipKey FIRST = new ShipKey(1L);
    private static final ShipKey SECOND = new ShipKey(2L);
    private static final Optional<ShipAlertSubject> PORT = Optional.of(ShipAlertSubject.region(ShieldRegion.PORT));

    private final ShipAlertSystem alerts = new ShipAlertSystem();

    @Test
    @DisplayName("a raised occurrence is visible on its own ship and on no other")
    void raiseIsVisibleOnItsShip() {
        alerts.raise(FIRST, ShipAlertKind.SHIELDS_HIT, PORT, AlertLevel.CAUTION, new TickStamp(10L));
        alerts.raise(FIRST, ShipAlertKind.SHIELDS_HIT, PORT, AlertLevel.CAUTION, new TickStamp(12L));

        ShipAlertView view = alerts.view(FIRST, new TickStamp(12L));
        // ADR-0068: events are rows with their own severity; only a held condition is the ship level.
        assertEquals(AlertLevel.NOMINAL, view.shipLevel());
        assertEquals(AlertLevel.CAUTION, view.alerts().get(0).level());
        assertEquals(1, view.alerts().size(), "two hits fold into one entry");
        ShipAlert hit = view.alerts().get(0);
        assertEquals(ShipAlertKind.SHIELDS_HIT, hit.kind());
        assertEquals(PORT, hit.subject());
        assertEquals(2, hit.count());
        assertEquals(12L + ShipAlertKind.SHIELDS_HIT.lifetimeTicks(), hit.expiresAtTick());
        assertEquals(ShipAlertView.nominal(), alerts.view(SECOND, new TickStamp(12L)));
        assertEquals(2L, alerts.raisedOccurrences());
        assertEquals(1, alerts.trackedShips());
    }

    @Test
    @DisplayName("a book whose last event expired is dropped when it is next read")
    void anExpiredBookIsDropped() {
        alerts.raise(FIRST, ShipAlertKind.SHIELDS_HIT, PORT, AlertLevel.CAUTION, new TickStamp(10L));
        long expiry = 10L + ShipAlertKind.SHIELDS_HIT.lifetimeTicks();

        assertEquals(1, alerts.view(FIRST, new TickStamp(expiry - 1)).alerts().size(), "still live a tick early");
        assertEquals(1, alerts.trackedShips());

        assertEquals(ShipAlertView.nominal(), alerts.view(FIRST, new TickStamp(expiry)));
        assertEquals(0, alerts.trackedShips(), "an empty book must not be kept");
    }

    @Test
    @DisplayName("a condition is live while it is handed in and its book goes the read after it is not")
    void aReleasedConditionDropsItsBook() {
        ShipAlertCondition hot = new ShipAlertCondition(ShipAlertKind.REACTOR_WARNING,
                Optional.of(ShipAlertSubject.reactor(new PowerNodeId(4L))), AlertLevel.CRITICAL);
        alerts.replaceConditions(FIRST, List.of(hot), new TickStamp(5L));

        ShipAlertView held = alerts.view(FIRST, new TickStamp(1_000L));
        assertEquals(AlertLevel.CRITICAL, held.shipLevel());
        assertTrue(held.alerts().get(0).held(), "a condition does not expire while it holds");

        alerts.replaceConditions(FIRST, List.of(), new TickStamp(1_001L));
        assertEquals(ShipAlertView.nominal(), alerts.view(FIRST, new TickStamp(1_001L)));
        assertEquals(0, alerts.trackedShips());
    }

    @Test
    @DisplayName("retainOnly forgets every ship outside the active set")
    void retainOnlyForgetsInactiveShips() {
        alerts.raise(FIRST, ShipAlertKind.TORPEDO_INCOMING, Optional.empty(), AlertLevel.CRITICAL,
                new TickStamp(3L));
        alerts.raise(SECOND, ShipAlertKind.TORPEDO_INCOMING, Optional.empty(), AlertLevel.CRITICAL,
                new TickStamp(3L));
        assertEquals(2, alerts.trackedShips());

        alerts.retainOnly(Set.of(FIRST));

        assertEquals(1, alerts.trackedShips());
        assertEquals(ShipAlertView.nominal(), alerts.view(SECOND, new TickStamp(3L)));
        assertEquals(ShipAlertKind.TORPEDO_INCOMING, alerts.view(FIRST, new TickStamp(3L)).alerts().get(0).kind());
    }

    @Test
    @DisplayName("an empty condition set for a ship with no book creates nothing")
    void emptyConditionsOnAnUnknownShipCreateNothing() {
        alerts.replaceConditions(SECOND, List.of(), new TickStamp(1L));

        assertEquals(0, alerts.trackedShips());
        assertEquals(ShipAlertView.nominal(), alerts.view(SECOND, new TickStamp(1L)));
    }
}
