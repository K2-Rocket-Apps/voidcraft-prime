package dev.voidcraft.persistence.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.fixture.ProbeExtension;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class ComponentCodecOwnershipTest {
    @Test
    void queuedCodecKeepsItsCapturedSchemaSetWhenGameThreadRegistersAnotherType() {
        var live = new ComponentTypeCatalog();
        var queued = new ComponentCodec(live);
        live.register(ProbeTypes.probeDescriptor());
        var ship = new ShipKey(39);
        var registry = new ComponentRegistry(live);
        var record = registry.register(ship, ProbeTypes.PROBE,
                new ComponentPlacement(new BlockCell(0, 0, 0), new ModelVector(0, 1, 0)),
                new ComponentHealth(10, 10), ComponentOperatingState.OPERATIONAL,
                Optional.of(new ProbeExtension(42)), ComponentCause.FIXTURE, new TickStamp(1)).orElseThrow();
        var state = new ComponentShipSnapshot(ship, List.of(record));
        var refreshed = new ComponentCodec(live);
        byte[] encoded = refreshed.encodeShip(state);
        CompletableFuture.runAsync(() -> {
            assertThrows(CorruptComponentDataException.class, () -> queued.encodeShip(state));
            assertThrows(CorruptComponentDataException.class, () -> queued.decodeShip(encoded));
            assertEquals(state, refreshed.decodeShip(encoded));
        }).join();
    }
}
