package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.devcommand.DevCommandGatewayException;
import dev.voidcraft.application.time.SimulationClock;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@code ship select} and {@code ship copy} at the gateway: the selection is each operator's own and is looked at again
 * when it is used, a named ship leaves it alone, and a refusal from the spawn service reaches the caller as the
 * gateway's own exception. What the copy then builds is {@code ShipCopyIntegrationTest}'s concern.
 */
class DevCommandGatewayShipCopyTest {

    private static final ActorKey CONSOLE = new ActorKey(1L);
    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000c0b2");

    private final DevCommandFixtureHarness harness = new DevCommandFixtureHarness();
    private final List<String> copies = new ArrayList<>();
    private String refusal;

    private final DevShipSpawnControl spawns = new DevShipSpawnControl() {
        @Override
        public List<String> kinds() {
            return List.of();
        }

        @Override
        public List<String> spawn(String kind, DimensionKey dimension, WorldPoint origin, float yawDegrees,
                Optional<UUID> player) {
            throw new DevCommandException("not under test");
        }

        @Override
        public List<String> spawned() {
            return List.of();
        }

        @Override
        public List<String> despawn(String which) {
            throw new DevCommandException("not under test");
        }

        @Override
        public List<String> copy(ShipKey original, float yawDegrees, Optional<UUID> player) {
            copies.add(original + " yaw " + yawDegrees + " by " + player.map(UUID::toString).orElse("the console"));
            if (refusal != null) {
                throw new DevCommandException(refusal);
            }
            return List.of("copying " + original);
        }
    };

    private DevCommandGatewayImpl gateway() {
        return new DevCommandGatewayImpl(harness.context(), DevScenarioControl.NONE, DevHangarControl.NONE, spawns,
                new SimulationClock());
    }

    @Test
    @DisplayName("nothing selected: the selection says so, and a bare copy is refused with the way out")
    void nothingSelected() {
        DevCommandGatewayImpl gateway = gateway();
        assertTrue(gateway.shipSelection(CONSOLE).get(0).contains("no ship selected"));
        DevCommandGatewayException refused = assertThrows(DevCommandGatewayException.class,
                () -> gateway.shipCopy(CONSOLE, Optional.empty(), 0f, Optional.empty()));
        assertTrue(refused.getMessage().contains("ship select"), refused.getMessage());
        assertTrue(copies.isEmpty(), "nothing reached the spawn service: " + copies);
    }

    @Test
    @DisplayName("a selected ship is described, and a bare copy copies it with the asker's yaw and identity")
    void selectThenCopy() {
        DevCommandGatewayImpl gateway = gateway();
        String selected = gateway.shipSelect(CONSOLE, harness.handle());
        assertTrue(selected.contains("ship#" + harness.ship().value()) && selected.contains("components"), selected);
        assertTrue(gateway.shipSelection(CONSOLE).get(0).startsWith("selected ship#" + harness.ship().value()));

        assertEquals(List.of("copying " + harness.ship()),
                gateway.shipCopy(CONSOLE, Optional.empty(), 90f, Optional.of(PLAYER)));
        assertEquals(List.of(harness.ship() + " yaw 90.0 by " + PLAYER), copies);
    }

    @Test
    @DisplayName("the selection is each operator's own")
    void perOperator() {
        DevCommandGatewayImpl gateway = gateway();
        gateway.shipSelect(CONSOLE, harness.handle());
        ActorKey other = new ActorKey(2L);
        assertTrue(gateway.shipSelection(other).get(0).contains("no ship selected"));
        assertThrows(DevCommandGatewayException.class,
                () -> gateway.shipCopy(other, Optional.empty(), 0f, Optional.empty()));
        assertTrue(gateway.shipSelection(CONSOLE).get(0).startsWith("selected "), "and the first one's is kept");
    }

    @Test
    @DisplayName("a named ship is copied without touching the selection, and an unusable one is refused before the "
            + "service is asked")
    void namedShip() {
        DevCommandGatewayImpl gateway = gateway();
        assertEquals(List.of("copying " + harness.ship()),
                gateway.shipCopy(CONSOLE, Optional.of(harness.handle()), 0f, Optional.empty()));
        assertTrue(gateway.shipSelection(CONSOLE).get(0).contains("no ship selected"),
                "copying by name selects nothing");

        copies.clear();
        ShipHandle ghost = new ShipHandle(new ShipKey(999L), ShipEpoch.INITIAL);
        DevCommandGatewayException refused = assertThrows(DevCommandGatewayException.class,
                () -> gateway.shipCopy(CONSOLE, Optional.of(ghost), 0f, Optional.empty()));
        assertTrue(refused.getMessage().contains("ship#999 is not usable"), refused.getMessage());
        assertTrue(copies.isEmpty(), "the service was never asked: " + copies);
    }

    @Test
    @DisplayName("the spawn service's refusal reaches the caller as the gateway's exception")
    void serviceRefusal() {
        DevCommandGatewayImpl gateway = gateway();
        refusal = "another spawn is still being built";
        DevCommandGatewayException refused = assertThrows(DevCommandGatewayException.class,
                () -> gateway.shipCopy(CONSOLE, Optional.of(harness.handle()), 0f, Optional.empty()));
        assertEquals("another spawn is still being built", refused.getMessage());
        assertEquals(1, copies.size(), "the service was asked, and said no");
    }
}
