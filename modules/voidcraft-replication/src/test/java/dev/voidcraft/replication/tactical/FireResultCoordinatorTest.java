package dev.voidcraft.replication.tactical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.tactical.FireResultProjection;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.FireRefusal;
import dev.voidcraft.model.firecontrol.BankSelector;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.firecontrol.SalvoResult;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.SessionKey;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class FireResultCoordinatorTest {

    private static final ShipKey SHIP = new ShipKey(4L);
    private static final SessionKey SEAT = new SessionKey(10L, 1);

    private final List<String> wire = new ArrayList<>();
    private final Map<SessionKey, List<FireResult>> held = new HashMap<>();

    private final FireResultCoordinator.Sink sink = new FireResultCoordinator.Sink() {
        @Override
        public boolean send(long observerId, ShipKey ship, FireResultProjection projection) {
            wire.add("send " + observerId + " " + projection.results().size()
                    + projection.salvo().map(salvo -> " salvo " + salvo.sequence()).orElse(""));
            return true;
        }

        @Override
        public boolean clear(long observerId, ShipKey ship) {
            wire.add("clear " + observerId);
            return true;
        }
    };

    private int publish(FireResultCoordinator coordinator, boolean seated) {
        Map<ShipKey, List<FireResultCoordinator.Seat>> frame = seated
                ? Map.of(SHIP, List.of(new FireResultCoordinator.Seat(77L, SEAT)))
                : Map.of(SHIP, List.of());
        return coordinator.publish(frame, seat -> held.getOrDefault(seat, List.of()), sink);
    }

    @Test
    @DisplayName("a seat is sent its results once per change, never empty first, and cleared when it stands up")
    void changeOnlyAndClearedOnLeave() {
        FireResultCoordinator coordinator = new FireResultCoordinator();
        assertEquals(0, publish(coordinator, true), "nothing to say yet");
        held.put(SEAT, List.of(FireResult.refused(1L, FireMount.WEAPON, 1, FireRefusal.COOLDOWN, 2)));
        assertEquals(1, publish(coordinator, true));
        assertEquals(0, publish(coordinator, true), "an unchanged result is not re-sent");
        held.put(SEAT, List.of(FireResult.refused(1L, FireMount.WEAPON, 1, FireRefusal.COOLDOWN, 2),
                FireResult.refused(2L, FireMount.WEAPON, 1, FireRefusal.OVERHEATED, 0)));
        assertEquals(1, publish(coordinator, true));
        assertEquals(0, publish(coordinator, false));
        assertEquals(List.of("send 77 1", "send 77 2", "clear 77"), wire);
        assertEquals(0, coordinator.retainedPairs());
    }

    @Test
    @DisplayName("a reconnected player is sent its current results at once")
    void reconnectIsAFullDelivery() {
        FireResultCoordinator coordinator = new FireResultCoordinator();
        held.put(SEAT, List.of(FireResult.refused(1L, FireMount.LAUNCHER, 1, FireRefusal.NO_DESIGNATION, 0)));
        publish(coordinator, true);
        coordinator.disconnect(77L);
        assertEquals(1, publish(coordinator, true));
        assertTrue(wire.stream().filter(line -> line.startsWith("send")).count() == 2);
    }

    @Test
    @DisplayName("a seat's last bank fire is delivered on its own, once, and a new one replaces it")
    void salvoIsDeliveredChangeOnly() {
        FireResultCoordinator coordinator = new FireResultCoordinator();
        Map<SessionKey, SalvoResult> salvos = new HashMap<>();
        Map<ShipKey, List<FireResultCoordinator.Seat>> frame =
                Map.of(SHIP, List.of(new FireResultCoordinator.Seat(77L, SEAT)));
        assertEquals(0, coordinator.publish(frame, seat -> List.of(),
                seat -> Optional.ofNullable(salvos.get(seat)), sink), "nothing to say yet");
        salvos.put(SEAT, SalvoResult.refused(3L, Optional.of(BankSelector.ALL_BEARING), FireRefusal.NO_DESIGNATION));
        assertEquals(1, coordinator.publish(frame, seat -> List.of(),
                seat -> Optional.ofNullable(salvos.get(seat)), sink), "a salvo with no single result is still news");
        assertEquals(0, coordinator.publish(frame, seat -> List.of(),
                seat -> Optional.ofNullable(salvos.get(seat)), sink));
        salvos.put(SEAT, SalvoResult.refused(4L, Optional.of(BankSelector.ALL_BEARING), FireRefusal.NOT_AT_CONSOLE));
        assertEquals(1, coordinator.publish(frame, seat -> List.of(),
                seat -> Optional.ofNullable(salvos.get(seat)), sink));
        assertEquals(List.of("send 77 0 salvo 3", "send 77 0 salvo 4"), wire);
    }
}
